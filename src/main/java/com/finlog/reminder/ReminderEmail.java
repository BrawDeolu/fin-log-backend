package com.finlog.reminder;

import com.finlog.config.FinLogProperties;
import com.finlog.mail.EmailSender;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

/** Fills in {@code templates/log-reminder.html} and its plain-text twin. */
@Component
class ReminderEmail {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(\\w+)}}");
    private static final Pattern STREAK_BADGE = Pattern.compile("<!-- streak -->.*?<!-- /streak -->", Pattern.DOTALL);

    private final UnsubscribeLinks unsubscribeLinks;
    private final String appUrl;
    private final String template;

    ReminderEmail(UnsubscribeLinks unsubscribeLinks, FinLogProperties properties) {
        this.unsubscribeLinks = unsubscribeLinks;
        this.appUrl = properties.appUrl().replaceAll("/+$", "");
        try {
            this.template = new ClassPathResource("templates/log-reminder.html").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    EmailSender.Message build(UUID userId, String to, String displayName, int streak, ReminderCopy copy, String idempotencyKey) {
        String name = displayName == null || displayName.isBlank() ? "there" : displayName.strip().split("\\s+")[0];
        String open = appUrl + "/?streak=1&utm_source=reminder";
        String settings = appUrl + "/profile/notif";
        String unsubscribe = unsubscribeLinks.linkFor(userId);
        Map<String, String> values = Map.of(
                "subject", copy.subject(),
                "firstName", name,
                "headline", copy.headline(),
                "body", copy.body(),
                "streak", String.valueOf(streak),
                "appUrl", open,
                "settingsUrl", settings,
                "unsubUrl", unsubscribe,
                "logoUrl", URI.create(appUrl).resolve("/icons/icon-192.png").toString());
        String html = PLACEHOLDER
                .matcher(streak == 0 ? STREAK_BADGE.matcher(template).replaceAll("") : template)
                .replaceAll(m -> Matcher.quoteReplacement(HtmlUtils.htmlEscape(values.get(m.group(1)), "UTF-8")));
        String text = """
                %s

                Hi %s, %s

                Log today's spending, or mark that you spent nothing:
                %s

                You get one of these only on days you haven't logged, at the reminder time you picked.
                Change the time: %s
                Turn off reminder emails: %s
                """.formatted(copy.headline(), name, copy.body(), open, settings, unsubscribe);
        return new EmailSender.Message(
                to, copy.subject(), text, html,
                Map.of(
                        "List-Unsubscribe", "<" + unsubscribe + ">",
                        "List-Unsubscribe-Post", "List-Unsubscribe=One-Click"),
                idempotencyKey);
    }
}
