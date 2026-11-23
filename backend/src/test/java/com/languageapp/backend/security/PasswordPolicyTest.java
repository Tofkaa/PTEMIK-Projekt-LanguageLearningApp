package com.languageapp.backend.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;

import static org.junit.jupiter.api.Assertions.*;

class PasswordPolicyTest {
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "jelszo", "shortAa1!", "abcdefghijklmn1!", "ABCDEFGHIJKLMN1!", "Abcdefghijklmnop!",
            "Abcdefghijklmnop1", "Password123456789!", "Jelszó1234567890!", "Welcome123456789!", "Correct-new-2026!\n"
            , "Correct-new-2026!\u200B"})
    void rejectsWeakOrInvisiblePasswords(String value) {
        assertTrue(PasswordPolicy.error(value).isPresent());
        assertThrows(com.languageapp.backend.exception.BadRequestException.class, () -> PasswordPolicy.require(value));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Hegyek-Kozott-2026!", "Árvíztűrő-Jelmondat-7!", "A long unique phrase 27!", "Quiet" +
            "-forest-2026🌳"})
    void acceptsUniquePassphrasesWithoutRemovingSpacesOrAccents(String value) {
        assertTrue(PasswordPolicy.error(value).isEmpty());
    }

    @Test
    void bcryptLimitCountsUtf8BytesAndNeverTruncates() {
        assertTrue(PasswordPolicy.error("Aa1!" + "x".repeat(68)).isEmpty());
        assertTrue(PasswordPolicy.error("Aa1!" + "x".repeat(69)).isPresent());
        assertTrue(PasswordPolicy.error("Aa1!" + "é".repeat(34)).isEmpty());
        assertTrue(PasswordPolicy.error("Aa1!" + "é".repeat(35)).isPresent());
    }
}
