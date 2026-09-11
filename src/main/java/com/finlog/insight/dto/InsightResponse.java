package com.finlog.insight.dto;

import com.finlog.insight.Insight;
import java.time.Instant;
import java.util.UUID;

public record InsightResponse(UUID id, String question, String advice, Instant createdAt) {

    public static InsightResponse from(Insight insight) {
        return new InsightResponse(insight.getId(), insight.getQuestion(), insight.getAdvice(), insight.getCreatedAt());
    }
}
