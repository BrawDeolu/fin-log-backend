package com.finlog.auth.dto;

import jakarta.validation.constraints.NotBlank;

/** {@code token} is the value from the confirmation link emailed at sign-up. */
public record TokenRequest(@NotBlank String token) {
}
