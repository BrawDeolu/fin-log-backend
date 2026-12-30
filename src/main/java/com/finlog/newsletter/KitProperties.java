package com.finlog.newsletter;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Kit (kit.com) runs the newsletter. Without an API key, changes wait in {@code kit_outbox}. */
@ConfigurationProperties(prefix = "finlog.kit")
public record KitProperties(String baseUrl, String apiKey, String landingFormId, String appTagId, String webhookSecret) {

    public boolean isConfigured() {
        return isSet(apiKey) && isSet(landingFormId) && isSet(appTagId);
    }

    static boolean isSet(String value) {
        return value != null && !value.isBlank();
    }
}
