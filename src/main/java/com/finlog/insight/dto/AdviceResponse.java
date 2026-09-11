package com.finlog.insight.dto;

public record AdviceResponse(boolean ok, String advice, String error) {

    public static AdviceResponse success(String advice) {
        return new AdviceResponse(true, advice, null);
    }

    public static AdviceResponse failure(String error) {
        return new AdviceResponse(false, null, error);
    }
}
