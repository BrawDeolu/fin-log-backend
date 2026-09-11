package com.finlog.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "finlog")
public record FinLogProperties(Jwt jwt, Ai ai) {

    public record Jwt(String secret, long expirationMinutes) {
    }

    public record Ai(Anthropic anthropic) {
    }

    public record Anthropic(String apiKey, String model) {
    }
}
