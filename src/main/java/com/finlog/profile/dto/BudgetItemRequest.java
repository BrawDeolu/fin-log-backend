package com.finlog.profile.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record BudgetItemRequest(
        @NotBlank @Size(max = 60) @Pattern(regexp = "[^\\u0000]*", message = "contains a character that isn't allowed")
                String label,
        @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal amount) {
}
