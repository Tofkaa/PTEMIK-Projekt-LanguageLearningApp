package com.languageapp.backend.security;

import com.languageapp.backend.exception.BadRequestException;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Optional;

/**
 * Creation policy only: never apply to authentication of an existing password.
 */
public final class PasswordPolicy {
    private PasswordPolicy() {
    }

    public static final String REQUIREMENTS = "Legalább 15 karakter, kisbetű, nagybetű, szám és speciális karakter " +
            "szükséges. A jelszó legfeljebb 72 UTF-8 bájt lehet; gyakori jelszó nem használható.";

    public static Optional<String> error(String value) {
        if (value == null || value.codePointCount(0, value.length()) < 15)
            return Optional.of("A jelszó legalább 15 karakter legyen.");
        boolean lower = false, upper = false, digit = false, special = false;
        for (int i = 0; i < value.length(); ) {
            int c = value.codePointAt(i);
            i += Character.charCount(c);
            int type = Character.getType(c);
            if (Character.isISOControl(c) || type == Character.FORMAT || type == Character.SURROGATE ||
                    type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR)
                return Optional.of("A jelszó nem tartalmazhat vezérlő vagy láthatatlan formázó karaktert.");
            lower |= type == Character.LOWERCASE_LETTER;
            upper |= type == Character.UPPERCASE_LETTER;
            digit |= c >= '0' && c <= '9';
            special |= type == Character.CONNECTOR_PUNCTUATION || type == Character.DASH_PUNCTUATION ||
                    type == Character.START_PUNCTUATION || type == Character.END_PUNCTUATION ||
                    type == Character.INITIAL_QUOTE_PUNCTUATION || type == Character.FINAL_QUOTE_PUNCTUATION ||
                    type == Character.OTHER_PUNCTUATION || type == Character.MATH_SYMBOL ||
                    type == Character.CURRENCY_SYMBOL || type == Character.MODIFIER_SYMBOL ||
                    type == Character.OTHER_SYMBOL;
        }
        if (value.getBytes(StandardCharsets.UTF_8).length > 72) return Optional.of(
                "A jelszó legfeljebb 72 UTF-8 bájt lehet; az ékezetes karakterek több bájtot foglalhatnak.");
        if (!lower || !upper || !digit || !special)
            return Optional.of("A jelszó tartalmazzon kisbetűt, nagybetűt, számot és speciális karaktert is.");
        String simple = Normalizer.normalize(value, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT)
                .replaceAll("\\p{M}", "").replaceAll("[^a-z0-9]", "");
        if (simple.matches("(?:password|passw0rd|jelszo|qwerty|asdfgh|letmein|welcome|admin|iloveyou|changeme)[0-9]*"))
            return Optional.of("Ez túl gyakori jelszó. Válassz hosszabb, egyedi jelszót vagy jelmondatot.");
        return Optional.empty();
    }

    public static void require(String value) {
        error(value).ifPresent(message -> {
            throw new BadRequestException(message);
        });
    }
}
