package com.finlog.profile.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;

/** {@code onboarded} defaults to true when omitted, matching the original app. */
public record SaveProfileRequest(
        @Size(max = 80) String displayName,
        @NotBlank @Size(max = 8) String currency,
        @PositiveOrZero BigDecimal monthlyIncome,
        @PositiveOrZero BigDecimal monthlyBudget,
        @PositiveOrZero BigDecimal savingsTarget,
        @Size(max = 1000) String goals,
        Boolean onboarded,
        @Valid @Size(max = 30) List<BudgetItemRequest> budgetItems) {
}
