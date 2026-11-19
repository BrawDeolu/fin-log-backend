package com.finlog.security;

import com.finlog.config.FinLogProperties;
import java.util.List;
import java.util.Set;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;

/**
 * Verifies Google ID tokens: RS256 signature against Google's published keys (fetched lazily and
 * cached by Nimbus), expiry, issuer, and that the audience is one of our OAuth client IDs.
 */
@Component
public class GoogleTokenVerifier {

    private static final String JWK_SET_URI = "https://www.googleapis.com/oauth2/v3/certs";
    private static final Set<String> ISSUERS = Set.of("accounts.google.com", "https://accounts.google.com");

    private final List<String> clientIds;
    private final NimbusJwtDecoder decoder;

    public GoogleTokenVerifier(FinLogProperties properties) {
        this.clientIds = properties.google() == null || properties.google().clientIds() == null
                ? List.of()
                : properties.google().clientIds().stream().filter(id -> !id.isBlank()).toList();
        this.decoder = NimbusJwtDecoder.withJwkSetUri(JWK_SET_URI).build();
        this.decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefault(),
                new JwtClaimValidator<Object>(JwtClaimNames.ISS, iss -> iss != null && ISSUERS.contains(iss.toString())),
                new JwtClaimValidator<List<String>>(
                        JwtClaimNames.AUD, aud -> aud != null && aud.stream().anyMatch(clientIds::contains))));
    }

    public boolean isConfigured() {
        return !clientIds.isEmpty();
    }

    /**
     * @throws JwtException if the token is malformed, expired, wrongly signed, or not issued for us
     */
    public GoogleIdentity verify(String idToken) {
        Jwt jwt = decoder.decode(idToken);
        Object emailVerified = jwt.getClaims().get("email_verified");
        return new GoogleIdentity(
                jwt.getSubject(),
                jwt.getClaimAsString("email"),
                Boolean.TRUE.equals(emailVerified) || "true".equals(emailVerified),
                jwt.getClaimAsString("name"));
    }
}
