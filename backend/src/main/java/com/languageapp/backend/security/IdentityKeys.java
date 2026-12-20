package com.languageapp.backend.security;

import com.languageapp.backend.repository.UserRepository;
import com.languageapp.backend.exception.BadRequestException;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.random.RandomGenerator;

/**
 * One spelling policy for new identities. Historical stored emails remain valid token subjects.
 */
public final class IdentityKeys {
    private IdentityKeys() {
    }

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    public static String email(String value) {
        return value == null ? null : value.trim().toLowerCase(Locale.ROOT);
    }

    public static String friendCode(UserRepository users) {
        return friendCode(users, RANDOM);
    }

    static String friendCode(UserRepository users, RandomGenerator random) {
        for (int attempt = 0; attempt < 100; attempt++) {
            StringBuilder code = new StringBuilder(7);
            for (int i = 0; i < 6; i++) {
                if (i == 3) code.append('-');
                code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
            }
            if (!users.existsByFriendCode(code.toString())) return code.toString();
        }
        throw new BadRequestException("A barátkód kiosztása átmenetileg nem sikerült. Kérlek, próbáld újra!");
    }

    public static String tag(UserRepository users, String name) {
        return tag(users, name, RANDOM);
    }

    static String tag(UserRepository users, String name, RandomGenerator random) {
        for (int attempt = 0; attempt < 100; attempt++) {
            String tag = Integer.toString(1000 + random.nextInt(9000));
            if (!users.existsByNameAndUserTag(name, tag)) return tag;
        }
        throw new BadRequestException("Túl sok felhasználó van ezzel a névvel. Kérlek, válassz egy egyedibb nevet!");
    }
}
