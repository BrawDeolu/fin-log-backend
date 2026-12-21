package com.finlog.mcp;

import java.nio.charset.StandardCharsets;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Refuses to start staging/production with a missing, short or built-in MCP token key. */
@Component
@Profile({"prod", "staging"})
public class McpKeyGuard {

    public McpKeyGuard(McpProperties properties) {
        String key = properties.tokenKey();
        if (key == null || key.isBlank() || key.equals(McpProperties.DEV_DEFAULT_KEY)
                || key.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException(
                    "MCP_TOKEN_KEY must be a unique random value of at least 32 bytes "
                            + "(e.g. `openssl rand -base64 48`), separate from JWT_SECRET.");
        }
    }
}
