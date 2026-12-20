package com.languageapp.backend.dto.response;

import com.languageapp.backend.enums.ChallengeStatus;
import com.languageapp.backend.enums.Role;

import java.util.UUID;

import tools.jackson.databind.JsonNode;

/**
 * Explicit scalar list contracts. SQL timestamp strings retain their existing wire representation.
 * Exercise question parts intentionally follow the separately validated polymorphic content schema.
 */
public final class ListViews {
    private ListViews() {
    }

    public record UserRow(UUID userId, String name, String userTag, String email, String createdAt,
                          boolean active, Role role, boolean totpEnabled, boolean verified) {
    }

    public record Actor(String name, String email) {
    }

    public record LogRow(UUID logId, String actionType, String details, String loggedAt, Actor admin) {
    }

    public record ClassroomRow(UUID classroomId, String name, String description, String inviteCode,
                               String createdAt, boolean active, String teacherName, String teacherEmail,
                               UUID teacherId, String teacherPictureUrl, boolean teacherAvailable) {
    }

    public record TopicRow(UUID topicId, String topicName, UUID courseId, String courseName, String courseCode,
                           boolean active) {
    }

    public record LessonRow(UUID lessonId, String title, Integer orderIndex, boolean active) {
    }

    public record ExerciseRow(UUID exerciseId, String type, String difficulty, String question,
                              String questionLang, JsonNode questionParts, boolean active) {
    }

    public record VocabularyRow(UUID vocabularyId, String word, String translation,
                                java.util.List<String> acceptedMeanings, Integer srsLevel,
                                String nextPracticeAt, Boolean mastered, Boolean manuallyAdded, Boolean personalMeaning,
                                Long version, Boolean suspended, String provider) {
    }

    public record ChallengeRow(UUID challengeId, UUID lessonId, String challengerName, String opponentName,
                               String lessonTitle, String difficulty, ChallengeStatus status,
                               @com.fasterxml.jackson.annotation.JsonProperty("isMyTurn") boolean isMyTurn,
                               String expiresAt,
                               String startTime, String completedAt, String winnerName, String courseCode,
                               UUID courseId, String courseName,
                               UUID challengerId, UUID opponentId, UUID winnerId, String challengerPictureUrl,
                               String opponentPictureUrl,
                               Boolean challengerAvailable, Boolean opponentAvailable) {
    }
}
