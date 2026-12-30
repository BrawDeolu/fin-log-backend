package com.finlog.reminder;

import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Public. GET is the link in the email; POST is the mail app's own unsubscribe button (RFC 8058). */
@RestController
@RequiredArgsConstructor
public class UnsubscribeController {

    private static final String PAGE = """
            <!doctype html>
            <html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
            <meta name="robots" content="noindex"><title>FinLog</title></head>
            <body style="margin:0;background:#F6F5F1;font-family:Helvetica,Arial,sans-serif;color:#121212">
            <main style="max-width:440px;margin:15vh auto 0;padding:32px;background:#fff;border-radius:24px">
            <h1 style="margin:0 0 10px;font-size:24px">%s</h1><p style="margin:0;line-height:1.6;color:#3a3833">%s</p>
            </main></body></html>
            """;

    private final UnsubscribeLinks links;
    private final ReminderStore store;

    @RequestMapping(path = "/reminders/unsubscribe", method = {RequestMethod.GET, RequestMethod.POST})
    public ResponseEntity<String> unsubscribe(@RequestParam(defaultValue = "") String token) {
        Optional<UUID> user = links.read(token);
        user.ifPresent(store::turnOff);
        String page = user.isPresent()
                ? PAGE.formatted("Done, no more reminder emails",
                        "You can turn them back on any time in FinLog, under Profile, Notifications.")
                : PAGE.formatted("This link doesn't work",
                        "You can turn reminder emails off in FinLog, under Profile, Notifications.");
        return ResponseEntity.status(user.isPresent() ? 200 : 400)
                .contentType(MediaType.TEXT_HTML)
                .cacheControl(CacheControl.noStore())
                .body(page);
    }
}
