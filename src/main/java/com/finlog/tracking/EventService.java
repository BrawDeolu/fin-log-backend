package com.finlog.tracking;

import com.finlog.user.User;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class EventService {

    static final int MAX_PER_CALL = 50;

    private static Timestamp parseTime(String value) {
        try {
            return Timestamp.from(java.time.OffsetDateTime.parse(value).toInstant());
        } catch (java.time.format.DateTimeParseException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Each event needs a valid date and time in `at`.");
        }
    }

    private final JdbcClient jdbc;
    private final EventRateLimiter rateLimiter;

    /**
     * Saves one row per event (the first {@value #MAX_PER_CALL}; the rest are dropped). No IP address or user
     * agent is stored: {@code address} is only used for the rate limit, in memory.
     */
    @Transactional
    public void record(EventBatch batch, User user, String address) {
        List<EventBatch.Item> events = batch.events().size() > MAX_PER_CALL
                ? batch.events().subList(0, MAX_PER_CALL)
                : batch.events();
        if (!rateLimiter.tryAcquire(address, events.size())) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many events. Slow down.");
        }

        // Parse every time first so a bad one saves nothing.
        List<Timestamp> sentAt = events.stream().map(e -> parseTime(e.at())).toList();

        EventBatch.Context ctx = batch.context();
        Timestamp received = Timestamp.from(Instant.now());
        for (int i = 0; i < events.size(); i++) {
            EventBatch.Item event = events.get(i);
            jdbc.sql("""
                            insert into events(id, visitor_id, source, type, name, path, at, received_at, referrer,
                                               utm_source, utm_medium, utm_campaign, device, standalone, user_id)
                            values (:id, :visitor, :source, :type, :name, :path, :at, :received, :referrer,
                                    :utmSource, :utmMedium, :utmCampaign, :device, :standalone, :user)
                            """)
                    .param("id", UUID.randomUUID())
                    .param("visitor", batch.visitorId())
                    .param("source", batch.source())
                    .param("type", event.type())
                    .param("name", event.name(), java.sql.Types.VARCHAR)
                    .param("path", event.path())
                    .param("at", sentAt.get(i))
                    .param("received", received)
                    .param("referrer", ctx == null ? null : ctx.referrer(), java.sql.Types.VARCHAR)
                    .param("utmSource", ctx == null ? null : ctx.utmSource(), java.sql.Types.VARCHAR)
                    .param("utmMedium", ctx == null ? null : ctx.utmMedium(), java.sql.Types.VARCHAR)
                    .param("utmCampaign", ctx == null ? null : ctx.utmCampaign(), java.sql.Types.VARCHAR)
                    .param("device", ctx == null ? null : ctx.device(), java.sql.Types.VARCHAR)
                    .param("standalone", ctx == null ? null : ctx.standalone(), java.sql.Types.BOOLEAN)
                    .param("user", user == null ? null : user.getId(), java.sql.Types.OTHER)
                    .update();

            if (user != null && "signup".equals(event.type())) {
                // First link per account only.
                jdbc.sql("insert into visitor_links(user_id, visitor_id) values (:user, :visitor)"
                                + " on conflict (user_id) do nothing")
                        .param("user", user.getId())
                        .param("visitor", batch.visitorId())
                        .update();
            }
        }
    }
}
