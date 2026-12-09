package com.realtime_monitoring_dashboard.backend.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

public final class AgentApiKey {

    static final int MIN_KEY_BYTES = 32;

    private final byte[] expectedKey;

    public AgentApiKey(String agentApiKey) {
        if (agentApiKey == null || agentApiKey.isBlank()) {
            throw new IllegalStateException("AGENT_API_KEY must be set");
        }

        byte[] keyBytes = agentApiKey.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < MIN_KEY_BYTES) {
            throw new IllegalStateException("AGENT_API_KEY must be at least " + MIN_KEY_BYTES + " bytes long");
        }

        this.expectedKey = keyBytes;
    }

    public boolean matches(String provided) {
        return provided != null && MessageDigest.isEqual(provided.getBytes(StandardCharsets.UTF_8), expectedKey);
    }
}
