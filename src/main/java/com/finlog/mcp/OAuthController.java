package com.finlog.mcp;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.databind.JsonNode;

/**
 * What the assistants call: discovery documents, client registration, authorize, token and revoke.
 * Served at the host root (nginx maps {@code /oauth}, {@code /.well-known} and {@code /mcp} onto the
 * API's {@code /api} context path). No FinLog user token is involved here.
 */
@RestController
@RequiredArgsConstructor
public class OAuthController {

    private final McpProperties properties;
    private final com.finlog.config.FinLogProperties appProperties;
    private final OAuthClients clients;
    private final ConnectionService connections;
    private final McpRateLimiter limiter;
    private final McpCrypto crypto;

    // ------------------------------------------------------------------ O1: discovery

    @GetMapping("/.well-known/oauth-protected-resource")
    public Map<String, Object> protectedResource() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("resource", properties.resource());
        m.put("authorization_servers", List.of(properties.issuer()));
        m.put("scopes_supported", ConnectionService.SCOPES);
        m.put("bearer_methods_supported", List.of("header"));
        m.put("resource_name", "FinLog by Tazrio");
        m.put("resource_documentation", appUrl() + "/profile/apps");
        return m;
    }

    @GetMapping("/.well-known/oauth-authorization-server")
    public Map<String, Object> authorizationServer() {
        String issuer = properties.issuer();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("issuer", issuer);
        m.put("authorization_endpoint", issuer + "/oauth/authorize");
        m.put("token_endpoint", issuer + "/oauth/token");
        m.put("registration_endpoint", issuer + "/oauth/register");
        m.put("revocation_endpoint", issuer + "/oauth/revoke");
        m.put("scopes_supported", ConnectionService.SCOPES);
        m.put("response_types_supported", List.of("code"));
        m.put("grant_types_supported", List.of("authorization_code", "refresh_token"));
        m.put("code_challenge_methods_supported", List.of("S256"));
        m.put("token_endpoint_auth_methods_supported", List.of("none", "client_secret_post", "client_secret_basic"));
        m.put("client_id_metadata_document_supported", true);
        return m;
    }

    // ------------------------------------------------------------------ O2: registration

    @PostMapping("/oauth/register")
    public ResponseEntity<Map<String, Object>> register(@RequestBody JsonNode body, HttpServletRequest request) {
        if (limiter.tryAcquire("register:" + McpCrypto.clientAddress(request), 20, Duration.ofHours(1)) > 0) {
            return oauthError(HttpStatus.TOO_MANY_REQUESTS, "invalid_client_metadata", "Too many registrations. Try again later.");
        }
        if (!body.isObject()) {
            return oauthError(HttpStatus.BAD_REQUEST, "invalid_client_metadata", "Send a JSON object.");
        }
        OAuthClients.Registered registered;
        try {
            registered = clients.register(body);
        } catch (OAuthClients.InvalidMetadata e) {
            return oauthError(HttpStatus.BAD_REQUEST, e.code(), e.getMessage());
        }
        OAuthClients.Client c = registered.client();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("client_id", c.clientId());
        if (registered.secret() != null) {
            m.put("client_secret", registered.secret());
            m.put("client_secret_expires_at", 0);
        }
        m.put("client_id_issued_at", System.currentTimeMillis() / 1000);
        m.put("client_name", c.name());
        m.put("redirect_uris", c.redirectUris());
        m.put("grant_types", List.of("authorization_code", "refresh_token"));
        m.put("response_types", List.of("code"));
        m.put("token_endpoint_auth_method", c.authMethod());
        m.put("scope", String.join(" ", ConnectionService.SCOPES));
        if (c.logoUri() != null) {
            m.put("logo_uri", c.logoUri());
        }
        if (c.clientUri() != null) {
            m.put("client_uri", c.clientUri());
        }
        return ResponseEntity.status(HttpStatus.CREATED).header(HttpHeaders.CACHE_CONTROL, "no-store").body(m);
    }

    // ------------------------------------------------------------------ O3: authorize

    @GetMapping("/oauth/authorize")
    public ResponseEntity<String> authorize(
            @RequestParam(name = "response_type", required = false) String responseType,
            @RequestParam(name = "client_id", required = false) String clientId,
            @RequestParam(name = "redirect_uri", required = false) String redirectUri,
            @RequestParam(name = "code_challenge", required = false) String codeChallenge,
            @RequestParam(name = "code_challenge_method", required = false) String method,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String scope,
            @RequestParam(required = false) String resource,
            HttpServletRequest request) {
        if (limiter.tryAcquire("authorize:" + McpCrypto.clientAddress(request), 30, Duration.ofMinutes(1)) > 0) {
            return page(HttpStatus.TOO_MANY_REQUESTS, "Too many attempts. Wait a minute and try again.");
        }
        // Unknown client or redirect: an error page, never a redirect to an unchecked address.
        Optional<OAuthClients.Client> found = clients.find(clientId);
        if (found.isEmpty() || redirectUri == null || !found.get().redirectUris().contains(redirectUri)) {
            return page(HttpStatus.BAD_REQUEST,
                    "This app isn't set up correctly: its address wasn't recognised. Go back to the app and try again.");
        }
        OAuthClients.Client client = found.get();

        String error = null;
        if (!"code".equals(responseType)) {
            error = "unsupported_response_type";
        } else if (codeChallenge == null || codeChallenge.isBlank() || codeChallenge.length() > 128
                || !"S256".equals(method)) {
            error = "invalid_request";
        } else if (resource != null && !resource.isBlank() && !resource.equals(properties.resource())) {
            error = "invalid_target";
        }
        if (error != null) {
            return redirect(ConnectionService.redirect(redirectUri, null, error, state));
        }

        List<String> scopes = new ArrayList<>();
        if (scope != null) {
            for (String s : scope.trim().split("\\s+")) {
                if (ConnectionService.SCOPES.contains(s) && !scopes.contains(s)) {
                    scopes.add(s);
                }
            }
        }
        List<String> granted = scopes.isEmpty()
                ? ConnectionService.SCOPES
                : ConnectionService.SCOPES.stream().filter(scopes::contains).toList();

        UUID id = connections.createRequest(client, redirectUri, state, codeChallenge, granted, properties.resource());
        return redirect(appUrl() + "/connect?request=" + id);
    }

    // ------------------------------------------------------------------ O4: token

    @PostMapping(value = "/oauth/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Map<String, Object>> token(
            @RequestParam Map<String, String> form,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            HttpServletRequest request) {
        if (limiter.tryAcquire("token:" + McpCrypto.clientAddress(request), 30, Duration.ofMinutes(1)) > 0) {
            return oauthError(HttpStatus.TOO_MANY_REQUESTS, "invalid_request", "Too many requests. Wait a minute.");
        }
        String[] basic = basicCredentials(authorization);
        String clientId = basic != null ? basic[0] : form.get("client_id");
        String secret = basic != null ? basic[1] : form.get("client_secret");

        Optional<OAuthClients.Client> found = clients.find(clientId);
        if (found.isEmpty() || !authenticated(found.get(), secret)) {
            return oauthError(HttpStatus.BAD_REQUEST, "invalid_client", "Unknown client or wrong secret.");
        }
        OAuthClients.Client client = found.get();
        String resource = form.get("resource");
        if (resource != null && !resource.isBlank() && !resource.equals(properties.resource())) {
            return oauthError(HttpStatus.BAD_REQUEST, "invalid_target", "Unknown resource.");
        }

        String grant = form.get("grant_type");
        if ("authorization_code".equals(grant)) {
            String code = form.get("code");
            if (code == null || code.isBlank()) {
                return oauthError(HttpStatus.BAD_REQUEST, "invalid_request", "code is required.");
            }
            Optional<ConnectionService.CodeGrant> grantRow = connections.consumeCode(code);
            if (grantRow.isEmpty() || !grantRow.get().clientPk().equals(client.id())
                    || !grantRow.get().redirectUri().equals(form.get("redirect_uri"))
                    || !McpCrypto.pkceMatches(form.get("code_verifier"), grantRow.get().challenge())) {
                return oauthError(HttpStatus.BAD_REQUEST, "invalid_grant", "The code is wrong, used or expired.");
            }
            return tokens(connections.issueTokens(grantRow.get().connectionId()));
        }
        if ("refresh_token".equals(grant)) {
            String refresh = form.get("refresh_token");
            if (refresh == null || refresh.isBlank()) {
                return oauthError(HttpStatus.BAD_REQUEST, "invalid_request", "refresh_token is required.");
            }
            Optional<ConnectionService.RefreshGrant> row = connections.consumeRefresh(refresh);
            if (row.isEmpty() || !row.get().clientPk().equals(client.id())) {
                return oauthError(HttpStatus.BAD_REQUEST, "invalid_grant", "The refresh token is wrong, used or expired.");
            }
            return tokens(connections.issueTokens(row.get().connectionId()));
        }
        return oauthError(HttpStatus.BAD_REQUEST, "unsupported_grant_type", "Use authorization_code or refresh_token.");
    }

    // ------------------------------------------------------------------ O5: revoke

    @PostMapping(value = "/oauth/revoke", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Void> revoke(@RequestParam Map<String, String> form, HttpServletRequest request) {
        String token = form.get("token");
        if (token != null && !token.isBlank()
                && limiter.tryAcquire("revoke:" + McpCrypto.clientAddress(request), 30, Duration.ofMinutes(1)) == 0) {
            connections.revokeToken(token);
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }

    // ------------------------------------------------------------------ helpers

    private boolean authenticated(OAuthClients.Client client, String secret) {
        if ("none".equals(client.authMethod())) {
            return true; // public client: PKCE is the proof
        }
        return secret != null && crypto.matches(secret, client.secretHash());
    }

    private static String[] basicCredentials(String header) {
        if (header == null || !header.regionMatches(true, 0, "Basic ", 0, 6)) {
            return null;
        }
        try {
            String decoded = new String(Base64.getDecoder().decode(header.substring(6).trim()), StandardCharsets.UTF_8);
            int i = decoded.indexOf(':');
            if (i < 0) {
                return null;
            }
            return new String[] {
                java.net.URLDecoder.decode(decoded.substring(0, i), StandardCharsets.UTF_8),
                java.net.URLDecoder.decode(decoded.substring(i + 1), StandardCharsets.UTF_8)};
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static ResponseEntity<Map<String, Object>> tokens(ConnectionService.TokenPair pair) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("access_token", pair.accessToken());
        m.put("token_type", "Bearer");
        m.put("expires_in", ConnectionService.ACCESS_TTL.toSeconds());
        m.put("refresh_token", pair.refreshToken());
        m.put("scope", String.join(" ", pair.scopes()));
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").header("Pragma", "no-cache").body(m);
    }

    private static ResponseEntity<Map<String, Object>> oauthError(HttpStatus status, String error, String description) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("error", error);
        m.put("error_description", description);
        return ResponseEntity.status(status).header(HttpHeaders.CACHE_CONTROL, "no-store").body(m);
    }

    private static ResponseEntity<String> redirect(String location) {
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(location))
                .header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }

    private static ResponseEntity<String> page(HttpStatus status, String message) {
        String html = "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>FinLog</title>"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"></head>"
                + "<body style=\"font-family:system-ui,sans-serif;max-width:32rem;margin:4rem auto;padding:0 1rem\">"
                + "<h1>FinLog</h1><p>" + HtmlUtils.htmlEscape(message) + "</p></body></html>";
        return ResponseEntity.status(status).contentType(MediaType.TEXT_HTML).body(html);
    }

    private String appUrl() {
        String url = appProperties.appUrl();
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
