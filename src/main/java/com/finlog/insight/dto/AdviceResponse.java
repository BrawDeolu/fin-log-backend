package com.finlog.insight.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

public record AdviceResponse(
        boolean ok,
        String advice,
        String error,
        @JsonInclude(JsonInclude.Include.NON_NULL) InsightResponse insight) {

    public static AdviceResponse success(String advice, InsightResponse insight) {
        return new AdviceResponse(true, advice, null, insight);
    }

    public static AdviceResponse failure(String error) {
        return new AdviceResponse(false, null, error, null);
    }
}
