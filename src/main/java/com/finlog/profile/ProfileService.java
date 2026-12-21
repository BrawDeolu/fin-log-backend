package com.finlog.profile;

import com.finlog.profile.dto.ProfileResponse;
import com.finlog.profile.dto.SaveProfileRequest;
import com.finlog.user.User;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class ProfileService {

    private final ProfileRepository profileRepository;
    private final AvatarStorage avatarStorage;

    @Transactional(readOnly = true)
    public ProfileResponse getProfile(User user) {
        return respond(findOrThrow(user));
    }

    @Transactional
    public ProfileResponse saveProfile(User user, SaveProfileRequest request) {
        Profile profile = findOrThrow(user);
        profile.setDisplayName(request.displayName());
        profile.setCurrency(request.currency());
        profile.setMonthlyIncome(request.monthlyIncome());
        profile.setMonthlyBudget(request.monthlyBudget());
        profile.setSavingsTarget(request.savingsTarget());
        profile.setGoals(request.goals());
        profile.setOnboarded(request.onboarded() == null || request.onboarded());
        profile.setBudgetItems(
                request.budgetItems() == null
                        ? List.of()
                        : request.budgetItems().stream()
                                .map(i -> new BudgetItem(i.label(), i.amount()))
                                .toList());
        return respond(profile);
    }

    ProfileResponse respond(Profile profile) {
        return ProfileResponse.from(profile, avatarStorage.urlFor(profile));
    }

    private Profile findOrThrow(User user) {
        return profileRepository
                .findByUserId(user.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Profile not found"));
    }
}
