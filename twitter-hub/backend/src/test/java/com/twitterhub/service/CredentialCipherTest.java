package com.twitterhub.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CredentialCipherTest {

    @Test
    void roundTripAndNoPlaintextLeak() {
        CredentialCipher c = new CredentialCipher("", "secret-a");
        String enc = c.encrypt("0123456789abcdef0123456789abcdef01234567");
        assertFalse(enc.contains("0123456789abcdef"));
        assertEquals("0123456789abcdef0123456789abcdef01234567", c.decrypt(enc));
        assertNotEquals(enc, c.encrypt("0123456789abcdef0123456789abcdef01234567")); // 隨機 IV
    }

    @Test
    void wrongKeyOrGarbageReturnsNull() {
        String enc = new CredentialCipher("", "secret-a").encrypt("token-token-token-token-1234");
        assertNull(new CredentialCipher("", "secret-b").decrypt(enc));
        assertNull(new CredentialCipher("", "secret-a").decrypt("!!!not-base64"));
    }
}
