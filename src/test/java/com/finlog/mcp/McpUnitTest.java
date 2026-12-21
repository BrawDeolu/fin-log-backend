package com.finlog.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class McpUnitTest {

    private static final String VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";

    private static String challenge(String verifier) throws Exception {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void pkceAcceptsTheMatchingVerifierOnly() throws Exception {
        String challenge = challenge(VERIFIER);
        assertThat(challenge).isEqualTo("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"); // RFC 7636 appendix B
        assertThat(McpCrypto.pkceMatches(VERIFIER, challenge)).isTrue();
        assertThat(McpCrypto.pkceMatches(VERIFIER + "x", challenge)).isFalse();
        assertThat(McpCrypto.pkceMatches("short", challenge("short"))).isFalse();
        assertThat(McpCrypto.pkceMatches(null, challenge)).isFalse();
    }

    @Test
    void hashesAreKeyedAndStable() {
        McpCrypto a = new McpCrypto(new McpProperties("https://x/mcp", "", "key-a-key-a-key-a-key-a-key-a-key-a!"));
        McpCrypto b = new McpCrypto(new McpProperties("https://x/mcp", "", "key-b-key-b-key-b-key-b-key-b-key-b!"));
        assertThat(a.hash("token")).isEqualTo(a.hash("token")).isNotEqualTo(b.hash("token")).hasSize(64);
        assertThat(a.matches("token", a.hash("token"))).isTrue();
        assertThat(a.matches("other", a.hash("token"))).isFalse();
    }

    @Test
    void redirectUrisMustBeHttpsOrLocalhost() {
        assertThat(OAuthClients.validRedirect("https://claude.ai/api/mcp/auth_callback")).isTrue();
        assertThat(OAuthClients.validRedirect("http://localhost:3118/callback")).isTrue();
        assertThat(OAuthClients.validRedirect("http://127.0.0.1/cb")).isTrue();
        assertThat(OAuthClients.validRedirect("http://evil.example/cb")).isFalse();
        assertThat(OAuthClients.validRedirect("https://claude.ai/cb#frag")).isFalse();
        assertThat(OAuthClients.validRedirect("https://user@claude.ai/cb")).isFalse();
        assertThat(OAuthClients.validRedirect("javascript:alert(1)")).isFalse();
        assertThat(OAuthClients.validRedirect("")).isFalse();
    }

    @Test
    void onlyHttpsUrlsWithAPathAreMetadataDocuments() {
        assertThat(OAuthClients.isMetadataUrl("https://app.example/client.json")).isTrue();
        assertThat(OAuthClients.isMetadataUrl("https://app.example")).isFalse();
        assertThat(OAuthClients.isMetadataUrl("http://app.example/client.json")).isFalse();
        assertThat(OAuthClients.isMetadataUrl("finlog_abc")).isFalse();
    }

    @Test
    void redirectCarriesCodeAndState() {
        assertThat(ConnectionService.redirect("https://claude.ai/cb", "flc_abc", null, "s 1"))
                .isEqualTo("https://claude.ai/cb?code=flc_abc&state=s%201");
        assertThat(ConnectionService.redirect("https://claude.ai/cb?x=1", null, "access_denied", null))
                .isEqualTo("https://claude.ai/cb?x=1&error=access_denied");
    }

    @Test
    void issuerIsTheResourceWithoutMcp() {
        assertThat(new McpProperties("https://fin-log-api.tazrio.com/mcp", "", "k").issuer())
                .isEqualTo("https://fin-log-api.tazrio.com");
        assertThat(new McpProperties("http://localhost:8080/api/mcp", "", "k").issuer())
                .isEqualTo("http://localhost:8080/api");
    }

    @Test
    void trustedHostsAreTrimmedAndLowerCased() {
        assertThat(new McpProperties("https://x/mcp", " Claude.ai, chatgpt.com ,", "k").trustedHostSet())
                .containsExactlyInAnyOrder("claude.ai", "chatgpt.com");
    }

    @Test
    void rateLimiterAllowsTheLimitThenTellsWhenToRetry() {
        McpRateLimiter limiter = new McpRateLimiter();
        Duration minute = Duration.ofMinutes(1);
        for (int i = 0; i < 3; i++) {
            assertThat(limiter.tryAcquire("k", 3, minute, 101_000)).isZero();
        }
        assertThat(limiter.tryAcquire("k", 3, minute, 111_000)).isEqualTo(50);
        assertThat(limiter.tryAcquire("other", 3, minute, 111_000)).isZero();
        assertThat(limiter.tryAcquire("k", 3, minute, 161_001)).isZero();
    }

    @Test
    void entryMessagesUseSymbolsAndTrimZeros() {
        assertThat(McpTools.symbol("NGN") + McpTools.money(new BigDecimal("4800.00"))).isEqualTo("\u20A64,800");
        assertThat(McpTools.money(new BigDecimal("12.50"))).isEqualTo("12.5");
        assertThat(McpTools.symbol("CHF")).isEqualTo("CHF ");
    }
}
