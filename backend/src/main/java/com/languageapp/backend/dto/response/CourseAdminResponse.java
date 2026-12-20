package com.languageapp.backend.dto.response;

import com.languageapp.backend.enums.CourseStatus;
import java.util.UUID;

public record CourseAdminResponse(UUID courseId, long version, String title, String languageCode, String languageName,
        String flagUrl, CourseStatus status, boolean defaultCourse, boolean dictionaryEnabled,
        String dictionaryLanguageCode, String dictionaryProbeWord, boolean languageLocked, String description) { }
