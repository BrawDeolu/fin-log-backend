package com.finlog.notification;

import com.finlog.user.User;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/settings/notifications")
@RequiredArgsConstructor
public class NotificationSettingsController {

    private final NotificationSettingsService service;

    @GetMapping
    public NotificationSettingsDto get(@AuthenticationPrincipal User user) {
        return service.get(user);
    }

    @PutMapping
    public NotificationSettingsDto save(
            @AuthenticationPrincipal User user, @Valid @RequestBody NotificationSettingsDto request) {
        return service.save(user, request);
    }
}
