package com.languageapp.backend.service;

import com.languageapp.backend.exception.ConflictException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;

@Component
public class DictionaryPreviewTokens {
    private final String secret;
    private final Clock clock;
    private final ObjectMapper json;

    public DictionaryPreviewTokens(@Value("${jwt.secret}") String secret, Clock clock, ObjectMapper json) {
        this.secret = secret;
        this.clock = clock;
        this.json = json;
    }

    public record Proposal(UUID actor, UUID translationId, long version, String translation, Instant expiresAt,
                           String provider) {
    }

    public String issue(UUID actor, UUID id, long version, String translation) {
        String body = Base64.getUrlEncoder().withoutPadding().encodeToString(json.writeValueAsBytes(
                new Proposal(actor, id, version, translation, clock.instant().plusSeconds(900),
                        TranslationClient.PROVIDER)));
        return body + "." + sign(body);
    }

    public Proposal verify(String token, UUID actor, UUID id) {
        try {
            if (token == null || token.length() > 4096) throw new IllegalArgumentException();
            String[] parts = token.split("\\.", -1);
            if (parts.length != 2 || !MessageDigest.isEqual(sign(parts[0]).getBytes(StandardCharsets.US_ASCII),
                    parts[1].getBytes(StandardCharsets.US_ASCII))) throw new IllegalArgumentException();
            var value = json.readValue(Base64.getUrlDecoder().decode(parts[0]), Proposal.class);
            if (!actor.equals(value.actor()) || !id.equals(value.translationId()) ||
                    !clock.instant().isBefore(value.expiresAt())) throw new IllegalArgumentException();
            return value;
        } catch (RuntimeException invalid) {
            throw new ConflictException(
                    "Az előnézet lejárt vagy másik adminhoz/fordításhoz tartozik. Kérj új javaslatot.");
        }
    }

    private String sign(String body) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(("dictionary-preview:" + body).getBytes(StandardCharsets.US_ASCII)));
        } catch (java.security.GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
