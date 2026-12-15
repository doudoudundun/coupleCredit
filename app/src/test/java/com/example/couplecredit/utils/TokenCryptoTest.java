package com.example.couplecredit.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

public class TokenCryptoTest {

    private SecretKey generateTestAesKey() throws Exception {
        KeyGenerator keyGenerator = KeyGenerator.getInstance("AES");
        keyGenerator.init(256);
        return keyGenerator.generateKey();
    }

    @Test
    public void aesGcmRoundTripProducesRandomCiphertextPerCall() throws Exception {
        SecretKey key = generateTestAesKey();
        String token = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJ1c2VySWQiOjQyfQ.signature";

        String encrypted1 = TokenCrypto.encryptWithKey(key, token);
        String encrypted2 = TokenCrypto.encryptWithKey(key, token);

        assertTrue(TokenCrypto.isEncrypted(encrypted1));
        assertTrue(TokenCrypto.isEncrypted(encrypted2));
        assertNotEquals(token, encrypted1);
        assertNotEquals("Each encryption must use a fresh random IV", encrypted1, encrypted2);
        assertEquals(token, TokenCrypto.decryptWithKey(key, encrypted1));
        assertEquals(token, TokenCrypto.decryptWithKey(key, encrypted2));
    }

    @Test
    public void decryptWithKeyPassesThroughLegacyPlaintext() throws Exception {
        SecretKey key = generateTestAesKey();
        String legacyPlain = "legacy.jwt.token";
        assertFalse(TokenCrypto.isEncrypted(legacyPlain));
        assertEquals(legacyPlain, TokenCrypto.decryptWithKey(key, legacyPlain));
    }

    @Test
    public void tamperedCiphertextFailsAuthentication() throws Exception {
        SecretKey key = generateTestAesKey();
        String encrypted = TokenCrypto.encryptWithKey(key, "secret-refresh-token");
        char last = encrypted.charAt(encrypted.length() - 1);
        String tampered = encrypted.substring(0, encrypted.length() - 1) + (last == 'A' ? 'B' : 'A');
        try {
            TokenCrypto.decryptWithKey(key, tampered);
            fail("Expected AEAD tag verification to reject tampered ciphertext");
        } catch (Exception expected) {
            // Expected GCM auth failure
        }
    }
}
