package com.languageapp.backend.service;

import com.languageapp.backend.dto.response.ExerciseSnapshot;
import com.languageapp.backend.entity.Exercise;

import java.util.*;

/**
 * Detached prompt-only transport copies; never remove fields from managed curriculum entities.
 */
public final class StudentExerciseView {
    private StudentExerciseView() {
    }

    private static final Set<String> SOLUTION_KEYS = Set.of("answer", "correctanswer", "servercorrectanswer",
            "answerhash", "correct", "iscorrect", "solution", "solutions", "solutionhash", "explanation",
            "audiotranscript");
    private static final Set<String> HINT_KEYS = Set.of("hint", "hintparts", "hintdirection");

    public static List<Exercise> exercises(List<Exercise> exercises, boolean strict) {
        return exercises.stream().map(source -> {
            Exercise view = new Exercise();
            view.setExerciseId(source.getExerciseId());
            view.setType(source.getType());
            view.setDifficulty(source.getDifficulty());
            view.setAudioUrl(source.getAudioUrl());
            view.setImageUrl(source.getImageUrl());
            view.setActive(source.isActive());
            view.setContent(clean(source.getContent(), strict));
            return view;
        }).toList();
    }

    public static List<ExerciseSnapshot> responses(List<Exercise> exercises, boolean strict,
            boolean allowAudioAlternative) {
        return exercises(exercises, strict).stream().map(view -> {
            var content = view.getContent();
            if (content != null) {
                content.remove("audioAlternativeInAssignments");
                if (!allowAudioAlternative) {
                    content.remove("audioAlternative");
                    content.remove("audioAlternativeLang");
                }
            }
            return ExerciseSnapshot.from(view);
        }).toList();
    }

    private static Map<String, Object> clean(Map<String, Object> source, boolean strict) {
        if (source == null) return null;
        Map<String, Object> view = new LinkedHashMap<>();
        source.forEach((key, value) -> {
            String normalized = key.replace("_", "").toLowerCase(Locale.ROOT);
            if (!SOLUTION_KEYS.contains(normalized) && !(strict && HINT_KEYS.contains(normalized)))
                view.put(key, cleanValue(value, strict));
        });
        return view;
    }

    private static Object cleanValue(Object value, boolean strict) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> typed = new LinkedHashMap<>();
            map.forEach((key, nested) -> {
                if (key instanceof String text) typed.put(text, nested);
            });
            return clean(typed, strict);
        }
        if (value instanceof List<?> list) return list.stream().map(item -> cleanValue(item, strict)).toList();
        return value;
    }
}
