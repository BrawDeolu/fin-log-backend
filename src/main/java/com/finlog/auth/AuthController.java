package com.finlog.auth;

import com.finlog.auth.dto.AuthResponse;
import com.finlog.auth.dto.ChangePasswordRequest;
import com.finlog.auth.dto.EmailRequest;
import com.finlog.auth.dto.GoogleAuthRequest;
import com.finlog.auth.dto.LoginRequest;
import com.finlog.auth.dto.MeResponse;
import com.finlog.auth.dto.RefreshTokenRequest;
import com.finlog.auth.dto.RegisterRequest;
import com.finlog.auth.dto.ResetPasswordRequest;
import com.finlog.auth.dto.TokenRequest;
import com.finlog.auth.dto.VerifyCodeRequest;
import com.finlog.common.RateLimits;
import com.finlog.mcp.McpCrypto;
import com.finlog.security.GoogleIdentity;
import com.finlog.security.GoogleTokenVerifier;
import com.finlog.user.User;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private static final Map<String, Object> OK = Map.of("ok", true);

    private final AuthService authService;
    private final GoogleTokenVerifier googleTokenVerifier;
    private final RateLimits rateLimits;

    /** 200 with a session, or 202 with {@code confirmationRequired} when email confirmation is on. */
    @PostMapping("/register")
    public ResponseEntity<?> register(@Valid @RequestBody RegisterRequest request) {
        Object result = authService.register(request);
        return result instanceof AuthResponse ? ResponseEntity.ok(result) : ResponseEntity.accepted().body(result);
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        rateLimits.checkSignIn(McpCrypto.clientAddress(http), request.email());
        return authService.login(request.email(), request.password());
    }

    /** Sign in or sign up with a Google ID token from Google Identity Services. */
    @PostMapping("/google")
    public ResponseEntity<?> google(@Valid @RequestBody GoogleAuthRequest request) {
        if (!googleTokenVerifier.isConfigured()) {
            return ResponseEntity.status(503).body(Map.of("error", "Google sign-in is not configured"));
        }

        GoogleIdentity identity;
        try {
            identity = googleTokenVerifier.verify(request.idToken());
        } catch (JwtException e) {
            return ResponseEntity.status(401).body(Map.of("error", "Invalid Google token"));
        }
        if (identity.email() == null || !identity.emailVerified()) {
            return ResponseEntity.status(401).body(Map.of("error", "Google account email is not verified"));
        }
        return ResponseEntity.ok(authService.google(identity));
    }

    @PostMapping("/refresh")
    public AuthResponse refresh(@Valid @RequestBody RefreshTokenRequest request) {
        return authService.refresh(request.refreshToken());
    }

    @PostMapping("/logout")
    public Map<String, Object> logout(@Valid @RequestBody RefreshTokenRequest request) {
        authService.logout(request.refreshToken());
        return OK;
    }

    @PostMapping("/confirm-email")
    public AuthResponse confirmEmail(@Valid @RequestBody TokenRequest request) {
        return authService.confirmEmail(request.token());
    }

    @PostMapping("/resend-confirmation")
    public Map<String, Object> resendConfirmation(@Valid @RequestBody EmailRequest request) {
        authService.resendConfirmation(request.email());
        return OK;
    }

    /** Email one-time-code sign-in (used by the browser extension). Existing accounts only. */
    @PostMapping("/email-code/send")
    public Map<String, Object> sendLoginCode(@Valid @RequestBody EmailRequest request) {
        authService.sendLoginCode(request.email());
        return OK;
    }

    @PostMapping("/email-code/verify")
    public AuthResponse verifyLoginCode(
            @Valid @RequestBody VerifyCodeRequest request, HttpServletRequest http) {
        rateLimits.checkSignIn(McpCrypto.clientAddress(http), request.email());
        return authService.verifyLoginCode(request.email(), request.code());
    }

    @PostMapping("/password/forgot")
    public Map<String, Object> forgotPassword(@Valid @RequestBody EmailRequest request) {
        authService.forgotPassword(request.email());
        return OK;
    }

    @PostMapping("/password/reset")
    public AuthResponse resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        return authService.resetPassword(request.token(), request.password());
    }

    @PostMapping("/password")
    public Map<String, Object> changePassword(
            @AuthenticationPrincipal User user, @Valid @RequestBody ChangePasswordRequest request) {
        authService.changePassword(
                user.getId(), request.currentPassword(), request.newPassword(), request.refreshToken());
        return OK;
    }

    /** Session check: 200 with the current user if the access token is valid, 401 otherwise. */
    @GetMapping("/me")
    public MeResponse me(@AuthenticationPrincipal User user) {
        return new MeResponse(user.getId(), user.getEmail(), user.getPasswordHash() != null, user.getGoogleId() != null, user.getRole());
    }
}
