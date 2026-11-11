package com.languageapp.backend.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

@Component
public class TotpCrypto {
    private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;

    public TotpCrypto(@Value("${app.totp.key:}") String configuredKey) {
        if (configuredKey.isBlank()) {
            key = null;
            return;
        }
        byte[] decoded = Base64.getDecoder().decode(configuredKey);
        if (decoded.length != 32) throw new IllegalStateException("TOTP encryption key must be 32 bytes.");
        key = new SecretKeySpec(decoded, "AES");
    }

    public boolean available() {
        return key != null;
    }

    byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        random.nextBytes(bytes);
        return bytes;
    }

    String randomToken() {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes(32));
    }

    byte[] seal(UUID owner, byte[] secret) {
        byte[] nonce = randomBytes(12);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, owner, nonce).doFinal(secret);
            return ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array();
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("TOTP secret could not be encrypted.", failure);
        }
    }

    byte[] open(UUID owner, byte[] sealed) {
        try {
            byte[] nonce = java.util.Arrays.copyOf(sealed, 12);
            return cipher(Cipher.DECRYPT_MODE, owner, nonce).doFinal(sealed, 12, sealed.length - 12);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("TOTP secret could not be decrypted.", failure);
        }
    }

    private Cipher cipher(int mode, UUID owner, byte[] nonce) throws GeneralSecurityException {
        if (key == null) throw new IllegalStateException("TOTP encryption key is unavailable.");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(owner.toString().getBytes(StandardCharsets.US_ASCII));
        return cipher;
    }

    static String base32(byte[] secret) {
        var encoded = new StringBuilder();
        int buffer = 0;
        int bits = 0;
        for (byte value : secret) {
            buffer = (buffer << 8) | (value & 0xff);
            bits += 8;
            while (bits >= 5) {
                bits -= 5;
                encoded.append(BASE32.charAt((buffer >>> bits) & 31));
            }
        }
        if (bits > 0) encoded.append(BASE32.charAt((buffer << (5 - bits)) & 31));
        return encoded.toString();
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Token digest unavailable.", failure);
        }
    }

    static String code(byte[] secret, long counter) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(counter).array());
            int offset = hash[hash.length - 1] & 15;
            int value = (ByteBuffer.wrap(hash, offset, Integer.BYTES).getInt() & Integer.MAX_VALUE) % 1_000_000;
            return String.format(java.util.Locale.ROOT, "%06d", value);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("TOTP code generation failed.", failure);
        }
    }
}
