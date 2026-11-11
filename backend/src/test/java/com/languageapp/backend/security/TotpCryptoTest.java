package com.languageapp.backend.security;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TotpCryptoTest {
    @Test void matchesSixDigitTruncationOfRfc6238Sha1Vectors() {
        byte[] seed = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
        assertEquals("287082", TotpCrypto.code(seed, 59L / 30));
        assertEquals("081804", TotpCrypto.code(seed, 1_111_111_109L / 30));
        assertEquals("050471", TotpCrypto.code(seed, 1_111_111_111L / 30));
        assertEquals("353130", TotpCrypto.code(seed, 20_000_000_000L / 30));
        assertEquals("MZXW6YTBOI", TotpCrypto.base32("foobar".getBytes(StandardCharsets.US_ASCII)));
    }

    @Test void ciphertextIsRandomizedAndBoundToTheOwner() {
        var crypto = new TotpCrypto(Base64.getEncoder().encodeToString(new byte[32]));
        var owner = UUID.randomUUID();
        byte[] secret = crypto.randomBytes(20);
        byte[] sealed = crypto.seal(owner, secret);
        assertArrayEquals(secret, crypto.open(owner, sealed));
        assertFalse(java.util.Arrays.equals(sealed, crypto.seal(owner, secret)));
        assertThrows(IllegalStateException.class, () -> crypto.open(UUID.randomUUID(), sealed));
    }
}
