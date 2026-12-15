package com.example.couplecredit.diary;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Stable local draft scope; neither account alone nor server alone is sufficient. */
public final class DiaryDraftIdentity {
    private DiaryDraftIdentity() { }

    public static String ownerKey(int userId, String baseUrl) {
        if (userId <= 0 || baseUrl == null || baseUrl.trim().isEmpty()) return null;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest((userId + "\n" + baseUrl.trim()).getBytes(StandardCharsets.UTF_8));
            char[] alphabet = "0123456789abcdef".toCharArray();
            char[] hex = new char[bytes.length * 2];
            for (int i = 0; i < bytes.length; i++) {
                hex[i * 2] = alphabet[(bytes[i] >>> 4) & 15];
                hex[i * 2 + 1] = alphabet[bytes[i] & 15];
            }
            return new String(hex);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    /** Unknown or changed identity must not resolve an existing owner's draft. */
    public static String draftKey(String originalOwner, String currentOwner, String draftId) {
        if (originalOwner == null || !originalOwner.equals(currentOwner) || draftId == null) return null;
        return "v2_" + originalOwner + "_" + draftId;
    }
}
