package com.finlog.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

class AccountServiceTest {

    private final UserRepository users = mock(UserRepository.class);
    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final TransactionRepository transactions = mock(TransactionRepository.class);
    private final InsightRepository insights = mock(InsightRepository.class);
    private final NotificationSettingsRepository settings = mock(NotificationSettingsRepository.class);
    private final RefreshTokenRepository refreshTokens = mock(RefreshTokenRepository.class);
    private final EmailTokenRepository emailTokens = mock(EmailTokenRepository.class);
    private final AvatarStorage avatars = mock(AvatarStorage.class);
    private final NewsletterService newsletter = mock(NewsletterService.class);
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final AccountService service = new AccountService(
            users, profiles, transactions, insights, settings, refreshTokens, emailTokens, encoder, avatars, newsletter);
    private final User user = new User();

    @BeforeEach
    void setUp() {
        user.setId(UUID.randomUUID());
        user.setPasswordHash(encoder.encode("my-password"));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(profiles.findAvatarKeyByUserId(user.getId())).thenReturn(Optional.of("a".repeat(32)));
    }

    @Test
    void rightPasswordDeletesEverythingTheUserOwns() {
        service.delete(user.getId(), new AccountDeleteRequest("my-password", null));

        var order = inOrder(transactions, insights, settings, profiles, refreshTokens, emailTokens, users, avatars);
        order.verify(transactions).deleteAllForUser(user.getId());
        order.verify(insights).deleteAllForUser(user.getId());
        order.verify(settings).deleteAllForUser(user.getId());
        order.verify(profiles).deleteAllForUser(user.getId());
        order.verify(refreshTokens).deleteAllForUser(user.getId());
        order.verify(emailTokens).deleteAllForUser(user.getId());
        order.verify(users).delete(user);
        order.verify(avatars).delete("a".repeat(32));
    }

    @Test
    void wrongPasswordDeletesNothing() {
        assertThatThrownBy(() -> service.delete(user.getId(), new AccountDeleteRequest("nope", null)))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
        assertThatThrownBy(() -> service.delete(user.getId(), new AccountDeleteRequest(null, "DELETE")))
                .isInstanceOf(ResponseStatusException.class);

        verify(users, never()).delete(user);
        verify(transactions, never()).deleteAllForUser(user.getId());
    }

    @Test
    void googleOnlyAccountMustTypeDelete() {
        user.setPasswordHash(null);

        assertThatThrownBy(() -> service.delete(user.getId(), new AccountDeleteRequest(null, "delete")))
                .isInstanceOf(ResponseStatusException.class);
        verify(users, never()).delete(user);

        service.delete(user.getId(), new AccountDeleteRequest(null, "DELETE"));
        verify(users).delete(user);
    }
}
