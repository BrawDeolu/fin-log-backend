package com.finlog.mcp;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

/** Connect requests, connections and the codes and tokens that belong to them. */
@Service
@RequiredArgsConstructor
public class ConnectionService {

    public static final List<String> SCOPES = List.of("read", "log", "coach");

    static final Duration REQUEST_TTL = Duration.ofMinutes(10);
    static final Duration CODE_TTL = Duration.ofSeconds(60);
    static final Duration ACCESS_TTL = Duration.ofHours(1);
    static final Duration REFRESH_TTL = Duration.ofDays(60);

    private static final String EXPIRED =
            "This request has expired. Go back to the app you came from and try connecting again.";

    public record ConnectRequestView(UUID id, ClientView client, List<String> scopes, String redirectHost,
            Instant expiresAt) {
    }

    public record ClientView(String name, String website, String logoUrl, boolean verified) {
    }

    public record ConnectionView(UUID id, String kind, String name, List<String> scopes, Instant connectedAt,
            Instant lastUsedAt, String detail) {
    }

    public record TokenPair(String accessToken, String refreshToken, List<String> scopes) {
    }

    /** Who an access token speaks for. */
    public record Assistant(UUID connectionId, UUID userId, List<String> scopes, String clientName) {
    }

    private final JdbcClient jdbc;
    private final McpCrypto crypto;
    private final OAuthClients clients;

    // ------------------------------------------------------------------ connect requests

    public UUID createRequest(OAuthClients.Client client, String redirectUri, String state, String codeChallenge,
            List<String> scopes, String resource) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into connect_requests(id, client_pk, redirect_uri, state, code_challenge, scopes, resource, expires_at)
                        values (:id, :client, :redirect, :state, :challenge, :scopes, :resource, :expires)
                        """)
                .param("id", id)
                .param("client", client.id())
                .param("redirect", redirectUri)
                .param("state", state, java.sql.Types.VARCHAR)
                .param("challenge", codeChallenge)
                .param("scopes", String.join(" ", scopes))
                .param("resource", resource, java.sql.Types.VARCHAR)
                .param("expires", Timestamp.from(Instant.now().plus(REQUEST_TTL)))
                .update();
        return id;
    }

    private record Row(UUID id, UUID clientPk, String redirectUri, String state, String challenge,
            List<String> scopes, Instant expiresAt, String clientName, String clientUri, String logoUri,
            List<String> clientRedirects) {
    }

    private Optional<Row> loadRequest(UUID id, UUID userId, boolean lock) {
        return jdbc.sql("""
                        select r.*, c.name, c.client_uri, c.logo_uri, c.redirect_uris
                        from connect_requests r join oauth_clients c on c.id = r.client_pk
                        where r.id = :id and r.user_id = :user and r.answered_at is null and r.expires_at > now()
                        """ + (lock ? " for update of r" : ""))
                .param("id", id)
                .param("user", userId)
                .query((rs, n) -> new Row(
                        rs.getObject("id", UUID.class), rs.getObject("client_pk", UUID.class),
                        rs.getString("redirect_uri"), rs.getString("state"), rs.getString("code_challenge"),
                        Arrays.asList(rs.getString("scopes").split(" ")),
                        rs.getTimestamp("expires_at").toInstant(), rs.getString("name"),
                        rs.getString("client_uri"), rs.getString("logo_uri"),
                        Arrays.asList(rs.getString("redirect_uris").split("\n"))))
                .optional();
    }

    /** The first signed-in person to open a request owns it; anyone else gets 404. */
    @Transactional
    public ConnectRequestView view(UUID userId, UUID requestId) {
        jdbc.sql("update connect_requests set user_id = :user where id = :id and user_id is null"
                        + " and answered_at is null and expires_at > now()")
                .param("user", userId)
                .param("id", requestId)
                .update();
        Row row = loadRequest(requestId, userId, false)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, EXPIRED));
        return new ConnectRequestView(
                row.id(),
                new ClientView(row.clientName(), row.clientUri(), row.logoUri(), clients.isVerified(row.clientRedirects())),
                row.scopes(),
                OAuthClients.host(row.redirectUri()),
                row.expiresAt());
    }

    /** Allow or cancel. Returns where to send the browser. */
    @Transactional
    public String answer(UUID userId, UUID requestId, boolean approve, List<String> chosen) {
        Row row = loadRequest(requestId, userId, true)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, EXPIRED));

        if (!approve) {
            markAnswered(requestId);
            return redirect(row.redirectUri(), null, "access_denied", row.state());
        }

        List<String> scopes = chosen == null ? List.of() : chosen.stream().distinct().toList();
        if (scopes.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose at least one thing the assistant may do.");
        }
        if (!row.scopes().containsAll(scopes)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That assistant didn't ask for one of those permissions.");
        }
        List<String> ordered = SCOPES.stream().filter(scopes::contains).toList();
        markAnswered(requestId);

        // One connection per person per app: connecting again replaces the old one.
        jdbc.sql("update connections set revoked_at = now() where user_id = :user and client_pk = :client and revoked_at is null")
                .param("user", userId).param("client", row.clientPk()).update();
        UUID connectionId = UUID.randomUUID();
        jdbc.sql("insert into connections(id, user_id, client_pk, scopes) values (:id, :user, :client, :scopes)")
                .param("id", connectionId).param("user", userId).param("client", row.clientPk())
                .param("scopes", String.join(" ", ordered)).update();

        String code = McpCrypto.random("flc_");
        jdbc.sql("""
                        insert into oauth_codes(code_hash, connection_id, redirect_uri, code_challenge, expires_at)
                        values (:hash, :connection, :redirect, :challenge, :expires)
                        """)
                .param("hash", crypto.hash(code))
                .param("connection", connectionId)
                .param("redirect", row.redirectUri())
                .param("challenge", row.challenge())
                .param("expires", Timestamp.from(Instant.now().plus(CODE_TTL)))
                .update();

        recordEvent("assistant_connected", row.clientName());
        return redirect(row.redirectUri(), code, null, row.state());
    }

    private void markAnswered(UUID requestId) {
        jdbc.sql("update connect_requests set answered_at = now() where id = :id").param("id", requestId).update();
    }

    static String redirect(String redirectUri, String code, String error, String state) {
        UriComponentsBuilder b = UriComponentsBuilder.fromUriString(redirectUri);
        if (code != null) {
            b.queryParam("code", code);
        }
        if (error != null) {
            b.queryParam("error", error);
        }
        if (state != null && !state.isEmpty()) {
            b.queryParam("state", state);
        }
        return b.build().encode().toUriString();
    }

    // ------------------------------------------------------------------ connections (the app)

    public List<ConnectionView> list(UUID userId) {
        return jdbc.sql("""
                        select c.id, c.scopes, c.created_at, c.last_used_at, cl.name, cl.client_uri
                        from connections c join oauth_clients cl on cl.id = c.client_pk
                        where c.user_id = :user and c.revoked_at is null
                        order by c.created_at desc
                        """)
                .param("user", userId)
                .query((rs, n) -> new ConnectionView(
                        rs.getObject("id", UUID.class), "assistant", rs.getString("name"),
                        Arrays.asList(rs.getString("scopes").split(" ")),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("last_used_at") == null ? null : rs.getTimestamp("last_used_at").toInstant(),
                        rs.getString("client_uri")))
                .list();
    }

    @Transactional
    public void delete(UUID userId, UUID connectionId) {
        String name = jdbc.sql("""
                        select cl.name from connections c join oauth_clients cl on cl.id = c.client_pk
                        where c.id = :id and c.user_id = :user and c.revoked_at is null
                        """)
                .param("id", connectionId).param("user", userId)
                .query(String.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "That connection is already gone."));
        revoke(connectionId);
        recordEvent("assistant_disconnected", name);
    }

    // ------------------------------------------------------------------ revoking

    /** Ends a connection: its tokens and codes stop working at once. */
    @Transactional
    public void revoke(UUID connectionId) {
        jdbc.sql("update connections set revoked_at = now() where id = :id and revoked_at is null")
                .param("id", connectionId).update();
        jdbc.sql("delete from oauth_tokens where connection_id = :id").param("id", connectionId).update();
        jdbc.sql("delete from oauth_codes where connection_id = :id").param("id", connectionId).update();
    }

    /** Password change, sign out everywhere, and so on. */
    @Transactional
    public void revokeAllForUser(UUID userId) {
        List<UUID> ids = jdbc.sql("select id from connections where user_id = :user and revoked_at is null")
                .param("user", userId).query(UUID.class).list();
        ids.forEach(this::revoke);
    }

    // ------------------------------------------------------------------ tokens

    @Transactional
    public TokenPair issueTokens(UUID connectionId) {
        List<String> scopes = Arrays.asList(jdbc.sql("select scopes from connections where id = :id")
                .param("id", connectionId).query(String.class).single().split(" "));
        // Expired rows go; used refresh tokens stay until they expire so reuse is still noticed.
        jdbc.sql("delete from oauth_tokens where connection_id = :id and expires_at < now()")
                .param("id", connectionId).update();
        String access = McpCrypto.random("fla_");
        String refresh = McpCrypto.random("flr_");
        insertToken(connectionId, access, "access", ACCESS_TTL);
        insertToken(connectionId, refresh, "refresh", REFRESH_TTL);
        return new TokenPair(access, refresh, scopes);
    }

    private void insertToken(UUID connectionId, String token, String kind, Duration ttl) {
        jdbc.sql("""
                        insert into oauth_tokens(id, connection_id, token_hash, kind, expires_at)
                        values (:id, :connection, :hash, :kind, :expires)
                        """)
                .param("id", UUID.randomUUID())
                .param("connection", connectionId)
                .param("hash", crypto.hash(token))
                .param("kind", kind)
                .param("expires", Timestamp.from(Instant.now().plus(ttl)))
                .update();
    }

    /** The assistant behind an access token, or empty when it is unknown, expired or revoked. */
    public Optional<Assistant> authenticate(String accessToken) {
        return jdbc.sql("""
                        select c.id, c.user_id, c.scopes, cl.name
                        from oauth_tokens t
                        join connections c on c.id = t.connection_id
                        join oauth_clients cl on cl.id = c.client_pk
                        where t.token_hash = :hash and t.kind = 'access' and t.expires_at > now()
                          and c.revoked_at is null
                        """)
                .param("hash", crypto.hash(accessToken))
                .query((rs, n) -> new Assistant(
                        rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                        Arrays.asList(rs.getString("scopes").split(" ")), rs.getString("name")))
                .optional();
    }

    public void touch(UUID connectionId) {
        jdbc.sql("update connections set last_used_at = now() where id = :id").param("id", connectionId).update();
    }

    // ------------------------------------------------------------------ token endpoint helpers

    public record CodeGrant(UUID connectionId, UUID clientPk, String redirectUri, String challenge) {
    }

    /** Looks a code up and burns it. A code seen twice ends the connection (it was probably stolen). */
    @Transactional
    public Optional<CodeGrant> consumeCode(String code) {
        var row = jdbc.sql("""
                        select o.connection_id, o.redirect_uri, o.code_challenge, o.expires_at, o.used_at,
                               c.client_pk, c.revoked_at
                        from oauth_codes o join connections c on c.id = o.connection_id
                        where o.code_hash = :hash for update of o
                        """)
                .param("hash", crypto.hash(code))
                .query((rs, n) -> new Object[] {
                    rs.getObject("connection_id", UUID.class), rs.getString("redirect_uri"),
                    rs.getString("code_challenge"), rs.getTimestamp("expires_at").toInstant(),
                    rs.getTimestamp("used_at"), rs.getObject("client_pk", UUID.class), rs.getTimestamp("revoked_at")})
                .optional();
        if (row.isEmpty()) {
            return Optional.empty();
        }
        Object[] r = row.get();
        UUID connectionId = (UUID) r[0];
        if (r[4] != null) {
            revoke(connectionId);
            return Optional.empty();
        }
        if (r[6] != null || ((Instant) r[3]).isBefore(Instant.now())) {
            return Optional.empty();
        }
        jdbc.sql("update oauth_codes set used_at = now() where code_hash = :hash")
                .param("hash", crypto.hash(code)).update();
        return Optional.of(new CodeGrant(connectionId, (UUID) r[5], (String) r[1], (String) r[2]));
    }

    public record RefreshGrant(UUID connectionId, UUID clientPk) {
    }

    /** Looks a refresh token up and spends it. An old one used again ends the whole connection. */
    @Transactional
    public Optional<RefreshGrant> consumeRefresh(String refreshToken) {
        var row = jdbc.sql("""
                        select t.connection_id, t.expires_at, t.used_at, c.client_pk, c.revoked_at
                        from oauth_tokens t join connections c on c.id = t.connection_id
                        where t.token_hash = :hash and t.kind = 'refresh' for update of t
                        """)
                .param("hash", crypto.hash(refreshToken))
                .query((rs, n) -> new Object[] {
                    rs.getObject("connection_id", UUID.class), rs.getTimestamp("expires_at").toInstant(),
                    rs.getTimestamp("used_at"), rs.getObject("client_pk", UUID.class), rs.getTimestamp("revoked_at")})
                .optional();
        if (row.isEmpty()) {
            return Optional.empty();
        }
        Object[] r = row.get();
        UUID connectionId = (UUID) r[0];
        if (r[2] != null) {
            revoke(connectionId);
            return Optional.empty();
        }
        if (r[4] != null || ((Instant) r[1]).isBefore(Instant.now())) {
            return Optional.empty();
        }
        jdbc.sql("update oauth_tokens set used_at = now() where token_hash = :hash")
                .param("hash", crypto.hash(refreshToken)).update();
        return Optional.of(new RefreshGrant(connectionId, (UUID) r[3]));
    }

    /** RFC 7009: a refresh token ends the connection, an access token just stops working. */
    @Transactional
    public void revokeToken(String token) {
        jdbc.sql("select connection_id, kind from oauth_tokens where token_hash = :hash")
                .param("hash", crypto.hash(token))
                .query((rs, n) -> new Object[] {rs.getObject("connection_id", UUID.class), rs.getString("kind")})
                .optional()
                .ifPresent(r -> {
                    if ("refresh".equals(r[1])) {
                        revoke((UUID) r[0]);
                    } else {
                        jdbc.sql("delete from oauth_tokens where token_hash = :hash")
                                .param("hash", crypto.hash(token)).update();
                    }
                });
    }

    public boolean connectionBelongsToClient(UUID connectionId, UUID clientPk) {
        return jdbc.sql("select count(*) from connections where id = :id and client_pk = :client")
                .param("id", connectionId).param("client", clientPk).query(Long.class).single() > 0;
    }

    // ------------------------------------------------------------------ events

    /** Usage event for the admin funnel: the app's name, never a token. The client name rides in {@code path}. */
    private void recordEvent(String name, String clientName) {
        jdbc.sql("""
                        insert into events(id, visitor_id, source, type, name, path, at)
                        values (:id, 'server', 'app', 'click', :name, :path, now())
                        """)
                .param("id", UUID.randomUUID())
                .param("name", name)
                .param("path", ("/connect/" + clientName).substring(0, Math.min(200, 9 + clientName.length())))
                .update();
    }

    /** Housekeeping for rows nobody can use any more. */
    @org.springframework.scheduling.annotation.Scheduled(cron = "0 30 3 * * *")
    public int deleteExpiredRequests() {
        return jdbc.sql("delete from connect_requests where expires_at < now() - interval '1 day'").update();
    }
}
