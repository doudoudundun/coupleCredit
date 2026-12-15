package com.example.couplecredit.featurehub;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Objects;

public final class LayoutIdentity {
    private static final String STORAGE_NAMESPACE = "v1";

    private final String serverDigest;
    private final String userKey;

    private LayoutIdentity(String serverDigest, String userKey) {
        this.serverDigest = serverDigest;
        this.userKey = userKey;
    }

    public static LayoutIdentity forAccount(String serverIdentity, int userId) {
        if (userId <= 0) throw new IllegalArgumentException("userId must be positive");
        return new LayoutIdentity(digestServer(serverIdentity), "user-" + userId);
    }

    public static LayoutIdentity guest(String serverIdentity) {
        return new LayoutIdentity(digestServer(serverIdentity), "guest");
    }

    public String getStorageKey() {
        return STORAGE_NAMESPACE + "." + serverDigest + "." + userKey;
    }

    public String getServerDigest() {
        return serverDigest;
    }

    public boolean isGuest() {
        return "guest".equals(userKey);
    }

    private static String digestServer(String serverIdentity) {
        String normalized = serverIdentity == null ? "" : serverIdentity.trim().toLowerCase(Locale.ROOT);
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(normalized.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(16);
            for (int i = 0; i < 8; i++) result.append(String.format(Locale.ROOT, "%02x", bytes[i]));
            return result.toString();
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof LayoutIdentity)) return false;
        LayoutIdentity that = (LayoutIdentity) other;
        return serverDigest.equals(that.serverDigest) && userKey.equals(that.userKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(serverDigest, userKey);
    }
}
