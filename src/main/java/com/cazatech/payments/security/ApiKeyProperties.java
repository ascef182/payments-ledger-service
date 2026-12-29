package com.cazatech.payments.security;

import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * API keys, configured as {@code name|scope1,scope2|sha256hex;name2|...}.
 *
 * <p>Only the SHA-256 hash of each key is configured, never the key itself, so a leaked
 * config file or environment dump does not leak a working key. Generate one with
 * {@code scripts/new-api-key.sh}.
 */
@ConfigurationProperties("app.security")
public record ApiKeyProperties(String apiKeys) {

    public List<ApiKey> parsed() {
        List<ApiKey> keys = new ArrayList<>();
        if (apiKeys == null || apiKeys.isBlank()) {
            return keys;
        }
        for (String entry : apiKeys.split(";")) {
            if (entry.isBlank()) {
                continue;
            }
            String[] parts = entry.trim().split("\\|");
            if (parts.length != 3) {
                throw new IllegalStateException("API key entry must be name|scopes|sha256, got entry starting with '" + entry.trim().split("\\|")[0] + "'");
            }
            Set<String> scopes = Set.of(parts[1].split(",")).stream()
                    .map(s -> s.trim().toLowerCase(Locale.ROOT))
                    .filter(s -> !s.isEmpty())
                    .collect(Collectors.toUnmodifiableSet());
            byte[] hash = HexFormat.of().parseHex(parts[2].trim().toLowerCase(Locale.ROOT));
            if (hash.length != 32) {
                throw new IllegalStateException("API key '" + parts[0] + "' hash must be 64 hex characters (SHA-256)");
            }
            keys.add(new ApiKey(parts[0].trim(), scopes, hash));
        }
        return keys;
    }

    public record ApiKey(String name, Set<String> scopes, byte[] sha256) {
    }
}
