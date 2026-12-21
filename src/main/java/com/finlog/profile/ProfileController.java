package com.finlog.profile;

import com.finlog.profile.dto.ProfileResponse;
import com.finlog.profile.dto.SaveProfileRequest;
import com.finlog.profile.dto.SwitchCurrencyRequest;
import com.finlog.user.User;
import jakarta.validation.Valid;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/profile")
@RequiredArgsConstructor
public class ProfileController {

    private final ProfileService profileService;
    private final ProfileCurrencyService profileCurrencyService;

    @GetMapping
    public ProfileResponse get(@AuthenticationPrincipal User user) {
        return profileService.getProfile(user);
    }

    /** {@code { "profile": {...} }} with the plan and entries converted or relabelled. */
    @PostMapping("/currency")
    public Map<String, ProfileResponse> switchCurrency(
            @AuthenticationPrincipal User user, @Valid @RequestBody SwitchCurrencyRequest request) {
        return Map.of("profile", profileCurrencyService.switchCurrency(user, request));
    }

    @PutMapping
    public ProfileResponse save(@AuthenticationPrincipal User user, @Valid @RequestBody SaveProfileRequest request) {
        return profileService.saveProfile(user, request);
    }
}
