package com.finlog.auth.dto;

import java.util.UUID;

public record MeResponse(UUID userId, String email, boolean hasPassword, boolean googleLinked, String role) {
}
