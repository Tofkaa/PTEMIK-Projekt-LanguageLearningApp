package com.languageapp.backend.mail;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.*;
import javax.crypto.spec.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Instant;
import java.util.*;

@Component
public class MailOutboxCrypto {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private record Keys(byte[] encryption, byte[] dedup) {
    }

    public record Sealed(String keyId, byte[] bytes) {
    }

    public static class KeyUnavailable extends RuntimeException {
        public KeyUnavailable() {
            super("Mail encryption key unavailable.");
        }
    }

    public static class InvalidPayload extends RuntimeException {
        public InvalidPayload() {
            super("Mail payload integrity check failed.");
        }
    }

    private final Map<String, Keys> keys = new HashMap<>();
    private final String active;

    public MailOutboxCrypto(@Value("${app.mail.outbox.key}") String current,
            @Value("${app.mail.outbox.previous-key:}") String previous) {
        active = add(current);
        if (previous != null && !previous.isBlank()) add(previous);
    }

    private String add(String encoded) {
        try {
            byte[] master = Base64.getDecoder().decode(encoded.strip());
            if (master.length != 32) throw new IllegalArgumentException();
            String id = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(master));
            keys.put(id, new Keys(derive(master, "mail-payload/aes-gcm/v1"), derive(master, "mail-intent/hmac/v1")));
            Arrays.fill(master, (byte) 0);
            return id;
        } catch (Exception invalid) {
            throw new IllegalStateException(
                    "MAIL_OUTBOX_KEY must be a Base64-encoded independent random key of exactly 32 bytes.");
        }
    }

    // RFC5869 extract plus one 32-byte expansion block; fixed non-secret salt and separate purpose labels.
    private static byte[] derive(byte[] master, String purpose) throws GeneralSecurityException {
        var extract = Mac.getInstance("HmacSHA256");
        extract.init(new SecretKeySpec("LanguageApp Mail Outbox v1".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        var expand = Mac.getInstance("HmacSHA256");
        expand.init(new SecretKeySpec(extract.doFinal(master), "HmacSHA256"));
        return expand.doFinal((purpose + "\u0001").getBytes(StandardCharsets.UTF_8));
    }

    public String activeKeyId() {
        return active;
    }

    public String intent(String keyId, UUID owner, MailKind kind, String reference, String recipient) {
        Keys material = keys.get(keyId);
        if (material == null) throw new KeyUnavailable();
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(material.dedup(), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(
                    (owner + "|" + kind.name() + "|" + reference + "|" + recipient).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("Mail intent key unavailable.");
        }
    }

    private byte[] aad(UUID id, UUID owner, MailKind kind, Instant expires) {
        return ("mail:v1|" + id + "|" + owner + "|" + kind.name() + "|" + expires.toEpochMilli()).getBytes(
                StandardCharsets.UTF_8);
    }

    public Sealed seal(UUID id, UUID owner, MailKind kind, Instant expires, MailPayload payload) {
        byte[] plaintext = null;
        try {
            plaintext = JSON.writeValueAsBytes(payload);
            if (plaintext.length > 131072) throw new InvalidPayload();
            byte[] nonce = new byte[12];
            RANDOM.nextBytes(nonce);
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keys.get(active).encryption(), "AES"),
                    new GCMParameterSpec(128, nonce));
            cipher.updateAAD(aad(id, owner, kind, expires));
            byte[] encrypted = cipher.doFinal(plaintext);
            return new Sealed(active,
                    ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array());
        } catch (InvalidPayload invalid) {
            throw invalid;
        } catch (Exception invalid) {
            throw new InvalidPayload();
        } finally {
            if (plaintext != null) Arrays.fill(plaintext, (byte) 0);
        }
    }

    public MailPayload open(String keyId, UUID id, UUID owner, MailKind kind, Instant expires, byte[] encrypted) {
        Keys material = keys.get(keyId);
        if (material == null) throw new KeyUnavailable();
        if (encrypted == null || encrypted.length < 28 || encrypted.length > 131100) throw new InvalidPayload();
        byte[] plaintext = null;
        try {
            byte[] nonce = Arrays.copyOfRange(encrypted, 0, 12);
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(material.encryption(), "AES"),
                    new GCMParameterSpec(128, nonce));
            cipher.updateAAD(aad(id, owner, kind, expires));
            plaintext = cipher.doFinal(encrypted, 12, encrypted.length - 12);
            return JSON.readValue(plaintext, MailPayload.class);
        } catch (Exception invalid) {
            throw new InvalidPayload();
        } finally {
            if (plaintext != null) Arrays.fill(plaintext, (byte) 0);
        }
    }
}
