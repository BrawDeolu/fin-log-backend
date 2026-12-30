package com.finlog.account;

import com.finlog.auth.EmailTokenRepository;
import com.finlog.auth.RefreshTokenRepository;
import com.finlog.insight.InsightRepository;
import com.finlog.newsletter.NewsletterService;
import com.finlog.notification.NotificationSettingsRepository;
import com.finlog.profile.AvatarStorage;
import com.finlog.profile.ProfileRepository;
import com.finlog.transaction.TransactionRepository;
import com.finlog.user.User;
import com.finlog.user.UserRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class AccountService {

    private final UserRepository userRepository;
    private final ProfileRepository profileRepository;
    private final TransactionRepository transactionRepository;
    private final InsightRepository insightRepository;
    private final NotificationSettingsRepository notificationSettingsRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final EmailTokenRepository emailTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final AvatarStorage avatarStorage;
    private final NewsletterService newsletterService;

    /** Deletes the user and everything they own. Their refresh tokens go with them, so every session ends. */
    @Transactional
    public void delete(UUID userId, AccountDeleteRequest request) {
        User user = userRepository
                .findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unauthorized"));

        if (user.getPasswordHash() != null) {
            if (request.password() == null || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That password is wrong.");
            }
        } else if (!"DELETE".equals(request.confirm())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Type DELETE to confirm.");
        }

        deleteAccountAndData(user);
    }

    /** Removes the user and everything they own, then their photo file. Also used by the admin dashboard. */
    @Transactional
    public void deleteAccountAndData(User user) {
        UUID userId = user.getId();
        String avatarKey = profileRepository.findAvatarKeyByUserId(userId).orElse(null);

        newsletterService.accountDeleted(user);
        transactionRepository.deleteAllForUser(userId);
        insightRepository.deleteAllForUser(userId);
        notificationSettingsRepository.deleteAllForUser(userId);
        profileRepository.deleteAllForUser(userId);
        refreshTokenRepository.deleteAllForUser(userId);
        emailTokenRepository.deleteAllForUser(userId);
        userRepository.delete(user);
        userRepository.flush();

        avatarStorage.delete(avatarKey);
    }
}
