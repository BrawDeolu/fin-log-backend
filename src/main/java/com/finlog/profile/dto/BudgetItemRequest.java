package com.finlog.profile.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record BudgetItemRequest(
        @NotBlank @Size(max = 60) String label, @PositiveOrZero BigDecimal amount) {
}
