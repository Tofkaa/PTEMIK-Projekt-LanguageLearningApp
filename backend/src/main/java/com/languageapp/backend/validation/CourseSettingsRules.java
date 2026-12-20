package com.languageapp.backend.validation;

import com.languageapp.backend.dto.request.CourseSettingsRequest;
import com.languageapp.backend.exception.BadRequestException;

import java.net.URI;
import java.util.Locale;

public final class CourseSettingsRules {
    private CourseSettingsRules() {
    }

    public static CourseSettingsRequest validated(CourseSettingsRequest value) {
        if (value == null || value.version() < 0) fail("Érvényes kurzusadatok és verzió szükséges.");
        String title = text(value.title(), 150, "A kurzus címe"), name = text(value.languageName(), 50, "A nyelv neve");
        String tag = language(value.languageCode());
        if (Locale.forLanguageTag(tag).getLanguage().equals("hu"))
            fail("A kurzus célnyelve idegen nyelv legyen; a közvetítő nyelv magyar.");
        String flag = optional(value.flagUrl(), 4096);
        if (flag != null) {
            try {
                URI uri = URI.create(flag);
                if (flag.chars().anyMatch(c -> c <= 32 || c == 127 || c == '\\') || flag.startsWith("//")
                        || !(flag.startsWith("/") ||
                        "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null &&
                                uri.getPort() == -1))
                    fail("A zászlókép helyi útvonal vagy érvényes HTTPS-képcím legyen.");
            } catch (IllegalArgumentException invalid) {
                fail("Érvénytelen zászlóképcím.");
            }
        }
        String source = optional(value.dictionaryLanguageCode(), 64);
        if (source == null) source = Locale.forLanguageTag(tag).getLanguage();
        source = language(source);
        if (!Locale.forLanguageTag(source).getLanguage().equals(Locale.forLanguageTag(tag).getLanguage()))
            fail("A szótár forrásnyelve egyezzen a kurzus célnyelvével.");
        String probe = optional(value.dictionaryProbeWord(), 100);
        if (probe != null) {
            requireLatin(probe);
            if (probe.codePoints().noneMatch(Character::isLetter))
                fail("A próbaszó tartalmazzon betűt a kurzus nyelvén.");
        }
        return new CourseSettingsRequest(value.version(), title, tag, name, flag, value.dictionaryEnabled(), source,
                probe, description(value.description()));
    }

    private static String description(String value) {
        if (value == null) return null;
        String normalized = value.replace("\r\n", "\n").replace('\r', '\n');
        if (normalized.length() > 2000
                || normalized.chars().anyMatch(c -> c < 32 && c != '\n' && c != '\t' || c == 127)) {
            fail("A kurzusbemutató legfeljebb 2000 karakter lehet, és csak szöveget tartalmazhat.");
        }
        return normalized.strip();
    }

    public static String language(String value) {
        String tag = text(value, 64, "A nyelvkód");
        CurriculumRules.language(tag);
        Locale locale = Locale.forLanguageTag(tag);
        if (locale.getLanguage().isEmpty() || locale.getLanguage().equals("und") ||
                (!locale.getScript().isEmpty() && !locale.getScript().equals("Latn")))
            fail("Érvényes, latin írásrendszerhez használható nyelvkód szükséges.");
        return locale.toLanguageTag();
    }

    public static void requireLatin(String value) {
        if (value != null && value.codePoints().anyMatch(c -> Character.isLetter(c)
                && Character.UnicodeScript.of(c) != Character.UnicodeScript.LATIN
                && Character.UnicodeScript.of(c) != Character.UnicodeScript.COMMON))
            fail("Az első változat latin betűs tananyagokat támogat.");
    }

    private static String optional(String value, int max) {
        if (value == null || value.isBlank()) return null;
        return text(value, max, "A mező");
    }

    private static String text(String value, int max, String name) {
        if (value == null || value.isBlank() || value.length() > max ||
                value.chars().anyMatch(c -> c == 0 || c < 32 && c != '\t'))
            fail(name + " hiányzik, túl hosszú vagy érvénytelen.");
        return value.strip();
    }

    private static void fail(String message) {
        throw new BadRequestException(message);
    }
}
