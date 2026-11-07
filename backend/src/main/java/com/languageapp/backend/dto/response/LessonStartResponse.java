package com.languageapp.backend.dto.response;

import java.util.List;
import java.util.UUID;

public record LessonStartResponse(UUID attemptId, String difficulty, boolean manualPractice,
                                  List<ExerciseResponse> exercises, UUID courseId, String courseCode, java.time.Instant startedAt, java.time.Instant serverNow,
                                  boolean dictionaryEnabled) {
    public LessonStartResponse(UUID id,String difficulty,boolean manual,List<ExerciseResponse> exercises,UUID course,String code,java.time.Instant started,java.time.Instant now) {
        this(id,difficulty,manual,exercises,course,code,started,now,true);
    }
}
