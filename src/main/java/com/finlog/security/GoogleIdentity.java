package com.finlog.security;

public record GoogleIdentity(String subject, String email, boolean emailVerified, String name) {
}
