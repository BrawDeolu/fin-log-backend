package com.finlog.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "finlog")
public record FinLogProperties(Jwt jwt, Auth auth, String appUrl, Cors cors, Mail mail, Google google, Ai ai,
        String publicUrl, Storage storage, Fx fx) {

    public record Jwt(String secret, long expirationMinutes) {
    }

    public record Auth(long refreshTokenDays, boolean requireEmailConfirmation) {
    }

    public record Cors(List<String> allowedOrigins) {
    }

    public record Mail(String from, Resend resend) {
    }

    public record Resend(String apiKey, String baseUrl) {
    }

    public record Google(List<String> clientIds) {
    }

    public record Ai(Anthropic anthropic, Transcribe transcribe) {
    }

    public record Anthropic(String apiKey, String model) {
    }

    /** Speech-to-text through an OpenAI-compatible {@code /audio/transcriptions} endpoint. */
    public record Transcribe(String apiKey, String baseUrl, String model) {
    }

    public record Storage(String avatarDir) {
    }

    /** Exchange-rate provider (open.er-api.com format: {@code GET {baseUrl}/latest/{BASE}}). */
    public record Fx(String baseUrl) {
    }
}
