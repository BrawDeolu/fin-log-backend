package com.finlog.auth.dto;

import jakarta.validation.constraints.NotBlank;

/** {@code idToken} is the credential returned by Google Identity Services on the client. */
public record GoogleAuthRequest(@NotBlank String idToken) {
}
