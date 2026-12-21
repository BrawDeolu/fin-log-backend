package com.finlog.profile.dto;

import com.finlog.profile.BudgetItem;
import com.finlog.profile.Profile;
import java.math.BigDecimal;
import java.util.List;

public record ProfileResponse(
        String displayName,
        String currency,
        BigDecimal monthlyIncome,
        BigDecimal monthlyBudget,
        BigDecimal savingsTarget,
        String goals,
        boolean onboarded,
        List<BudgetItem> budgetItems,
        String avatarUrl) {

    /** Without the photo link: for places (like the coach's prompt) that don't need it. */
    public static ProfileResponse from(Profile profile) {
        return from(profile, null);
    }

    public static ProfileResponse from(Profile profile, String avatarUrl) {
        return new ProfileResponse(
                profile.getDisplayName(),
                profile.getCurrency(),
                profile.getMonthlyIncome(),
                profile.getMonthlyBudget(),
                profile.getSavingsTarget(),
                profile.getGoals(),
                profile.isOnboarded(),
                profile.getBudgetItems(),
                avatarUrl);
    }
}
