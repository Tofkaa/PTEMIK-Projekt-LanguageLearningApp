package com.languageapp.backend.dto.response;

import java.util.Map;
import java.util.UUID;

/** Full model answer is available only through the admin-authorized preview endpoint. */
public record AdminExercisePreview(UUID exerciseId, String type, String difficulty, Map<String,Object> content,
        Map<String,Object> correctAnswer, String imageUrl, String audioUrl, boolean active) { }
