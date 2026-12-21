package com.finlog.mcp;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param resource the connector address assistants are given, e.g. {@code https://fin-log-api.tazrio.com/mcp}
 * @param trustedHosts comma separated; clients whose redirect hosts are all listed show as verified
 * @param tokenKey secret used to hash codes and tokens; separate from the app's JWT secret
 */
@ConfigurationProperties(prefix = "finlog.mcp")
public record McpProperties(String resource, String trustedHosts, String tokenKey) {

    public static final String DEV_DEFAULT_KEY = "dev-only-mcp-token-key-change-me-please-32-bytes";

    /** The host root the OAuth endpoints live on: the resource without its trailing {@code /mcp}. */
    public String issuer() {
        String r = resource.endsWith("/") ? resource.substring(0, resource.length() - 1) : resource;
        return r.endsWith("/mcp") ? r.substring(0, r.length() - 4) : r;
    }

    public Set<String> trustedHostSet() {
        if (trustedHosts == null) {
            return Set.of();
        }
        return Arrays.stream(trustedHosts.split(","))
                .map(h -> h.trim().toLowerCase())
                .filter(h -> !h.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }
}
