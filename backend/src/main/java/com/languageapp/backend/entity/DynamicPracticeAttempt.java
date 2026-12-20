package com.languageapp.backend.entity;

import com.languageapp.backend.dto.response.DynamicExerciseDTO;
import com.languageapp.backend.validation.WordMatching;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.*;

/**
 * Server-owned allocation and immutable first answers; no hard practice time limit.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "dynamic_practice_attempts", indexes = @Index(name = "idx_dynamic_attempt_owner_course", columnList =
        "user_id,course_id,completed_at"))
public class DynamicPracticeAttempt {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID attemptId;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "course_id", nullable = false)
    private Course course;
    @Column(nullable = false)
    private Instant startedAt;
    private Instant completedAt;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false)
    private List<Question> questions;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false)
    private Map<UUID, String> acceptedAnswers = new LinkedHashMap<>();
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> result;

    public record MatchingCard(String wordId, UUID vocabularyId, boolean personalMeaning, Long contentVersion) {
    }

    public record Question(UUID vocabularyId, DynamicExerciseDTO exercise, String expectedAnswer,
                           Boolean personalMeaning, Long contentVersion, List<MatchingCard> matchingCards,
                           WordMatching.Progress matchingProgress, List<String> acceptedAnswers) {
        public Question(UUID id, DynamicExerciseDTO exercise, String answer, Boolean personalMeaning,
                Long contentVersion) {
            this(id, exercise, answer, personalMeaning, contentVersion, null, null, null);
        }

        public Question(UUID id, DynamicExerciseDTO exercise, String answer, Boolean personalMeaning,
                Long contentVersion, List<String> alternatives) {
            this(id, exercise, answer, personalMeaning, contentVersion, null, null, alternatives);
        }

        public Question(UUID id, DynamicExerciseDTO exercise, String answer) {
            this(id, exercise, answer, null, null);
        }

        @com.fasterxml.jackson.annotation.JsonIgnore
        public boolean isMatching() {
            return matchingCards != null;
        }

        public List<MatchingCard> cards() {
            return isMatching() ? matchingCards :
                    List.of(new MatchingCard(null, vocabularyId, Boolean.TRUE.equals(personalMeaning), contentVersion));
        }

        public Question withMatchingProgress(WordMatching.Progress progress) {
            return new Question(vocabularyId, exercise, expectedAnswer, personalMeaning, contentVersion, matchingCards,
                    progress, acceptedAnswers);
        }
    }
}
