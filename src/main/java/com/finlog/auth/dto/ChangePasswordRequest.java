package com.finlog.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * {@code currentPassword} is left out when the account has no password yet (Google-only).
 * {@code refreshToken} is optional: when the client sends the refresh token of the session it is using,
 * every other session is signed out. Without it, sessions are left alone (we can't tell which one is current).
 */
public record ChangePasswordRequest(
        String currentPassword, @NotBlank @Size(min = 8, max = 72) String newPassword, String refreshToken) {
}
