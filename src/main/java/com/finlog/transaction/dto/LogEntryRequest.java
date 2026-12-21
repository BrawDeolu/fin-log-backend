package com.finlog.transaction.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record LogEntryRequest(
        @NotBlank @Size(min = 2, max = 1000) String text, @Size(min = 1, max = 8) String currency,
        @Pattern(regexp = "text|voice") String via) {
}
