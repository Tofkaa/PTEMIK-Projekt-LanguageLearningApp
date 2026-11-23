package com.languageapp.backend.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;
import java.util.List;

/**
 * Entity representing a vocabulary word saved by a student.
 * Tracks the Spaced Repetition System (SRS) level and scheduling metrics.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "student_vocabulary", uniqueConstraints = @UniqueConstraint(name = "uk_vocab_user_course_word",
        columnNames = {"user_id", "course_id", "word"}), indexes = {
        @Index(name = "idx_vocab_user_course_due", columnList = "user_id, course_id, next_practice_at")
})
public class StudentVocabulary {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "vocabulary_id", updatable = false, nullable = false)
    private UUID vocabularyId;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "course_id", nullable = false)
    private Course course;

    /**
     * The target language word or phrase.
     */
    @Column(nullable = false, length = 100)
    private String word;

    /**
     * The native language translation.
     */
    @Column(nullable = false, length = 200)
    private String translation;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "personal_accepted_meanings", columnDefinition = "jsonb", nullable = false)
    private List<String> personalAcceptedMeanings = List.of();

    @Column(name = "shared_translation_id")
    private UUID sharedTranslationId;

    @Column(name = "shared_translation_version")
    private Long sharedTranslationVersion;

    /**
     * The origin of the saved word (e.g., "DICTIONARY_LOOKUP", "FAILED_TEST").
     */
    @Column(length = 50)
    private String source;

    @Column(name = "manually_added", nullable = false)
    private boolean manuallyAdded;
    @Column(name = "personal_meaning", nullable = false)
    private boolean personalMeaning;
    @Version
    @Column(name = "content_version", nullable = false)
    private long contentVersion;

    @org.hibernate.annotations.Formula("(not personal_meaning and exists(select 1 from dictionary_translations d " +
            "where d.translation_id=shared_translation_id and d.invalidated))")
    private boolean suspended;

    /**
     * Current SRS mastery level (e.g., 0 = New/Failed, 5 = Mastered).
     */
    @Column(name = "srs_level", nullable = false)
    private int srsLevel = 0;

    @Column(name = "first_seen_at", nullable = false, updatable = false)
    private Instant firstSeenAt;

    @Column(name = "last_practiced_at")
    private Instant lastPracticedAt;

    /**
     * The scheduled date and time for the next review session.
     */
    @Column(name = "next_practice_at", nullable = false)
    private Instant nextPracticeAt;

    /**
     * Initializes default timestamps before persisting a new entity.
     */
    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        this.firstSeenAt = now;
        if (this.nextPracticeAt == null) {
            this.nextPracticeAt = now;
        }
    }
}
