package com.example.couplecredit.utils;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * 基于 Android Keystore (AES-256-GCM) 的本地凭证加密工具。
 * 密文统一带 {@link #PREFIX} 前缀，读取旧版明文存储时自动向后兼容并按需迁移。
 */
public final class TokenCrypto {
    private static final String TAG = "TokenCrypto";
    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "couplecredit_auth_token_key_v1";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_LENGTH_BITS = 128;
    private static final int GCM_IV_LENGTH_BYTES = 12;
    static final String PREFIX = "enc:v1:";

    private static volatile boolean keystoreUnavailableLogged = false;

    private TokenCrypto() {
    }

    public static boolean isEncrypted(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    public static String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) {
            return plaintext;
        }
        SecretKey key = getOrCreateKey();
        if (key == null) {
            return plaintext;
        }
        try {
            return encryptWithKey(key, plaintext);
        } catch (Exception e) {
            Log.w(TAG, "Token 加密失败，保留回退存储: " + e.getClass().getSimpleName());
            return plaintext;
        }
    }

    public static String decrypt(String stored) {
        if (stored == null || stored.isEmpty()) {
            return stored;
        }
        if (!isEncrypted(stored)) {
            return stored;
        }
        SecretKey key = getOrCreateKey();
        if (key == null) {
            return null;
        }
        try {
            return decryptWithKey(key, stored);
        } catch (Exception e) {
            Log.w(TAG, "Token 解密失败，需要重新登录: " + e.getClass().getSimpleName());
            return null;
        }
    }

    static String encryptWithKey(SecretKey key, String plaintext) throws Exception {
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, key);
        byte[] iv = cipher.getIV();
        byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        ByteBuffer buffer = ByteBuffer.allocate(1 + iv.length + ciphertext.length);
        buffer.put((byte) iv.length);
        buffer.put(iv);
        buffer.put(ciphertext);
        return PREFIX + Base64.getEncoder().encodeToString(buffer.array());
    }

    static String decryptWithKey(SecretKey key, String stored) throws Exception {
        if (!isEncrypted(stored)) {
            return stored;
        }
        byte[] payload = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
        if (payload.length < 1 + GCM_IV_LENGTH_BYTES + (GCM_TAG_LENGTH_BITS / 8)) {
            throw new IllegalArgumentException("Malformed ciphertext");
        }
        int ivLen = payload[0] & 0xFF;
        if (ivLen < GCM_IV_LENGTH_BYTES || 1 + ivLen >= payload.length) {
            throw new IllegalArgumentException("Invalid IV length");
        }
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, payload, 1, ivLen));
        byte[] plainBytes = cipher.doFinal(payload, 1 + ivLen, payload.length - 1 - ivLen);
        return new String(plainBytes, StandardCharsets.UTF_8);
    }

    private static synchronized SecretKey getOrCreateKey() {
        try {
            KeyStore keyStore = KeyStore.getInstance(ANDROID_KEYSTORE);
            keyStore.load(null);
            if (keyStore.containsAlias(KEY_ALIAS)) {
                KeyStore.Entry entry = keyStore.getEntry(KEY_ALIAS, null);
                if (entry instanceof KeyStore.SecretKeyEntry) {
                    return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
                }
            }
            KeyGenerator keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
            KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build();
            keyGenerator.init(spec);
            return keyGenerator.generateKey();
        } catch (Exception e) {
            if (!keystoreUnavailableLogged) {
                keystoreUnavailableLogged = true;
                try {
                    Log.w(TAG, "AndroidKeyStore 不可用: " + e.getClass().getSimpleName());
                } catch (Throwable ignored) {
                    // 纯 JVM 单元测试环境中 android.util.Log 可能未 mock
                }
            }
            return null;
        }
    }
}
