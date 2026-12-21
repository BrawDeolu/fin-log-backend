package com.finlog.mcp;

import com.finlog.user.User;
import com.finlog.user.UserRepository;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The MCP server: JSON-RPC 2.0 over Streamable HTTP, answering with plain JSON. Request bodies, tool
 * arguments and tool results hold people's money details, so nothing on this path is logged.
 */
@RestController
@RequiredArgsConstructor
public class McpController {

    private static final List<String> PROTOCOL_VERSIONS = List.of("2025-06-18", "2025-03-26", "2024-11-05");
    private static final int CALLS_PER_MINUTE = 60;

    private final ConnectionService connections;
    private final McpTools tools;
    private final McpProperties properties;
    private final McpRateLimiter limiter;
    private final UserRepository users;
    private final ObjectMapper mapper;

    /** Thrown inside a call when the token lacks the scope a tool needs: answered with HTTP 403. */
    private static final class ScopeException extends RuntimeException {
        final String scope;

        ScopeException(String scope) {
            super(null, null, false, false);
            this.scope = scope;
        }
    }

    /** The server never pushes messages, so there is no event stream to open. */
    @RequestMapping(value = "/mcp", method = {RequestMethod.GET, RequestMethod.DELETE})
    public ResponseEntity<Void> noStream() {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).header(HttpHeaders.ALLOW, "POST").build();
    }

    @PostMapping("/mcp")
    public ResponseEntity<String> mcp(
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody(required = false) String body) {
        Optional<ConnectionService.Assistant> assistant = authenticate(authorization);
        if (assistant.isEmpty()) {
            return unauthorized();
        }
        ConnectionService.Assistant who = assistant.get();
        User user = users.findById(who.userId()).orElse(null);
        if (user == null || user.isDisabled()) {
            return unauthorized(); // a disabled person's assistants stop at the next call
        }
        long wait = limiter.tryAcquire("mcp:" + who.connectionId(), CALLS_PER_MINUTE, Duration.ofMinutes(1));
        if (wait > 0) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, String.valueOf(wait))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"error\":\"Too many calls. Try again in " + wait + " seconds.\"}");
        }
        connections.touch(who.connectionId());

        JsonNode request;
        try {
            request = body == null || body.isBlank() ? null : mapper.readTree(body);
        } catch (JacksonException e) {
            request = null;
        }
        if (request == null) {
            return json(HttpStatus.BAD_REQUEST, rpcError(null, -32700, "Parse error"));
        }

        try {
            if (request.isArray()) {
                if (request.isEmpty()) {
                    return json(HttpStatus.BAD_REQUEST, rpcError(null, -32600, "Invalid Request"));
                }
                ArrayNode replies = mapper.createArrayNode();
                for (JsonNode item : request) {
                    JsonNode reply = handle(item, who, user);
                    if (reply != null) {
                        replies.add(reply);
                    }
                }
                return replies.isEmpty() ? accepted() : json(HttpStatus.OK, replies);
            }
            JsonNode reply = handle(request, who, user);
            return reply == null ? accepted() : json(HttpStatus.OK, reply);
        } catch (ScopeException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .header(HttpHeaders.WWW_AUTHENTICATE,
                            "Bearer error=\"insufficient_scope\", scope=\"" + e.scope + "\"")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"error\":\"This connection isn't allowed to do that. Reconnect FinLog and allow it.\"}");
        }
    }

    /** One JSON-RPC message. Returns null for notifications and responses (nothing to answer). */
    private JsonNode handle(JsonNode msg, ConnectionService.Assistant who, User user) {
        if (!msg.isObject() || !msg.path("method").isString()) {
            // A client's reply to us, or nonsense: replies need no answer.
            return msg.isObject() && (msg.has("result") || msg.has("error")) ? null : rpcError(null, -32600, "Invalid Request");
        }
        String method = msg.get("method").asString();
        JsonNode id = msg.get("id");
        if (id == null || id.isNull()) {
            return null; // notification, e.g. notifications/initialized
        }
        JsonNode params = msg.path("params");
        switch (method) {
            case "initialize": {
                String asked = params.path("protocolVersion").asString("");
                ObjectNode result = mapper.createObjectNode();
                result.put("protocolVersion", PROTOCOL_VERSIONS.contains(asked) ? asked : PROTOCOL_VERSIONS.get(0));
                result.putObject("capabilities").putObject("tools").put("listChanged", false);
                ObjectNode info = result.putObject("serverInfo");
                info.put("name", "finlog");
                info.put("title", "FinLog by Tazrio");
                info.put("version", "1.0.0");
                result.put("instructions", McpTools.INSTRUCTIONS);
                return rpcResult(id, result);
            }
            case "ping":
                return rpcResult(id, mapper.createObjectNode());
            case "tools/list": {
                ObjectNode result = mapper.createObjectNode();
                result.set("tools", tools.definitions(who.scopes()));
                return rpcResult(id, result);
            }
            case "tools/call": {
                String name = params.path("name").asString("");
                if (!tools.exists(name)) {
                    return rpcError(id, -32602, "Unknown tool: " + name);
                }
                String scope = tools.requiredScope(name);
                if (!who.scopes().contains(scope)) {
                    throw new ScopeException(scope);
                }
                McpTools.Outcome outcome;
                try {
                    outcome = tools.call(name, params.get("arguments"), user);
                } catch (RuntimeException e) {
                    // Deliberately no logging of the cause: it could quote the person's words.
                    outcome = McpTools.Outcome.fail("FinLog hit a problem. Try again in a moment.");
                }
                return rpcResult(id, toolResult(outcome));
            }
            default:
                return rpcError(id, -32601, "Method not found");
        }
    }

    private ObjectNode toolResult(McpTools.Outcome outcome) {
        ObjectNode result = mapper.createObjectNode();
        ObjectNode text = result.putArray("content").addObject();
        text.put("type", "text");
        if (outcome.error() != null) {
            text.put("text", outcome.error());
            result.put("isError", true);
            return result;
        }
        JsonNode data = mapper.valueToTree(outcome.data());
        text.put("text", data.toString());
        result.set("structuredContent", data);
        result.put("isError", false);
        return result;
    }

    // ------------------------------------------------------------------ plumbing

    private Optional<ConnectionService.Assistant> authenticate(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return Optional.empty();
        }
        String token = authorization.substring(7).trim();
        // App tokens are JWTs and never match an assistant token (different key, different table).
        return token.isEmpty() ? Optional.empty() : connections.authenticate(token);
    }

    private ResponseEntity<String> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .header(HttpHeaders.WWW_AUTHENTICATE,
                        "Bearer resource_metadata=\"" + properties.issuer() + "/.well-known/oauth-protected-resource\"")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"error\":\"Sign in to FinLog to use this connector.\"}");
    }

    private ResponseEntity<String> accepted() {
        return ResponseEntity.status(HttpStatus.ACCEPTED).build();
    }

    private ResponseEntity<String> json(HttpStatus status, JsonNode body) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body.toString());
    }

    private ObjectNode rpcResult(JsonNode id, JsonNode result) {
        ObjectNode n = mapper.createObjectNode();
        n.put("jsonrpc", "2.0");
        n.set("id", id);
        n.set("result", result);
        return n;
    }

    private ObjectNode rpcError(JsonNode id, int code, String message) {
        ObjectNode n = mapper.createObjectNode();
        n.put("jsonrpc", "2.0");
        n.set("id", id == null ? mapper.nullNode() : id);
        ObjectNode e = n.putObject("error");
        e.put("code", code);
        e.put("message", message);
        return n;
    }
}
