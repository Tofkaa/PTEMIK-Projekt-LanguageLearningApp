package com.languageapp.backend.entity;

import com.languageapp.backend.dto.response.LessonSubmitResponse;
import com.languageapp.backend.validation.WordMatching;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.Map;

/**
 * Server-owned allocation: profile changes cannot change an already started lesson.
 */
@Entity
@Table(name = "lesson_attempts")
@Getter
@Setter
@NoArgsConstructor
public class LessonAttempt {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID attemptId;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(nullable = false)
    private User user;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(nullable = false)
    private Lesson lesson;
    // Legacy rows remain false; every new ORM allocation/result enters the guarded protocol.
    @Column(name = "challenge_guarded", nullable = false, columnDefinition = "boolean default false")
    @com.fasterxml.jackson.annotation.JsonIgnore
    private boolean challengeGuarded = true;
    private UUID challengeId;
    @Column(nullable = false)
    private String difficulty;
    private boolean manualPractice;
    private Instant startedAt;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false)
    private List<UUID> exerciseIds;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false)
    private List<AllocatedExercise> exerciseSnapshot;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private LessonSubmitResponse submissionResult;

    public record AllocatedExercise(UUID exerciseId, String type, String difficulty,
                                    Map<String, Object> content, Map<String, Object> correctAnswer, String audioUrl,
                                    String imageUrl, WordMatching.Progress matchingProgress) {
        public AllocatedExercise withMatchingProgress(WordMatching.Progress progress) {
            return new AllocatedExercise(exerciseId, type, difficulty, content, correctAnswer, audioUrl, imageUrl,
                    progress);
        }

        public static AllocatedExercise capture(Exercise exercise) {
            return new AllocatedExercise(exercise.getExerciseId(), exercise.getType(), exercise.getDifficulty(),
                    exercise.getContent(), exercise.getCorrectAnswer(), exercise.getAudioUrl(), exercise.getImageUrl(),
                    null);
        }

        public static AllocatedExercise capture(Exercise exercise, String courseLanguage) {
            if (!WordMatching.TYPE.equals(exercise.getType())) return capture(exercise);
            var matching = WordMatching.create(WordMatching.authored(exercise.getCorrectAnswer().get("pairs")),
                    courseLanguage);
            var content = new java.util.LinkedHashMap<>(exercise.getContent());
            content.put("matching", matching.board());
            return new AllocatedExercise(exercise.getExerciseId(), exercise.getType(), exercise.getDifficulty(),
                    content, Map.of("key", matching.key()), exercise.getAudioUrl(), exercise.getImageUrl(), null);
        }

        public Exercise asExercise() {
            Exercise exercise = new Exercise();
            exercise.setExerciseId(exerciseId);
            exercise.setType(type);
            exercise.setDifficulty(difficulty);
            exercise.setAudioUrl(audioUrl);
            exercise.setImageUrl(imageUrl);
            exercise.setContent(content);
            exercise.setCorrectAnswer(correctAnswer);
            return exercise;
        }
    }
}
