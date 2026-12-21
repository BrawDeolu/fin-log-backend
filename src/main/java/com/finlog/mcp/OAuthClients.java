package com.finlog.mcp;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Registered apps: dynamic registration (RFC 7591) and client-id metadata documents (a URL as client_id). */
@Service
@RequiredArgsConstructor
public class OAuthClients {

    public record Client(UUID id, String clientId, String secretHash, String authMethod, String name,
            String logoUri, String clientUri, List<String> redirectUris, boolean verified) {
    }

    /** Thrown with an OAuth error code ({@code invalid_redirect_uri}, {@code invalid_client_metadata}). */
    public static class InvalidMetadata extends RuntimeException {
        private final String code;

        public InvalidMetadata(String code, String description) {
            super(description);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    private static final int MAX_REDIRECTS = 10;
    private static final int MAX_DOCUMENT_BYTES = 32 * 1024;
    private static final Duration DOCUMENT_TTL = Duration.ofHours(24);

    private final JdbcClient jdbc;
    private final McpProperties properties;
    private final McpCrypto crypto;
    private final ObjectMapper mapper;

    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    // ------------------------------------------------------------------ registration

    /** Stores a client from an RFC 7591 request. Returns the client and its plain secret (null for public clients). */
    public record Registered(Client client, String secret) {
    }

    public Registered register(JsonNode body) {
        List<String> redirects = redirectUris(body.path("redirect_uris"));
        String method = body.path("token_endpoint_auth_method").isString()
                ? body.path("token_endpoint_auth_method").asString()
                : "client_secret_basic";
        if (!List.of("none", "client_secret_post", "client_secret_basic").contains(method)) {
            throw new InvalidMetadata("invalid_client_metadata", "Unsupported token_endpoint_auth_method.");
        }
        if (body.path("grant_types").isArray()) {
            for (JsonNode g : body.path("grant_types")) {
                if (!List.of("authorization_code", "refresh_token").contains(g.asString())) {
                    throw new InvalidMetadata("invalid_client_metadata", "Unsupported grant type: " + g.asString());
                }
            }
        }
        String name = name(body.path("client_name"));
        String logo = httpsOrNull(body.path("logo_uri"));
        String site = httpsOrNull(body.path("client_uri"));

        String clientId = McpCrypto.random("finlog_");
        String secret = "none".equals(method) ? null : McpCrypto.random("finlog_secret_");
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into oauth_clients(id, client_id, secret_hash, auth_method, name, logo_uri, client_uri, redirect_uris)
                        values (:id, :clientId, :secret, :method, :name, :logo, :site, :redirects)
                        """)
                .param("id", id)
                .param("clientId", clientId)
                .param("secret", secret == null ? null : crypto.hash(secret), java.sql.Types.VARCHAR)
                .param("method", method)
                .param("name", name)
                .param("logo", logo, java.sql.Types.VARCHAR)
                .param("site", site, java.sql.Types.VARCHAR)
                .param("redirects", String.join("\n", redirects))
                .update();
        return new Registered(find(clientId).orElseThrow(), secret);
    }

    // ------------------------------------------------------------------ lookup

    /** A registered client, or (for a https URL) the cached or freshly fetched metadata document. */
    public Optional<Client> find(String clientId) {
        if (clientId == null || clientId.isBlank() || clientId.length() > 500) {
            return Optional.empty();
        }
        Optional<Client> existing = load(clientId);
        if (!isMetadataUrl(clientId)) {
            return existing;
        }
        boolean fresh = existing.isPresent() && jdbc.sql("""
                        select metadata_fetched_at > :since from oauth_clients where client_id = :id
                        """)
                .param("since", Timestamp.from(Instant.now().minus(DOCUMENT_TTL)))
                .param("id", clientId)
                .query(Boolean.class).optional().orElse(false);
        if (fresh) {
            return existing;
        }
        try {
            return Optional.of(fetchDocument(clientId));
        } catch (RuntimeException | IOException e) {
            return existing; // keep serving the cached copy when the host is down
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return existing;
        }
    }

    private Optional<Client> load(String clientId) {
        return jdbc.sql("select * from oauth_clients where client_id = :id")
                .param("id", clientId)
                .query((rs, n) -> {
                    List<String> redirects = Arrays.asList(rs.getString("redirect_uris").split("\n"));
                    return new Client(
                            rs.getObject("id", UUID.class), rs.getString("client_id"), rs.getString("secret_hash"),
                            rs.getString("auth_method"), rs.getString("name"), rs.getString("logo_uri"),
                            rs.getString("client_uri"), redirects, isVerified(redirects));
                })
                .optional();
    }

    public boolean isVerified(List<String> redirectUris) {
        var trusted = properties.trustedHostSet();
        return !redirectUris.isEmpty()
                && redirectUris.stream().allMatch(u -> trusted.contains(host(u).toLowerCase()));
    }

    public static String host(String uri) {
        try {
            String h = URI.create(uri).getHost();
            return h == null ? "" : h;
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    // ------------------------------------------------------------------ metadata documents

    static boolean isMetadataUrl(String clientId) {
        try {
            URI uri = URI.create(clientId);
            return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null
                    && uri.getRawFragment() == null && uri.getPath() != null && uri.getPath().length() > 1;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private Client fetchDocument(String url) throws IOException, InterruptedException {
        URI uri = URI.create(url);
        // Never let a client id make the server call its own network. (A DNS answer can still change
        // between this check and the request; the response is only parsed, never followed or echoed.)
        for (InetAddress address : InetAddress.getAllByName(uri.getHost())) {
            if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                    || address.isSiteLocalAddress() || address.isMulticastAddress()
                    || (address.getAddress().length == 16 && (address.getAddress()[0] & 0xfe) == 0xfc)) {
                throw new InvalidMetadata("invalid_client_metadata", "Client metadata host is not public.");
            }
        }
        HttpResponse<java.io.InputStream> response = http.send(
                HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5)).header("Accept", "application/json").GET().build(),
                HttpResponse.BodyHandlers.ofInputStream());
        byte[] bytes;
        try (var in = response.body()) {
            bytes = in.readNBytes(MAX_DOCUMENT_BYTES + 1);
        }
        if (response.statusCode() != 200 || bytes.length > MAX_DOCUMENT_BYTES) {
            throw new InvalidMetadata("invalid_client_metadata", "Could not read the client metadata document.");
        }
        JsonNode doc = mapper.readTree(bytes);
        if (!url.equals(doc.path("client_id").asString())) {
            throw new InvalidMetadata("invalid_client_metadata", "client_id in the document must equal its URL.");
        }
        String method = doc.path("token_endpoint_auth_method").isString()
                ? doc.path("token_endpoint_auth_method").asString() : "none";
        if (!"none".equals(method)) {
            throw new InvalidMetadata("invalid_client_metadata", "Metadata-document clients must be public.");
        }
        List<String> redirects = redirectUris(doc.path("redirect_uris"));
        String name = doc.path("client_name").isString() ? name(doc.path("client_name")) : host(url);
        jdbc.sql("""
                        insert into oauth_clients(id, client_id, auth_method, name, logo_uri, client_uri, redirect_uris, metadata_fetched_at)
                        values (:id, :clientId, 'none', :name, :logo, :site, :redirects, now())
                        on conflict (client_id) do update set name = excluded.name, logo_uri = excluded.logo_uri,
                            client_uri = excluded.client_uri, redirect_uris = excluded.redirect_uris,
                            metadata_fetched_at = now()
                        """)
                .param("id", UUID.randomUUID())
                .param("clientId", url)
                .param("name", name)
                .param("logo", httpsOrNull(doc.path("logo_uri")), java.sql.Types.VARCHAR)
                .param("site", httpsOrNull(doc.path("client_uri")), java.sql.Types.VARCHAR)
                .param("redirects", String.join("\n", redirects))
                .update();
        return load(url).orElseThrow();
    }

    // ------------------------------------------------------------------ validation

    private static List<String> redirectUris(JsonNode node) {
        if (!node.isArray() || node.isEmpty() || node.size() > MAX_REDIRECTS) {
            throw new InvalidMetadata("invalid_redirect_uri", "redirect_uris must list 1 to " + MAX_REDIRECTS + " addresses.");
        }
        List<String> out = new ArrayList<>();
        for (JsonNode n : node) {
            String value = n.isString() ? n.asString() : "";
            if (!validRedirect(value)) {
                throw new InvalidMetadata("invalid_redirect_uri",
                        "Redirect addresses must be https (or http://localhost for desktop apps) with no fragment.");
            }
            if (!out.contains(value)) {
                out.add(value);
            }
        }
        return out;
    }

    static boolean validRedirect(String value) {
        if (value.isEmpty() || value.length() > 500 || value.chars().anyMatch(c -> c <= ' ')) {
            return false;
        }
        try {
            URI uri = URI.create(value);
            if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null) {
                return false;
            }
            String host = uri.getHost().toLowerCase();
            return "https".equals(uri.getScheme())
                    || ("http".equals(uri.getScheme()) && List.of("localhost", "127.0.0.1", "[::1]").contains(host));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String name(JsonNode node) {
        String name = node.isString() ? node.asString().strip() : "";
        if (name.isEmpty()) {
            name = "Unnamed app";
        }
        return name.length() > 60 ? name.substring(0, 60) : name;
    }

    private static String httpsOrNull(JsonNode node) {
        if (!node.isString()) {
            return null;
        }
        String value = node.asString();
        return value.startsWith("https://") && value.length() <= 500 && value.chars().noneMatch(c -> c <= ' ')
                ? value : null;
    }
}
