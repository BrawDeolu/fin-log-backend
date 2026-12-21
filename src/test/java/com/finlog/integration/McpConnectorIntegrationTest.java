package com.finlog.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.finlog.ai.ExtractedTransaction;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;

/** The whole connector: register, authorize, consent, token, tools, refresh rotation, disconnect. */
class McpConnectorIntegrationTest extends IntegrationTestBase {

    private static final String REDIRECT = "https://claude.ai/api/mcp/auth_callback";
    private static final String VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";

    private record Tokens(String access, String refresh, UUID connectionId) {
    }

    private String challenge() throws Exception {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(VERIFIER.getBytes(StandardCharsets.US_ASCII)));
    }

    private String registerClient() throws Exception {
        ResultActions r = mvc.perform(post("/oauth/register").contentType(MediaType.APPLICATION_JSON).content(
                "{\"client_name\":\"Claude\",\"redirect_uris\":[\"" + REDIRECT + "\"],\"token_endpoint_auth_method\":\"none\"}"));
        assertThat(statusOf(r)).isEqualTo(201);
        return body(r).get("client_id").asString();
    }

    private String startRequest(String clientId, String scope) throws Exception {
        var res = mvc.perform(get("/oauth/authorize")
                        .param("response_type", "code").param("client_id", clientId).param("redirect_uri", REDIRECT)
                        .param("code_challenge", challenge()).param("code_challenge_method", "S256")
                        .param("state", "xyz").param("scope", scope))
                .andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(302);
        return UriComponentsBuilder.fromUriString(res.getHeader("Location")).build().getQueryParams().getFirst("request");
    }

    private Tokens connect(Session user, String scope, List<String> allow) throws Exception {
        String clientId = registerClient();
        String requestId = startRequest(clientId, scope);
        assertThat(statusOf(call(HttpMethod.GET, "/connect/requests/" + requestId, user))).isEqualTo(200);
        JsonNode answer = body(call(HttpMethod.POST, "/connect/requests/" + requestId, user,
                Map.of("approve", true, "scopes", allow)));
        var q = UriComponentsBuilder.fromUri(URI.create(answer.get("redirectUrl").asString())).build().getQueryParams();
        assertThat(q.getFirst("state")).isEqualTo("xyz");
        JsonNode token = body(mvc.perform(post("/oauth/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("grant_type", "authorization_code").param("code", q.getFirst("code"))
                .param("redirect_uri", REDIRECT).param("code_verifier", VERIFIER).param("client_id", clientId)));
        UUID connection = UUID.fromString(body(call(HttpMethod.GET, "/connections", user)).get(0).get("id").asString());
        return new Tokens(token.get("access_token").asString(), token.get("refresh_token").asString(), connection);
    }

    private ResultActions rpc(String token, String json) throws Exception {
        return mvc.perform(post("/mcp").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private static String callTool(String name, String args) {
        return "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"" + name
                + "\",\"arguments\":" + args + "}}";
    }

    @Test
    void discoveryDocumentsAreServed() throws Exception {
        JsonNode meta = body(mvc.perform(get("/.well-known/oauth-authorization-server")));
        assertThat(meta.get("code_challenge_methods_supported").get(0).asString()).isEqualTo("S256");
        assertThat(body(mvc.perform(get("/.well-known/oauth-protected-resource"))).get("scopes_supported")).hasSize(3);
    }

    @Test
    void anUnknownRedirectGetsAnErrorPageNotARedirect() throws Exception {
        String clientId = registerClient();
        var res = mvc.perform(get("/oauth/authorize")
                        .param("response_type", "code").param("client_id", clientId)
                        .param("redirect_uri", REDIRECT + "/evil").param("code_challenge", challenge())
                        .param("code_challenge_method", "S256"))
                .andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(400);
        assertThat(res.getHeader("Location")).isNull();
    }

    @Test
    void plainPkceIsRefused() throws Exception {
        String clientId = registerClient();
        var res = mvc.perform(get("/oauth/authorize")
                        .param("response_type", "code").param("client_id", clientId).param("redirect_uri", REDIRECT)
                        .param("code_challenge", "abc").param("code_challenge_method", "plain").param("state", "s"))
                .andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(302);
        assertThat(res.getHeader("Location")).startsWith(REDIRECT).contains("error=invalid_request").contains("state=s");
    }

    @Test
    void mcpNeedsAnAssistantTokenAndAppTokensDoNotWork() throws Exception {
        Session user = register();
        var none = mvc.perform(post("/mcp").contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse();
        assertThat(none.getStatus()).isEqualTo(401);
        assertThat(none.getHeader("WWW-Authenticate")).contains("resource_metadata=");
        assertThat(statusOf(rpc(user.token(), "{}"))).isEqualTo(401);
    }

    @Test
    void fullFlowLogsAndReadsMoney() throws Exception {
        Session user = register();
        Tokens t = connect(user, "read log coach", List.of("read", "log"));
        Mockito.when(ai.extractTransactions(Mockito.any(), Mockito.any(), Mockito.any()))
                .thenReturn(List.of(new ExtractedTransaction("expense", new BigDecimal("2500"), "Food & Groceries", null, "lunch", "NGN")));

        JsonNode init = body(rpc(t.access(), "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}"));
        assertThat(init.at("/result/serverInfo/title").asString()).isEqualTo("FinLog by Tazrio");
        JsonNode list = body(rpc(t.access(), "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}"));
        assertThat(list.at("/result/tools")).hasSize(6); // ask_coach needs the coach scope, which was switched off

        JsonNode logged = body(rpc(t.access(), callTool("log_money", "{\"text\":\"2,500 for lunch\"}")));
        assertThat(logged.at("/result/isError").asBoolean()).isFalse();
        assertThat(logged.at("/result/structuredContent/message").asString()).contains("2,500");
        assertThat(jdbc.queryForObject("select via from transactions where user_id = ?", String.class, user.userId()))
                .isEqualTo("assistant");

        JsonNode entries = body(rpc(t.access(), callTool("list_entries", "{\"limit\":5}")));
        assertThat(entries.at("/result/structuredContent/entries")).hasSize(1);
        JsonNode summary = body(rpc(t.access(), callTool("get_summary", "{}")));
        assertThat(summary.at("/result/structuredContent/entryCount").asInt()).isEqualTo(1);

        assertThat(statusOf(rpc(t.access(), callTool("ask_coach", "{\"question\":\"how am I doing?\"}")))).isEqualTo(403);
    }

    @Test
    void refreshTokensRotateAndReuseEndsTheConnection() throws Exception {
        Session user = register();
        Tokens t = connect(user, "read", List.of("read"));
        String clientId = jdbc.queryForObject("select client_id from oauth_clients c join connections n on n.client_pk = c.id where n.id = ?",
                String.class, t.connectionId());
        ResultActions first = mvc.perform(post("/oauth/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("grant_type", "refresh_token").param("refresh_token", t.refresh()).param("client_id", clientId));
        assertThat(statusOf(first)).isEqualTo(200);
        String newAccess = body(first).get("access_token").asString();
        assertThat(statusOf(rpc(newAccess, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"))).isEqualTo(200);

        ResultActions reuse = mvc.perform(post("/oauth/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("grant_type", "refresh_token").param("refresh_token", t.refresh()).param("client_id", clientId));
        assertThat(statusOf(reuse)).isEqualTo(400);
        assertThat(statusOf(rpc(newAccess, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"))).isEqualTo(401);
    }

    @Test
    void disconnectingAndPasswordChangeStopTheAssistant() throws Exception {
        Session user = register();
        Tokens t = connect(user, "read", List.of("read"));
        assertThat(statusOf(call(HttpMethod.DELETE, "/connections/" + t.connectionId(), user))).isEqualTo(204);
        assertThat(statusOf(rpc(t.access(), "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"))).isEqualTo(401);
        assertThat(body(call(HttpMethod.GET, "/connections", user))).isEmpty();

        Tokens again = connect(user, "read", List.of("read"));
        assertThat(statusOf(call(HttpMethod.POST, "/auth/password", user,
                Map.of("currentPassword", "password123", "newPassword", "another-pass-456")))).isLessThan(300);
        assertThat(statusOf(rpc(again.access(), "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"))).isEqualTo(401);
    }

    @Test
    void aConnectRequestBelongsToTheFirstPersonWhoOpensIt() throws Exception {
        Session owner = register();
        Session other = register();
        String requestId = startRequest(registerClient(), "read log coach");
        assertThat(statusOf(call(HttpMethod.GET, "/connect/requests/" + requestId, owner))).isEqualTo(200);
        assertThat(statusOf(call(HttpMethod.GET, "/connect/requests/" + requestId, other))).isEqualTo(404);
        assertThat(statusOf(call(HttpMethod.POST, "/connect/requests/" + requestId, owner,
                Map.of("approve", true, "scopes", List.of())))).isEqualTo(400);
        JsonNode denied = body(call(HttpMethod.POST, "/connect/requests/" + requestId, owner, Map.of("approve", false)));
        assertThat(denied.get("redirectUrl").asString()).contains("error=access_denied").contains("state=xyz");
        assertThat(statusOf(call(HttpMethod.GET, "/connect/requests/" + requestId, owner))).isEqualTo(404);
    }
}
