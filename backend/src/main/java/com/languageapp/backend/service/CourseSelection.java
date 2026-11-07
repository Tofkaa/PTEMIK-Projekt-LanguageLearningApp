package com.languageapp.backend.service;

import com.languageapp.backend.entity.Course;
import com.languageapp.backend.repository.CourseRepository;
import com.languageapp.backend.exception.*;
import java.util.*;

/** Shared identity resolution for old clients and explicit UUID-based selections. */
public final class CourseSelection {
    private CourseSelection() { }
    public static Course resolve(CourseRepository courses, UUID id, String legacyLanguage) {
        if (legacyLanguage != null && legacyLanguage.length() > 64)
            throw new BadRequestException("A nyelvkód legfeljebb 64 karakter lehet.");
        if (id != null) {
            Course course = courses.findById(id).orElseThrow(() -> new ResourceNotFoundException("A kurzus nem található."));
            if (legacyLanguage != null && !legacyLanguage.isBlank()
                    && !course.getLanguageCode().equalsIgnoreCase(legacyLanguage.strip()))
                throw new BadRequestException("A kurzusazonosító és a nyelvkód nem egyezik.");
            return course;
        }
        if (legacyLanguage != null && !legacyLanguage.isBlank())
            return courses.findByLanguageCode(legacyLanguage.strip().toLowerCase(Locale.ROOT))
                    .orElseThrow(() -> new ResourceNotFoundException("A kurzus nem található."));
        return courses.findFirstByDefaultCourseTrueAndIsActiveTrue()
                .orElseThrow(() -> new BadRequestException("Jelenleg nincs választható alapértelmezett kurzus."));
    }
    public static Course selectable(CourseRepository courses, UUID id, String legacyLanguage) {
        Course course = resolve(courses, id, legacyLanguage);
        if (course.getStatus() != com.languageapp.backend.enums.CourseStatus.PUBLISHED)
            throw new BadRequestException("Új kurzusként csak publikált kurzus választható.");
        return course;
    }
}
