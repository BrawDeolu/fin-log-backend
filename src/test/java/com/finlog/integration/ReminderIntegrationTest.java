package com.finlog.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockingDetails;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.finlog.mail.EmailSender;
import com.finlog.reminder.ReminderJob;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

class ReminderIntegrationTest extends AdminTestSupport {

    /** 20:00 in Lagos on Tuesday 15 July 2025; far from the other tests' data. */
    private static final Instant EVENING = Instant.parse("2025-07-15T19:00:00Z");

    @Autowired private ReminderJob job;

    /** Only this test's own users may be due. */
    @BeforeEach
    void silenceEveryoneElse() {
        jdbc.update("insert into notification_settings(user_id, reminder_email_on) select id, false from users"
                + " on conflict (user_id) do update set reminder_email_on = false");
    }

    private Session userSince(String day) throws Exception {
        return userCreatedAt(day + "T08:00:00Z", true, true);
    }

    private void loggedOn(Session user, String... days) {
        for (String day : days) {
            entryAt(user.userId(), day + "T12:00:00Z", "text");
        }
    }

    private void markedOn(Session user, String day) {
        jdbc.update("insert into no_spend_days(user_id, day, created_at) values (?, ?::date, ?)",
                user.userId(), day, Timestamp.from(Instant.parse(day + "T12:00:00Z")));
    }

    private void run(Instant at) {
        job.run(at, 0);
    }

    private List<EmailSender.Message> sentTo(Session user) {
        return mockingDetails(emailSender).getInvocations().stream()
                .filter(i -> i.getArguments().length == 1 && i.getArgument(0) instanceof EmailSender.Message)
                .map(i -> i.<EmailSender.Message>getArgument(0))
                .filter(m -> m.to().equals(user.email()))
                .toList();
    }

    private static Instant daysLater(int days) {
        return EVENING.plus(days, ChronoUnit.DAYS);
    }

    @Test
    void sendsOneReminderWithTheStreak() throws Exception {
        Session me = userSince("2025-07-01");
        jdbc.update("update profiles set display_name = '<b>Ada</b> Obi' where user_id = ?", me.userId());
        loggedOn(me, "2025-07-11", "2025-07-12", "2025-07-13");
        markedOn(me, "2025-07-14");

        run(EVENING.minusSeconds(60));
        assertThat(sentTo(me)).isEmpty();
        run(EVENING);
        run(EVENING.plusSeconds(900));

        assertThat(sentTo(me)).hasSize(1);
        EmailSender.Message mail = sentTo(me).getFirst();
        assertThat(mail.subject()).isEqualTo("Your 4-day streak ends at midnight");
        assertThat(mail.html()).contains(">4 <span", "Hi &lt;b&gt;Ada&lt;/b&gt;, you haven&#39;t logged", "/?streak=1&amp;utm_source=reminder")
                .doesNotContain("{{");
        assertThat(mail.text()).contains("tomorrow you'll be on 5.", "/profile/notif");
        assertThat(mail.headers().get("List-Unsubscribe"))
                .startsWith("<https://api.finlog.test/api/reminders/unsubscribe?token=");
        assertThat(mail.headers()).containsEntry("List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
    }

    @Test
    void skipsPeopleWhoLoggedOrMarkedToday() throws Exception {
        Session logged = userSince("2025-07-10");
        // 23:30 UTC on the 14th is already the 15th in Lagos.
        entryAt(logged.userId(), "2025-07-14T23:30:00Z", "text");
        Session marked = userSince("2025-07-10");
        markedOn(marked, "2025-07-15");
        Session unconfirmed = userCreatedAt("2025-07-10T08:00:00Z", false, true);
        Session disabled = userSince("2025-07-10");
        jdbc.update("update users set disabled = true where id = ?", disabled.userId());

        run(EVENING);

        assertThat(List.of(logged, marked, unconfirmed, disabled)).allSatisfy(u -> assertThat(sentTo(u)).isEmpty());
    }

    @Test
    void followsTheUsersOwnTimeAndTimeZone() throws Exception {
        Session me = userSince("2025-07-10");
        jdbc.update("insert into notification_settings(user_id, daily_time, timezone) values (?, '07:30', 'America/New_York')",
                me.userId());

        run(EVENING);
        assertThat(sentTo(me)).isEmpty();
        run(Instant.parse("2025-07-15T11:30:00Z"));
        assertThat(sentTo(me)).hasSize(1);
    }

    @Test
    void withoutAStreakTheBadgeIsHiddenAndTheLinesRotate() throws Exception {
        Session me = userSince("2025-07-14");
        run(EVENING);
        run(daysLater(1));
        run(daysLater(2));

        assertThat(sentTo(me)).extracting(EmailSender.Message::subject).containsExactly(
                "A quick log before bed?", "Where did today's money go?", "A quick log before bed?");
        assertThat(sentTo(me).getFirst().html()).doesNotContain("day streak").contains("Hi there,");
    }

    @Test
    void afterFourteenQuietDaysOneLastEmailThenNothingUntilTheyLog() throws Exception {
        Session me = userSince("2025-06-01");
        loggedOn(me, "2025-07-01");
        run(EVENING.minus(1, ChronoUnit.DAYS));
        run(EVENING);
        run(daysLater(1));
        run(daysLater(2));
        assertThat(sentTo(me)).extracting(EmailSender.Message::subject)
                .containsExactly("A quick log before bed?", "We're here when you're ready");

        loggedOn(me, "2025-07-18");
        run(daysLater(4));
        assertThat(sentTo(me)).hasSize(3);
        assertThat(sentTo(me).getLast().subject()).isEqualTo("Day 2 is waiting");
    }

    @Test
    void aFailedSendIsTriedAgainWithTheSameKey() throws Exception {
        Session me = userSince("2025-07-10");
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE)).doNothing()
                .when(emailSender).send(any(EmailSender.Message.class));

        run(EVENING);
        assertThat(count("reminder_emails", me.userId())).isZero();
        run(EVENING.plusSeconds(900));
        run(EVENING.plusSeconds(1800));

        assertThat(sentTo(me)).hasSize(2);
        assertThat(sentTo(me).get(0).idempotencyKey()).isEqualTo(sentTo(me).get(1).idempotencyKey());
        assertThat(count("reminder_emails", me.userId())).isEqualTo(1);
    }

    @Test
    void theLinkAndTheMailAppsButtonTurnRemindersOffWithoutSigningIn() throws Exception {
        for (HttpMethod method : List.of(HttpMethod.GET, HttpMethod.POST)) {
            Session me = userSince("2025-07-10");
            run(EVENING);
            String header = sentTo(me).getFirst().headers().get("List-Unsubscribe");
            String token = URI.create(header.substring(1, header.length() - 1)).getQuery();
            String path = "/reminders/unsubscribe?" + token;

            call(method, path.substring(0, path.length() - 3) + "AAA", (Session) null).andExpect(status().isBadRequest());
            assertThat(body(call(HttpMethod.GET, "/settings/notifications", me)).at("/reminderEmail/on").asBoolean()).isTrue();

            call(method, path, (Session) null).andExpect(status().isOk())
                    .andExpect(content().string(org.hamcrest.Matchers.containsString("Done, no more reminder emails")));
            call(method, path, (Session) null).andExpect(status().isOk());
            JsonNode settings = body(call(HttpMethod.GET, "/settings/notifications", me));
            assertThat(settings.at("/reminderEmail/on").asBoolean()).isFalse();
            assertThat(settings.at("/daily/time").asString()).isEqualTo("20:00");
            assertThat(count("reminder_opt_outs", me.userId())).isEqualTo(1);

            run(daysLater(1));
            assertThat(sentTo(me)).hasSize(1);
        }
        call(HttpMethod.GET, "/reminders/unsubscribe", (Session) null).andExpect(status().isBadRequest());
    }

    @Test
    void olderAppsKeepTheReminderSettings() throws Exception {
        Session me = register();
        var old = Map.of("daily", Map.of("on", true, "time", "21:00"), "budget", Map.of("on", true, "at", 80),
                "weekly", Map.of("on", true, "day", "Sunday"), "coach", Map.of("on", true), "email", Map.of("on", false));
        var full = new java.util.LinkedHashMap<>(old);
        full.put("reminderEmail", Map.of("on", false));
        full.put("timezone", "Europe/London");

        JsonNode first = body(call(HttpMethod.PUT, "/settings/notifications", me, old).andExpect(status().isOk()));
        assertThat(first.at("/reminderEmail/on").asBoolean()).isTrue();
        assertThat(first.has("timezone")).isTrue();
        assertThat(first.get("timezone").isNull()).isTrue();

        call(HttpMethod.PUT, "/settings/notifications", me, full).andExpect(status().isOk());
        full.put("timezone", "Mars/Olympus");
        call(HttpMethod.PUT, "/settings/notifications", me, full).andExpect(status().isOk());
        JsonNode kept = body(call(HttpMethod.PUT, "/settings/notifications", me, old).andExpect(status().isOk()));
        assertThat(kept.at("/reminderEmail/on").asBoolean()).isFalse();
        assertThat(kept.get("timezone").asString()).isEqualTo("Europe/London");
        assertThat(count("reminder_opt_outs", me.userId())).isEqualTo(1);
    }

    @Test
    void noSpendDaysAreSavedPerAccount() throws Exception {
        Session me = register();
        Session other = register();
        LocalDate today = LocalDate.now();
        for (LocalDate day : List.of(today, today.minusDays(5), today.minusDays(5), today.minusDays(500))) {
            call(HttpMethod.PUT, "/streak/no-spend/" + day, me).andExpect(status().isNoContent());
        }
        call(HttpMethod.PUT, "/streak/no-spend/" + today.plusDays(3), me).andExpect(status().isBadRequest());
        call(HttpMethod.PUT, "/streak/no-spend/yesterday", me).andExpect(status().isBadRequest());
        call(HttpMethod.GET, "/streak/no-spend", (Session) null).andExpect(status().isUnauthorized());

        call(HttpMethod.DELETE, "/streak/no-spend/" + today, other).andExpect(status().isNoContent());
        assertThat(body(call(HttpMethod.GET, "/streak/no-spend", me)).toString())
                .isEqualTo("{\"dates\":[\"" + today.minusDays(5) + "\",\"" + today + "\"]}");
        call(HttpMethod.DELETE, "/streak/no-spend/" + today, me).andExpect(status().isNoContent());
        assertThat(body(call(HttpMethod.GET, "/streak/no-spend", me)).get("dates")).hasSize(1);

        call(HttpMethod.DELETE, "/account", me, Map.of("password", "password123")).andExpect(status().isOk());
        assertThat(count("no_spend_days", me.userId())).isZero();
    }

    @Test
    void theDashboardShowsWhetherRemindersHelp() throws Exception {
        Session helped = userSince("2025-08-10");
        Session ignored = userSince("2025-08-10");
        run(Instant.parse("2025-08-15T19:00:00Z"));
        entryAt(helped.userId(), "2025-08-15T20:00:00Z", "text");
        entryAt(ignored.userId(), "2025-08-15T22:30:00Z", "text");
        jdbc.update("insert into reminder_opt_outs(id,user_id,at,source) values (gen_random_uuid(),?,'2025-08-16T10:00:00Z','app')",
                ignored.userId());

        JsonNode stats = body(get("/admin/reminders?from=2025-08-15&to=2025-08-16", viewer()).andExpect(status().isOk()));
        assertThat(stats.get("sent").asInt()).isEqualTo(2);
        assertThat(stats.get("loggedWithin3h").asInt()).isEqualTo(1);
        assertThat(stats.get("loggedShare").asDouble()).isEqualTo(0.5);
        assertThat(stats.get("optOuts").asInt()).isEqualTo(1);
        assertThat(stats.get("days")).hasSize(2);
        assertThat(stats.at("/days/0/sent").asInt()).isEqualTo(2);
        assertThat(stats.at("/days/1/optOuts").asInt()).isEqualTo(1);
        get("/admin/reminders?from=2025-08-15&to=2025-08-16", helped).andExpect(status().isForbidden());
    }
}
