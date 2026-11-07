package com.languageapp.backend.dto.request;

public record CourseSettingsRequest(
        long version,
        String title,
        String languageCode,
        String languageName,

        String flagUrl,
        boolean dictionaryEnabled,
        String dictionaryLanguageCode,

        String dictionaryProbeWord) {

}
