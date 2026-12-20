package com.languageapp.backend.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "courses")
public class Course {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "course_id", updatable = false, nullable = false)
    private UUID courseId;

    @Column(name = "language_code", nullable = false, length = 64)
    private String languageCode; // eg.: "en", "es", "de"

    @Column(name = "language_name", nullable = false, length = 50)
    private String languageName; // eg.: "English", "Spanish", "German"

    @Column(name = "title", nullable = false, length = 150)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "is_default", nullable = false)
    private boolean defaultCourse;

    @Version
    @Column(name = "row_version", nullable = false)
    private long version;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private com.languageapp.backend.enums.CourseStatus status = com.languageapp.backend.enums.CourseStatus.PUBLISHED;

    @Column(name = "dictionary_enabled", nullable = false)
    private boolean dictionaryEnabled = true;

    @Column(name = "dictionary_language_code", length = 64)
    private String dictionaryLanguageCode;

    @Column(name = "dictionary_probe_word", length = 100)
    private String dictionaryProbeWord;

    public String translationLanguage() {
        return dictionaryLanguageCode == null ? languageCode : dictionaryLanguageCode;
    }

    public void setStatus(com.languageapp.backend.enums.CourseStatus value) {
        status = java.util.Objects.requireNonNull(value);
        isActive = value == com.languageapp.backend.enums.CourseStatus.PUBLISHED ||
                value == com.languageapp.backend.enums.CourseStatus.ARCHIVED;
    }

    /**
     * Compatibility for existing code/fixtures; lifecycle transitions use setStatus.
     */
    public void setActive(boolean value) {
        setStatus(value ? com.languageapp.backend.enums.CourseStatus.PUBLISHED :
                com.languageapp.backend.enums.CourseStatus.DISABLED);
    }

    @PrePersist
    void initializeTitle() {
        if (title == null || title.isBlank()) title = languageName;
    }

    @Column(name = "flag_url", columnDefinition = "TEXT")
    private String flagUrl;

    @Column(name = "is_active", nullable = false)
    private boolean isActive = true;
}
