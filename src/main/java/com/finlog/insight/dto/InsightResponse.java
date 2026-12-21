package com.finlog.insight.dto;

import com.finlog.insight.Headlines;
import com.finlog.insight.Insight;
import java.time.Instant;
import java.util.UUID;

public record InsightResponse(UUID id, String question, String advice, String headline, Instant createdAt) {

    public static InsightResponse from(Insight insight) {
        // Advice saved before headlines existed gets one derived from its first sentence.
        String headline = insight.getHeadline() != null
                ? insight.getHeadline()
                : Headlines.fromAdvice(insight.getAdvice());
        return new InsightResponse(
                insight.getId(), insight.getQuestion(), insight.getAdvice(), headline, insight.getCreatedAt());
    }
}
