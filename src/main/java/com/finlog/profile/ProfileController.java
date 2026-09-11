package com.finlog.profile;

import com.finlog.profile.dto.ProfileResponse;
import com.finlog.profile.dto.SaveProfileRequest;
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
@RequestMapping("/api/profile")
@RequiredArgsConstructor
public class ProfileController {

    private final ProfileService profileService;

    @GetMapping
    public ProfileResponse get(@AuthenticationPrincipal User user) {
        return profileService.getProfile(user);
    }

    @PutMapping
    public ProfileResponse save(@AuthenticationPrincipal User user, @Valid @RequestBody SaveProfileRequest request) {
        return profileService.saveProfile(user, request);
    }
}
