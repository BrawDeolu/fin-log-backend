package com.finlog.transaction.dto;

public record LogEntryResponse(boolean ok, Integer count, String error) {

    public static LogEntryResponse success(int count) {
        return new LogEntryResponse(true, count, null);
    }

    public static LogEntryResponse failure(String error) {
        return new LogEntryResponse(false, null, error);
    }
}
