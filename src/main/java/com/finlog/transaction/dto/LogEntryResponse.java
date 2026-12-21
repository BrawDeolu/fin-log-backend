package com.finlog.transaction.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

public record LogEntryResponse(
        boolean ok,
        Integer count,
        String error,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<TransactionResponse> entries) {

    public static LogEntryResponse success(List<TransactionResponse> entries) {
        return new LogEntryResponse(true, entries.size(), null, entries);
    }

    public static LogEntryResponse failure(String error) {
        return new LogEntryResponse(false, null, error, null);
    }
}
