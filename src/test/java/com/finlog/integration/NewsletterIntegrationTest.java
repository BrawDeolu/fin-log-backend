package com.finlog.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.finlog.common.Signer;
import com.finlog.newsletter.KitOutbox;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

class NewsletterIntegrationTest extends IntegrationTestBase {

    @Autowired private KitOutbox outbox;

    @BeforeEach
    void emptyKit() {
        jdbc.update("delete from kit_outbox");
        FakeKit.reset();
    }

    private void newsletter(Session me, boolean on) throws Exception {
        call(HttpMethod.PUT, "/settings/notifications", me, Map.of(
                "daily", Map.of("on", true, "time", "20:00"), "budget", Map.of("on", true, "at", 80),
                "weekly", Map.of("on", true, "day", "Sunday"), "coach", Map.of("on", true), "email", Map.of("on", on)))
                .andExpect(status().isOk());
    }

    private boolean isOn(Session me) throws Exception {
        return body(call(HttpMethod.GET, "/settings/notifications", me)).at("/email/on").asBoolean();
    }

    private ResultActions signUp(String email, String ip) throws Exception {
        return mvc.perform(post("/newsletter/subscribe").header("X-Real-IP", ip).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", email, "source", "landing"))));
    }

    private long waiting() {
        return jdbc.queryForObject("select count(*) from kit_outbox", Long.class);
    }

    private void makeDue() {
        jdbc.update("update kit_outbox set next_attempt_at = now() - interval '1 second'");
    }

    private ResultActions webhook(String type, String email, Instant created, String secret, Instant signedAt) throws Exception {
        String body = "{ \"delivery_id\":1, \"events\":[{\"id\":\"x\",\"type\":\"" + type + "\",\"created\":\"" + created
                + "\",\"data\":{\"subscriber\":{\"id\":5,\"email_address\":\"" + email + "\"}}}]}";
        String signature = HexFormat.of().formatHex(Signer.hmac(secret.getBytes(StandardCharsets.UTF_8),
                (signedAt.getEpochSecond() + "." + body).getBytes(StandardCharsets.UTF_8)));
        return mvc.perform(post("/webhooks/kit").contentType(MediaType.APPLICATION_JSON).content(body)
                .header("X-Kit-Signature", "t=" + signedAt.getEpochSecond() + ",v1=00ff,v1=" + signature));
    }

    @Test
    void theSwitchSubscribesWithTheAppTagAndUnsubscribes() throws Exception {
        Session me = register();
        newsletter(me, false);
        assertThat(waiting()).isZero();

        newsletter(me, true);
        newsletter(me, true);
        assertThat(waiting()).isEqualTo(1);
        outbox.send();
        assertThat(FakeKit.stateOf(me.email())).isEqualTo("active");
        assertThat(FakeKit.CALLS).containsExactly(
                "POST /v4/subscribers " + me.email(), "POST /v4/tags/7/subscribers " + me.email());
        assertThat(jdbc.queryForMap("select newsletter_source, newsletter_consent_at is not null as agreed"
                + " from notification_settings where user_id = ?", me.userId()))
                .containsEntry("newsletter_source", "app").containsEntry("agreed", true);

        newsletter(me, false);
        outbox.send();
        assertThat(FakeKit.stateOf(me.email())).isEqualTo("cancelled");
        assertThat(waiting()).isZero();
    }

    @Test
    void someoneWhoComesBackConfirmsThroughTheForm() throws Exception {
        Session me = register();
        FakeKit.SUBSCRIBERS.put(me.email(), new FakeKit.Subscriber(9, "cancelled"));

        newsletter(me, true);
        outbox.send();

        assertThat(FakeKit.CALLS).contains("POST /v4/forms/41/subscribers " + me.email());
    }

    @Test
    void kitBeingDownNeverFailsTheSaveAndIsRetried() throws Exception {
        Session me = register();
        FakeKit.failWith = 503;
        newsletter(me, true);
        outbox.send();
        outbox.send();
        assertThat(isOn(me)).isTrue();
        assertThat(FakeKit.CALLS).hasSize(1); // the second run waits for the retry time
        assertThat(waiting()).isEqualTo(1);

        FakeKit.failWith = 0;
        makeDue();
        outbox.send();
        assertThat(FakeKit.stateOf(me.email())).isEqualTo("active");
        assertThat(waiting()).isZero();
    }

    @Test
    void anAddressKitRefusesIsDropped() throws Exception {
        FakeKit.failWith = 422;
        newsletter(register(), true);
        outbox.send();
        assertThat(waiting()).isZero();
    }

    @Test
    void offThenOnBeforeKitHearsLeavesThemSubscribed() throws Exception {
        Session me = register();
        newsletter(me, true);
        outbox.send();
        newsletter(me, false);
        newsletter(me, true);
        outbox.send();
        assertThat(FakeKit.stateOf(me.email())).isEqualTo("active");
    }

    @Test
    void theLandingFormAsksThemToConfirmAndNeverRevealsWhoIsOnTheList() throws Exception {
        String email = "Reader-" + UUID.randomUUID() + "@Example.com";
        for (int i = 0; i < 2; i++) {
            signUp(" " + email, "10.0.0.1").andExpect(status().isOk()).andExpect(content().json("{}"));
            outbox.send();
        }
        String saved = email.toLowerCase();
        assertThat(FakeKit.stateOf(saved)).isEqualTo("inactive");
        assertThat(FakeKit.CALLS).contains("POST /v4/forms/41/subscribers " + saved);
        assertThat(jdbc.queryForList("select ip_hash from newsletter_signups where email = ?", String.class, saved))
                .singleElement().satisfies(hash -> assertThat(hash).hasSize(64));
    }

    @Test
    void theLandingFormRejectsBadAddressesAndTooManyTries() throws Exception {
        for (String bad : new String[] {"", "nope", "a@b", "a b@example.com"}) {
            signUp(bad, "10.0.0.2").andExpect(status().isBadRequest());
        }
        for (int i = 0; i < 5; i++) {
            signUp("r" + i + "-" + UUID.randomUUID() + "@example.com", "10.0.0.2").andExpect(status().isOk());
        }
        signUp("r@example.com", "10.0.0.2").andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
        signUp("r-" + UUID.randomUUID() + "@example.com", "10.0.0.3").andExpect(status().isOk());
    }

    @Test
    void deletingTheAccountUnsubscribesIt() throws Exception {
        Session me = register();
        newsletter(me, true);
        outbox.send();
        Session never = register();

        for (Session s : new Session[] {me, never}) {
            call(HttpMethod.DELETE, "/account", s, Map.of("password", "password123")).andExpect(status().isOk());
        }
        assertThat(waiting()).isEqualTo(1);
        outbox.send();
        assertThat(FakeKit.stateOf(me.email())).isEqualTo("cancelled");
    }

    @Test
    void unsubscribingInAnEmailTurnsTheSwitchOff() throws Exception {
        Session me = register();
        newsletter(me, true);
        outbox.send();
        Instant now = Instant.now();

        webhook("subscriber.unsubscribed", me.email(), now.plusSeconds(5), "wrong", now).andExpect(status().isUnauthorized());
        webhook("subscriber.unsubscribed", me.email(), now.plusSeconds(5), "whsec_test", now.minusSeconds(600))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/webhooks/kit")).andExpect(status().isUnauthorized());
        webhook("subscriber.created", me.email(), now.plusSeconds(5), "whsec_test", now).andExpect(status().isOk());
        // from before they agreed again
        webhook("subscriber.unsubscribed", me.email(), now.minusSeconds(60), "whsec_test", now).andExpect(status().isOk());
        assertThat(isOn(me)).isTrue();

        webhook("subscriber.unsubscribed", me.email().toUpperCase(), now.plusSeconds(5), "whsec_test", now)
                .andExpect(status().isOk());
        assertThat(isOn(me)).isFalse();
        assertThat(waiting()).isZero();
    }
}
