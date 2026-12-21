package com.finlog.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.finlog.config.FinLogProperties;
import com.finlog.mail.EmailSender;
import com.finlog.profile.ProfileRepository;
import com.finlog.security.JwtService;
import com.finlog.user.User;
import com.finlog.user.UserRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

class AuthServicePasswordTest {

    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenRepository refreshTokens = mock(RefreshTokenRepository.class);
    private final EmailTokenRepository emailTokens = mock(EmailTokenRepository.class);
    private final EmailSender emailSender = mock(EmailSender.class);
    private final JwtService jwt = mock(JwtService.class);
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private AuthService service;
    private User user;

    @BeforeEach
    void setUp() {
        FinLogProperties properties = new FinLogProperties(
                new FinLogProperties.Jwt("x", 60), new FinLogProperties.Auth(30, false),
                "https://app.finlog.ng/", null, null, null, null, null, null, null, null);
        service = new AuthService(
                users, mock(ProfileRepository.class), refreshTokens, emailTokens, encoder, jwt, emailSender, properties,
                mock(com.finlog.mcp.ConnectionService.class));
        user = new User();
        user.setId(UUID.randomUUID());
        user.setEmail("ada@example.com");
        user.setPasswordHash(encoder.encode("old-password"));
        when(users.findByEmail("ada@example.com")).thenReturn(Optional.of(user));
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(jwt.generateToken(any(), any())).thenReturn("jwt");
    }

    @Test
    void forgotSendsALinkToAKnownEmail() {
        service.forgotPassword(" Ada@Example.com ");

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(emailSender).send(eq("ada@example.com"), any(), body.capture());
        assertThat(body.getValue()).contains("https://app.finlog.ng/auth/reset?token=");
        ArgumentCaptor<EmailToken> saved = ArgumentCaptor.forClass(EmailToken.class);
        verify(emailTokens).save(saved.capture());
        assertThat(saved.getValue().getPurpose()).isEqualTo(EmailToken.Purpose.PASSWORD_RESET);
        assertThat(saved.getValue().getExpiresAt()).isBefore(Instant.now().plus(61, ChronoUnit.MINUTES));
    }

    @Test
    void forgotIsSilentForUnknownEmails() {
        service.forgotPassword("nobody@example.com");

        verify(emailSender, never()).send(any(), any(), any());
    }

    @Test
    void forgotWithinAMinuteIsRateLimited() {
        EmailToken recent = new EmailToken();
        recent.setCreatedAt(Instant.now().minusSeconds(10));
        when(emailTokens.findFirstByUserIdAndPurposeOrderByCreatedAtDesc(user.getId(), EmailToken.Purpose.PASSWORD_RESET))
                .thenReturn(Optional.of(recent));

        assertThatThrownBy(() -> service.forgotPassword("ada@example.com"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(429));
    }

    private EmailToken resetToken(Instant expiresAt, Instant usedAt) {
        EmailToken token = new EmailToken();
        token.setUser(user);
        token.setPurpose(EmailToken.Purpose.PASSWORD_RESET);
        token.setExpiresAt(expiresAt);
        token.setUsedAt(usedAt);
        when(emailTokens.findByTokenHashAndPurpose(Tokens.sha256("secret"), EmailToken.Purpose.PASSWORD_RESET))
                .thenReturn(Optional.of(token));
        return token;
    }

    @Test
    void resetSetsThePasswordConfirmsTheEmailAndEndsOtherSessions() {
        user.setEmailVerified(false);
        EmailToken token = resetToken(Instant.now().plusSeconds(600), null);

        var session = service.resetPassword("secret", "brand-new-password");

        assertThat(session.token()).isEqualTo("jwt");
        assertThat(encoder.matches("brand-new-password", user.getPasswordHash())).isTrue();
        assertThat(user.isEmailVerified()).isTrue();
        assertThat(token.getUsedAt()).isNotNull();
        verify(refreshTokens).revokeAllForUser(eq(user.getId()), any());
    }

    @Test
    void resetLinkWorksOnlyOnce() {
        resetToken(Instant.now().plusSeconds(600), Instant.now().minusSeconds(5));

        assertThatThrownBy(() -> service.resetPassword("secret", "brand-new-password"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(400);
                    assertThat(e.getReason()).isEqualTo("This link has expired. Ask for a new one.");
                });
    }

    @Test
    void expiredOrUnknownResetLinkIsRejected() {
        resetToken(Instant.now().minusSeconds(1), null);

        assertThatThrownBy(() -> service.resetPassword("secret", "brand-new-password"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.resetPassword("other", "brand-new-password"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void changePasswordNeedsTheCurrentOne() {
        service.changePassword(user.getId(), "old-password", "brand-new-password", null);
        assertThat(encoder.matches("brand-new-password", user.getPasswordHash())).isTrue();

        assertThatThrownBy(() -> service.changePassword(user.getId(), "wrong", "another-password", null))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getReason()).isEqualTo("Your current password is wrong."));
        assertThatThrownBy(() -> service.changePassword(user.getId(), null, "another-password", null))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void googleOnlyAccountCanSetAFirstPassword() {
        user.setPasswordHash(null);

        service.changePassword(user.getId(), null, "first-password", null);

        assertThat(encoder.matches("first-password", user.getPasswordHash())).isTrue();
    }
}
