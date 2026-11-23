package com.languageapp.backend.validation;

import com.languageapp.backend.dto.request.CourseSettingsRequest;
import com.languageapp.backend.exception.BadRequestException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CourseSettingsRulesTest {
    CourseSettingsRequest request(String language, String source, String probe, String flag) {
        return new CourseSettingsRequest(0, " Olasz alapok ", language, "Olasz", flag, true, source, probe);
    }

    @Test
    void canonicalizesLanguageAndDefaultsProviderLanguageWithoutACourseWhitelist() {
        var result = CourseSettingsRules.validated(request("it-it", null, "mela", null));
        assertEquals("it-IT", result.languageCode());
        assertEquals("it", result.dictionaryLanguageCode());
        assertEquals("Olasz alapok", result.title());
    }

    @Test
    void rejectsNativeUndefinedAndExplicitlyUnsupportedScripts() {
        for (String code : new String[]{"hu", "und", "ar-Arab", "x-private", "not_a_tag"})
            assertThrows(BadRequestException.class,
                    () -> CourseSettingsRules.validated(request(code, null, null, null)));
    }

    @Test
    void rejectsAProviderConfiguredForAnotherLanguage() {
        assertThrows(BadRequestException.class, () -> CourseSettingsRules.validated(request("it", "en", "mela", null)));
    }

    @Test
    void rejectsNonLatinOrNonWordProbes() {
        for (String word : new String[]{"яблоко", "123", "!!!"})
            assertThrows(BadRequestException.class,
                    () -> CourseSettingsRules.validated(request("it", null, word, null)));
    }

    @Test
    void rejectsUnsafeImageLocationsAndAcceptsLocalOrHttpsImages() {
        for (String flag : new String[]{"//other.invalid/a", "http://other.invalid/a", "https://name:secret@other" +
                ".invalid/a", "/\\other.invalid/a"})
            assertThrows(BadRequestException.class,
                    () -> CourseSettingsRules.validated(request("it", null, null, flag)));
        assertEquals("/flag.svg", CourseSettingsRules.validated(request("it", null, null, "/flag.svg")).flagUrl());
        assertEquals("https://res.cloudinary.com/demo/image.png",
                CourseSettingsRules.validated(request("it", null, null, "https://res.cloudinary.com/demo/image.png"))
                        .flagUrl());
    }
}
