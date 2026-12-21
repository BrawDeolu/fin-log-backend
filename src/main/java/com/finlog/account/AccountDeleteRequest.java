package com.finlog.account;

/** {@code password} for accounts that have one; {@code confirm: "DELETE"} for Google-only accounts. */
public record AccountDeleteRequest(String password, String confirm) {
}
