package com.languageapp.backend.dto.response;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.languageapp.backend.validation.WordMatching;

public record LessonStartResponse(UUID attemptId, String difficulty, boolean manualPractice,
                                  List<ExerciseResponse> exercises, UUID courseId, String courseCode,
                                  java.time.Instant startedAt, java.time.Instant serverNow,
                                  boolean dictionaryEnabled,
                                  @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                                  Map<UUID, WordMatching.Status> matching) {
    public LessonStartResponse(UUID id, String difficulty, boolean manual, List<ExerciseResponse> exercises,
            UUID course, String code, java.time.Instant started, java.time.Instant now, boolean dictionaryEnabled) {
        this(id, difficulty, manual, exercises, course, code, started, now, dictionaryEnabled, Map.of());
    }

    public LessonStartResponse(UUID id, String difficulty, boolean manual, List<ExerciseResponse> exercises,
            UUID course, String code, java.time.Instant started, java.time.Instant now) {
        this(id, difficulty, manual, exercises, course, code, started, now, true);
    }
}
