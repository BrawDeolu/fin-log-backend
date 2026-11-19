package com.finlog.auth.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * {@code token} is the short-lived access token (Bearer); {@code expiresAt} is when it expires.
 * Exchange {@code refreshToken} at /api/auth/refresh for a new pair before or after that.
 */
public record AuthResponse(String token, String refreshToken, Instant expiresAt, UUID userId, String email) {
}
