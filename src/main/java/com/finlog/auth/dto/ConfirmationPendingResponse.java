package com.finlog.auth.dto;

/** Returned by register when the account must confirm its email before signing in. */
public record ConfirmationPendingResponse(boolean confirmationRequired, String email, String message) {
}
