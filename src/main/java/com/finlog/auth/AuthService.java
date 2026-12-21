package com.finlog.auth;

import com.finlog.auth.dto.AuthResponse;
import com.finlog.auth.dto.ConfirmationPendingResponse;
import com.finlog.auth.dto.RegisterRequest;
import com.finlog.config.FinLogProperties;
import com.finlog.mail.EmailSender;
import com.finlog.profile.Profile;
import com.finlog.profile.ProfileRepository;
import com.finlog.security.GoogleIdentity;
import com.finlog.security.JwtService;
import com.finlog.user.User;
import com.finlog.user.UserRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class AuthService {

    private static final Duration CONFIRM_LINK_TTL = Duration.ofHours(24);
    private static final Duration RESET_LINK_TTL = Duration.ofHours(1);
    private static final Duration LOGIN_CODE_TTL = Duration.ofMinutes(10);
    private static final Duration EMAIL_RESEND_COOLDOWN = Duration.ofSeconds(60);
    private static final int MAX_CODE_ATTEMPTS = 5;
    /** Two tabs refreshing at the same moment shouldn't look like token theft. */
    private static final Duration REFRESH_REUSE_GRACE = Duration.ofSeconds(10);

    private final UserRepository userRepository;
    private final ProfileRepository profileRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final EmailTokenRepository emailTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final EmailSender emailSender;
    private final FinLogProperties properties;
    private final com.finlog.mcp.ConnectionService assistantConnections;

    /** Returns an {@link AuthResponse}, or a {@link ConfirmationPendingResponse} when email confirmation is on. */
    @Transactional
    public Object register(RegisterRequest request) {
        String email = normalize(request.email());
        if (userRepository.existsByEmail(email)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email is already registered");
        }

        boolean confirm = properties.auth().requireEmailConfirmation();
        User user = new User();
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setEmailVerified(!confirm);
        user = userRepository.save(user);
        createProfile(user, request.displayName());

        if (confirm) {
            sendConfirmationEmail(user);
            return new ConfirmationPendingResponse(
                    true, email, "Check your email to confirm your account, then sign in.");
        }
        return issueSession(user);
    }

    @Transactional
    public AuthResponse login(String rawEmail, String password) {
        User user = userRepository.findByEmail(normalize(rawEmail)).orElse(null);
        if (user == null
                || user.getPasswordHash() == null
                || !passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
        }
        if (!user.isEmailVerified() && properties.auth().requireEmailConfirmation()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Email not confirmed");
        }
        return issueSession(user);
    }

    /**
     * Matches by Google ID, then by email (linking Google to that account), else creates an account.
     * The identity must already be verified, with a verified email.
     */
    @Transactional
    public AuthResponse google(GoogleIdentity identity) {
        User user = userRepository.findByGoogleId(identity.subject()).orElse(null);
        if (user == null) {
            String email = normalize(identity.email());
            user = userRepository.findByEmail(email).orElse(null);
            if (user == null) {
                user = new User();
                user.setEmail(email);
                user.setGoogleId(identity.subject());
                user.setEmailVerified(true);
                user = userRepository.save(user);
                createProfile(user, identity.name());
            } else if (user.getGoogleId() == null) {
                if (!user.isEmailVerified()) {
                    // Nobody proved they own this inbox when the password was set, so the password
                    // can't be trusted; Google has now verified the real owner.
                    user.setPasswordHash(null);
                    user.setEmailVerified(true);
                }
                user.setGoogleId(identity.subject());
            } else {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Email is already registered");
            }
        }
        return issueSession(user);
    }

    /** Rotates the refresh token: the presented one is revoked and a new pair is issued. */
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public AuthResponse refresh(String rawRefreshToken) {
        RefreshToken token = refreshTokenRepository
                .findByTokenHash(Tokens.sha256(rawRefreshToken))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid refresh token"));
        Instant now = Instant.now();
        if (token.getRevokedAt() != null) {
            // A rotated-out token replayed later means it leaked: end every session for this user.
            // Committed despite the exception (noRollbackFor).
            if (token.getRevokedAt().isBefore(now.minus(REFRESH_REUSE_GRACE))) {
                refreshTokenRepository.revokeAllForUser(token.getUser().getId(), now);
            }
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid refresh token");
        }
        if (token.getExpiresAt().isBefore(now)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Refresh token expired");
        }
        token.setRevokedAt(now);
        return issueSession(token.getUser());
    }

    /** Ends the session belonging to this refresh token. Unknown tokens are ignored. */
    @Transactional
    public void logout(String rawRefreshToken) {
        refreshTokenRepository.findByTokenHash(Tokens.sha256(rawRefreshToken)).ifPresent(token -> {
            if (token.getRevokedAt() == null) {
                token.setRevokedAt(Instant.now());
            }
        });
    }

    /** Confirms the email from the sign-up link and signs the user in. */
    @Transactional
    public AuthResponse confirmEmail(String rawToken) {
        EmailToken token = emailTokenRepository
                .findByTokenHashAndPurpose(Tokens.sha256(rawToken), EmailToken.Purpose.CONFIRM_EMAIL)
                .filter(t -> t.getUsedAt() == null && t.getExpiresAt().isAfter(Instant.now()))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Confirmation link is invalid or has expired"));
        token.setUsedAt(Instant.now());
        User user = token.getUser();
        user.setEmailVerified(true);
        return issueSession(user);
    }

    /** Re-sends the confirmation link. Silent for unknown or already-confirmed emails. */
    @Transactional
    public void resendConfirmation(String rawEmail) {
        userRepository
                .findByEmail(normalize(rawEmail))
                .filter(user -> !user.isEmailVerified())
                .ifPresent(this::sendConfirmationEmail);
    }

    /**
     * Emails a 6-digit sign-in code to an existing account (never creates one). Silent for unknown
     * emails so the endpoint can't be used to discover who has an account.
     */
    @Transactional
    public void sendLoginCode(String rawEmail) {
        User user = userRepository.findByEmail(normalize(rawEmail)).orElse(null);
        if (user == null) {
            return;
        }
        enforceCooldown(user, EmailToken.Purpose.LOGIN_CODE);
        String code = Tokens.sixDigitCode();
        saveEmailToken(user, EmailToken.Purpose.LOGIN_CODE, code, LOGIN_CODE_TTL);
        emailSender.send(
                user.getEmail(),
                "Your FinLog sign-in code",
                """
                Your FinLog sign-in code is %s

                It expires in %d minutes. If you didn't ask for it, you can ignore this email.
                """
                        .formatted(code, LOGIN_CODE_TTL.toMinutes()));
    }

    /** Checks the latest sign-in code for this email. Using a code also confirms the email. */
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public AuthResponse verifyLoginCode(String rawEmail, String code) {
        ResponseStatusException invalid = new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired code");
        User user = userRepository.findByEmail(normalize(rawEmail)).orElseThrow(() -> invalid);
        EmailToken token = emailTokenRepository
                .findFirstByUserIdAndPurposeOrderByCreatedAtDesc(user.getId(), EmailToken.Purpose.LOGIN_CODE)
                .filter(t -> t.getUsedAt() == null
                        && t.getExpiresAt().isAfter(Instant.now())
                        && t.getAttempts() < MAX_CODE_ATTEMPTS)
                .orElseThrow(() -> invalid);
        if (!Tokens.hashMatches(code, token.getTokenHash())) {
            // Committed despite the exception (noRollbackFor), so guesses are capped.
            token.setAttempts(token.getAttempts() + 1);
            throw invalid;
        }
        token.setUsedAt(Instant.now());
        user.setEmailVerified(true);
        return issueSession(user);
    }

    /**
     * Emails a reset link. Silent for unknown emails so it can't be used to discover who has an account.
     * Google-only accounts get the same email; resetting sets their first password.
     */
    @Transactional
    public void forgotPassword(String rawEmail) {
        User user = userRepository.findByEmail(normalize(rawEmail)).orElse(null);
        if (user == null) {
            return;
        }
        enforceCooldown(user, EmailToken.Purpose.PASSWORD_RESET);
        String token = Tokens.randomToken();
        saveEmailToken(user, EmailToken.Purpose.PASSWORD_RESET, token, RESET_LINK_TTL);
        String link = properties.appUrl().replaceAll("/+$", "") + "/auth/reset?token=" + token;
        emailSender.send(
                user.getEmail(),
                "Reset your FinLog password",
                """
                Someone asked to reset the password for your FinLog account.

                Choose a new password here:
                %s

                The link works once and expires in 1 hour. If you didn't ask for this, you can ignore this email.
                """
                        .formatted(link));
    }

    /** Sets the new password, confirms the email, ends every other session and signs the person in. */
    @Transactional
    public AuthResponse resetPassword(String rawToken, String newPassword) {
        EmailToken token = emailTokenRepository
                .findByTokenHashAndPurpose(Tokens.sha256(rawToken), EmailToken.Purpose.PASSWORD_RESET)
                .filter(t -> t.getUsedAt() == null && t.getExpiresAt().isAfter(Instant.now()))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "This link has expired. Ask for a new one."));
        Instant now = Instant.now();
        token.setUsedAt(now);
        User user = token.getUser();
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setEmailVerified(true);
        refreshTokenRepository.revokeAllForUser(user.getId(), now);
        assistantConnections.revokeAllForUser(user.getId());
        return issueSession(user);
    }

    /** Changes the password, or sets the first one when the account has none (then no current password is needed). */
    @Transactional
    public void changePassword(UUID userId, String currentPassword, String newPassword, String keepRefreshToken) {
        User user = userRepository
                .findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unauthorized"));
        if (user.getPasswordHash() != null
                && (currentPassword == null || !passwordEncoder.matches(currentPassword, user.getPasswordHash()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Your current password is wrong.");
        }
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        assistantConnections.revokeAllForUser(userId);
        if (keepRefreshToken != null && !keepRefreshToken.isBlank()) {
            String keepHash = Tokens.sha256(keepRefreshToken);
            refreshTokenRepository.revokeOthersForUser(userId, keepHash, Instant.now());
        }
    }

    private AuthResponse issueSession(User user) {
        Instant now = Instant.now();
        if (user.isDisabled()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This account is disabled. Contact support.");
        }
        promoteConfiguredAdmin(user, now);
        user.setLastSignInAt(now);
        String refreshToken = Tokens.randomToken();
        RefreshToken session = new RefreshToken();
        session.setUser(user);
        session.setTokenHash(Tokens.sha256(refreshToken));
        session.setExpiresAt(now.plus(properties.auth().refreshTokenDays(), ChronoUnit.DAYS));
        refreshTokenRepository.save(session);

        String accessToken = jwtService.generateToken(user.getId(), user.getEmail());
        Instant expiresAt = now.plus(properties.jwt().expirationMinutes(), ChronoUnit.MINUTES);
        return new AuthResponse(accessToken, refreshToken, expiresAt, user.getId(), user.getEmail());
    }

    /** Emails listed in ADMIN_EMAILS become admins when they sign in. */
    private void promoteConfiguredAdmin(User user, Instant now) {
        if (properties.admin() == null || properties.admin().emails() == null || "admin".equals(user.getRole())) {
            return;
        }
        boolean listed = java.util.Arrays.stream(properties.admin().emails().split(","))
                .map(String::trim)
                .anyMatch(e -> !e.isEmpty() && e.equalsIgnoreCase(user.getEmail()));
        if (listed) {
            user.setRole("admin");
            user.setRoleUpdatedAt(now);
        }
    }

    /** Admin action: sends the confirmation email again. */
    @Transactional
    public void resendConfirmationForAdmin(User user) {
        if (user.isEmailVerified()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This email is already confirmed.");
        }
        sendConfirmationEmail(user);
    }

    private void sendConfirmationEmail(User user) {
        enforceCooldown(user, EmailToken.Purpose.CONFIRM_EMAIL);
        String token = Tokens.randomToken();
        saveEmailToken(user, EmailToken.Purpose.CONFIRM_EMAIL, token, CONFIRM_LINK_TTL);
        String link = properties.appUrl().replaceAll("/+$", "") + "/auth/confirm?token=" + token;
        emailSender.send(
                user.getEmail(),
                "Confirm your FinLog account",
                """
                Welcome to FinLog!

                Confirm your email to start logging:
                %s

                The link expires in 24 hours. If you didn't sign up, you can ignore this email.
                """
                        .formatted(link));
    }

    private void enforceCooldown(User user, EmailToken.Purpose purpose) {
        emailTokenRepository
                .findFirstByUserIdAndPurposeOrderByCreatedAtDesc(user.getId(), purpose)
                .filter(t -> t.getCreatedAt().isAfter(Instant.now().minus(EMAIL_RESEND_COOLDOWN)))
                .ifPresent(t -> {
                    throw new ResponseStatusException(
                            HttpStatus.TOO_MANY_REQUESTS, "Please wait a minute before requesting another email");
                });
    }

    private void saveEmailToken(User user, EmailToken.Purpose purpose, String secret, Duration ttl) {
        EmailToken token = new EmailToken();
        token.setUser(user);
        token.setPurpose(purpose);
        token.setTokenHash(Tokens.sha256(secret));
        token.setExpiresAt(Instant.now().plus(ttl));
        emailTokenRepository.save(token);
    }

    private void createProfile(User user, String displayName) {
        Profile profile = new Profile();
        profile.setUser(user);
        if (displayName != null && displayName.length() > 80) {
            displayName = displayName.substring(0, 80);
        }
        profile.setDisplayName(displayName);
        profileRepository.save(profile);
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase();
    }
}
