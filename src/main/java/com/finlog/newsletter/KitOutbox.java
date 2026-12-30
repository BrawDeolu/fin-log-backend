package com.finlog.newsletter;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Changes to make in Kit. They are saved with the user's own change and sent by a job, so Kit being down never
 * fails a save, a sign-up or an account deletion.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KitOutbox {

    private static final String SUBSCRIBE_APP = "subscribe_app";
    private static final String SUBSCRIBE_LANDING = "subscribe_landing";
    private static final String UNSUBSCRIBE = "unsubscribe";
    /** Kit allows 120 requests a minute and a change takes up to 3. */
    private static final int BATCH = 30;
    private static final Duration LONGEST_WAIT = Duration.ofHours(6);

    private record Change(long id, String email, String action, String firstName, int attempts) {
    }

    private final JdbcClient jdbc;
    private final KitClient kit;
    private final KitProperties properties;

    void subscribeFromApp(String email, String firstName) {
        // An unsubscribe that hasn't gone out yet no longer needs to.
        dropWaiting(email, List.of(UNSUBSCRIBE));
        add(email, SUBSCRIBE_APP, firstName);
    }

    void subscribeFromLanding(String email) {
        add(email, SUBSCRIBE_LANDING, null);
    }

    void unsubscribe(String email) {
        dropWaiting(email, List.of(SUBSCRIBE_APP, SUBSCRIBE_LANDING));
        add(email, UNSUBSCRIBE, null);
    }

    private void dropWaiting(String email, List<String> actions) {
        jdbc.sql("delete from kit_outbox where email = :email and action in (:actions)")
                .param("email", normal(email))
                .param("actions", actions)
                .update();
    }

    /** The same change waiting twice is sent once. */
    private void add(String email, String action, String firstName) {
        jdbc.sql("""
                        insert into kit_outbox (email, action, first_name)
                        select :email, :action, cast(:name as varchar)
                        where not exists (select 1 from kit_outbox where email = :email and action = :action)
                        """)
                .param("email", normal(email))
                .param("action", action)
                .param("name", firstName)
                .update();
    }

    static String normal(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    @Scheduled(cron = "${finlog.kit.cron}")
    public void send() {
        if (!properties.isConfigured()) {
            return;
        }
        List<Change> due = jdbc.sql("""
                        select id, email, action, first_name, attempts from kit_outbox o
                        where next_attempt_at <= :now
                          and not exists (select 1 from kit_outbox e where e.email = o.email and e.id < o.id
                                          and e.next_attempt_at > :now)
                        order by id limit :batch
                        """)
                .param("now", Timestamp.from(Instant.now()))
                .param("batch", BATCH)
                .query(Change.class)
                .list();
        Set<String> failed = new HashSet<>();
        for (Change change : due) {
            // Changes to one address stay in order.
            if (failed.contains(change.email())) {
                continue;
            }
            try {
                apply(change);
                remove(change);
            } catch (RestClientException e) {
                if (isPermanent(e)) {
                    log.error("Kit refused change {} ({}), giving up: {}", change.id(), change.action(), status(e));
                    remove(change);
                } else {
                    failed.add(change.email());
                    log.warn("Kit change {} ({}) failed, will retry: {}", change.id(), change.action(), status(e));
                    retryLater(change);
                }
            }
        }
    }

    private void apply(Change change) {
        switch (change.action()) {
            case SUBSCRIBE_APP -> {
                KitClient.Subscriber subscriber = kit.upsert(change.email(), change.firstName(), "active");
                kit.addAppTag(change.email());
                // Kit can't switch someone back on through the API, so they confirm through the opt-in form instead.
                if ("cancelled".equals(subscriber.state()) || "inactive".equals(subscriber.state())) {
                    kit.addToLandingForm(change.email());
                }
            }
            case SUBSCRIBE_LANDING -> {
                kit.upsert(change.email(), null, "inactive");
                kit.addToLandingForm(change.email());
            }
            case UNSUBSCRIBE -> {
                Optional<KitClient.Subscriber> subscriber = kit.find(change.email());
                if (subscriber.isPresent() && !"cancelled".equals(subscriber.get().state())) {
                    kit.unsubscribe(subscriber.get().id());
                }
            }
            default -> throw new IllegalStateException("Unknown Kit change " + change.action());
        }
    }

    /** Only a rejected address is final; a bad key, a wrong form id or a limit can be put right. */
    private static boolean isPermanent(RestClientException e) {
        return e instanceof RestClientResponseException answer
                && (answer.getStatusCode().value() == 400 || answer.getStatusCode().value() == 422)
                && !answer.getResponseBodyAsString().toLowerCase(Locale.ROOT).contains("form");
    }

    private static String status(RestClientException e) {
        return e instanceof RestClientResponseException answer
                ? "answered " + answer.getStatusCode().value()
                : "could not be reached";
    }

    private void remove(Change change) {
        jdbc.sql("delete from kit_outbox where id = :id").param("id", change.id()).update();
    }

    private void retryLater(Change change) {
        Duration wait = Duration.ofMinutes(1L << Math.min(change.attempts(), 9));
        if (wait.compareTo(LONGEST_WAIT) > 0) {
            wait = LONGEST_WAIT;
        }
        jdbc.sql("update kit_outbox set attempts = attempts + 1, next_attempt_at = :next where id = :id")
                .param("next", Timestamp.from(Instant.now().plus(wait)))
                .param("id", change.id())
                .update();
    }
}
