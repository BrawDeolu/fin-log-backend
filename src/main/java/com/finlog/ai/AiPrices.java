package com.finlog.ai;

import com.finlog.config.FinLogProperties;
import java.util.HashMap;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Per-model prices from the AI_PRICES setting, as JSON:
 * {@code {"model":{"inputPerMillion":3,"outputPerMillion":15,"audioPerMinute":0}}}, all in USD.
 * A model with no entry costs 0.
 */
@Slf4j
@Component
public class AiPrices {

    private record Price(double inputPerMillion, double outputPerMillion, double audioPerMinute) {
    }

    private final Map<String, Price> prices = new HashMap<>();

    public AiPrices(FinLogProperties properties, ObjectMapper objectMapper) {
        String json = properties.ai() == null ? null : properties.ai().prices();
        if (json == null || json.isBlank()) {
            return;
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            root.properties().forEach(e -> prices.put(e.getKey(), new Price(
                    e.getValue().path("inputPerMillion").asDouble(0),
                    e.getValue().path("outputPerMillion").asDouble(0),
                    e.getValue().path("audioPerMinute").asDouble(0))));
        } catch (RuntimeException e) {
            log.warn("AI_PRICES is not valid JSON; AI costs will show as 0: {}", e.getMessage());
        }
    }

    public double costUsd(String model, long inputTokens, long outputTokens, double audioSeconds) {
        Price p = prices.get(model);
        if (p == null) {
            return 0;
        }
        return inputTokens * p.inputPerMillion() / 1_000_000.0
                + outputTokens * p.outputPerMillion() / 1_000_000.0
                + audioSeconds / 60.0 * p.audioPerMinute();
    }
}
