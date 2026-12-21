package com.finlog.profile.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record SwitchCurrencyRequest(
        @NotBlank @Pattern(regexp = "[A-Za-z]{3}", message = "must be a 3-letter currency code") String currency,
        @NotNull Mode mode) {

    public enum Mode {
        convert,
        keep
    }
}
