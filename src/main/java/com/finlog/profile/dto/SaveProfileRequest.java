package com.finlog.profile.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;

/** {@code onboarded} defaults to true when omitted, matching the original app. */
public record SaveProfileRequest(
        @Size(max = 80) @Pattern(regexp = "[^\\u0000]*", message = "contains a character that isn't allowed") String displayName,
        @NotBlank @Size(max = 8) @Pattern(regexp = "[^\\u0000]*", message = "contains a character that isn't allowed") String currency,
        @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal monthlyIncome,
        @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal monthlyBudget,
        @PositiveOrZero @Digits(integer = 12, fraction = 2) BigDecimal savingsTarget,
        @Size(max = 1000) @Pattern(regexp = "[^\\u0000]*", message = "contains a character that isn't allowed") String goals,
        Boolean onboarded,
        @Valid @Size(max = 30) List<BudgetItemRequest> budgetItems) {
}
