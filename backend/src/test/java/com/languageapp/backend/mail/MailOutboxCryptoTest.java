package com.languageapp.backend.mail;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class MailOutboxCryptoTest {
    static final String KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    static final String NEXT = Base64.getEncoder()
            .encodeToString("fedcba9876543210fedcba9876543210".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    final UUID id = UUID.randomUUID(), owner = UUID.randomUUID();
    final Instant expires = Instant.parse("2026-10-30T12:00:00.123Z");
    final MailPayload payload = new MailPayload("private@example.test", "Private subject", "<p>PRIVATE_CODE_VALUE</p>",
            "PRIVATE_TOKEN_VALUE");

    @Test
    void encryptsSecretsAndUsesADifferentNonceForEveryIntent() {
        var crypto = new MailOutboxCrypto(KEY, "");
        var a = crypto.seal(id, owner, MailKind.VERIFICATION, expires, payload);
        var b = crypto.seal(id, owner, MailKind.VERIFICATION, expires, payload);
        assertFalse(Arrays.equals(a.bytes(), b.bytes()));
        assertFalse(new String(a.bytes(), java.nio.charset.StandardCharsets.ISO_8859_1).contains("PRIVATE"));
        assertEquals(payload, crypto.open(a.keyId(), id, owner, MailKind.VERIFICATION, expires, a.bytes()));
        assertFalse(payload.toString().contains("PRIVATE"));
    }

    @Test
    void authenticatesIntentOwnerPurposeAndExpiryAndRejectsTampering() {
        var crypto = new MailOutboxCrypto(KEY, "");
        var sealed = crypto.seal(id, owner, MailKind.VERIFICATION, expires, payload);
        assertThrows(MailOutboxCrypto.InvalidPayload.class,
                () -> crypto.open(sealed.keyId(), UUID.randomUUID(), owner, MailKind.VERIFICATION, expires,
                        sealed.bytes()));
        assertThrows(MailOutboxCrypto.InvalidPayload.class,
                () -> crypto.open(sealed.keyId(), id, UUID.randomUUID(), MailKind.VERIFICATION, expires,
                        sealed.bytes()));
        assertThrows(MailOutboxCrypto.InvalidPayload.class,
                () -> crypto.open(sealed.keyId(), id, owner, MailKind.PASSWORD_RESET, expires, sealed.bytes()));
        assertThrows(MailOutboxCrypto.InvalidPayload.class,
                () -> crypto.open(sealed.keyId(), id, owner, MailKind.VERIFICATION, expires.plusMillis(1),
                        sealed.bytes()));
        byte[] changed = sealed.bytes().clone();
        changed[changed.length - 1] ^= 1;
        var failure = assertThrows(MailOutboxCrypto.InvalidPayload.class,
                () -> crypto.open(sealed.keyId(), id, owner, MailKind.VERIFICATION, expires, changed));
        assertFalse(failure.getMessage().contains("PRIVATE"));
    }

    @Test
    void supportsPlannedRotationWithoutReusingTheJwtKey() {
        var old = new MailOutboxCrypto(KEY, "");
        var sealed = old.seal(id, owner, MailKind.VERIFICATION, expires, payload);
        var rotated = new MailOutboxCrypto(NEXT, KEY);
        assertEquals(payload, rotated.open(sealed.keyId(), id, owner, MailKind.VERIFICATION, expires, sealed.bytes()));
        assertNotEquals(sealed.keyId(), rotated.activeKeyId());
        assertThrows(MailOutboxCrypto.KeyUnavailable.class,
                () -> new MailOutboxCrypto(NEXT, "").open(sealed.keyId(), id, owner, MailKind.VERIFICATION, expires,
                        sealed.bytes()));
    }

    @Test
    void hidesLowEntropyCodesBehindAKeyedIntentTagAndScopesDeduplication() {
        var crypto = new MailOutboxCrypto(KEY, "");
        String a = crypto.intent(crypto.activeKeyId(), owner, MailKind.EMAIL_CHANGE_OTP, "same-intent",
                "private@example.test");
        assertEquals(a, crypto.intent(crypto.activeKeyId(), owner, MailKind.EMAIL_CHANGE_OTP, "same-intent",
                "private@example.test"));
        assertTrue(a.matches("[a-f0-9]{64}"));
        assertNotEquals(a,
                crypto.intent(crypto.activeKeyId(), UUID.randomUUID(), MailKind.EMAIL_CHANGE_OTP, "same-intent",
                        "private@example.test"));
        assertNotEquals(a, crypto.intent(crypto.activeKeyId(), owner, MailKind.EMAIL_CHANGE_OTP, "replacement",
                "private@example.test"));
    }

    @Test
    void rejectsBadKeyConfigurationAndOversizedEnvelopeWithoutLeakingInputs() {
        for (String key : List.of("", "PRIVATE_BAD_SECRET", Base64.getEncoder().encodeToString(new byte[16]))) {
            var failure = assertThrows(IllegalStateException.class, () -> new MailOutboxCrypto(key, ""));
            assertFalse(failure.getMessage().contains("PRIVATE_BAD_SECRET"));
        }
        assertThrows(IllegalArgumentException.class,
                () -> new MailPayload("x@example.test", "x", "x".repeat(32769), "secret"));
    }
}
