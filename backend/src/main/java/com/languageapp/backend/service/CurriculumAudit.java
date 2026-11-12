package com.languageapp.backend.service;

import com.languageapp.backend.entity.Exercise;
import com.languageapp.backend.entity.Lesson;
import com.languageapp.backend.entity.LessonTopic;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Only fields used by the learning UI belong in an imported content snapshot. */
final class CurriculumAudit {
    private static final List<String> TEXT_FIELDS = List.of(
            "question", "questionLang", "answerLang", "hint", "hintDirection", "imageAlt",
            "imageAltLang", "imagePurpose", "audioLang", "audioTranscript",
            "audioAlternative", "audioAlternativeLang");

    private CurriculumAudit() {}

    static Map<String, ?> topic(LessonTopic topic) {
        var state = new LinkedHashMap<String, Object>();
        state.put("courseId", topic.getCourse().getCourseId());
        state.put("name", topic.getName());
        state.put("description", topic.getDescription());
        state.put("active", topic.isActive());
        return state;
    }

    static Map<String, ?> lesson(Lesson lesson) {
        var state = new LinkedHashMap<String, Object>();
        state.put("topicId", lesson.getTopic().getTopicId());
        state.put("title", lesson.getTitle());
        state.put("description", lesson.getDescription());
        state.put("language", lesson.getLanguage());
        state.put("orderIndex", lesson.getOrderIndex());
        state.put("active", lesson.isActive());
        return state;
    }

    static Map<String, ?> exercise(Exercise exercise) {
        var state = new LinkedHashMap<String, Object>();
        state.put("lessonId", exercise.getLesson().getLessonId());
        state.put("type", exercise.getType());
        state.put("difficulty", exercise.getDifficulty());
        state.put("active", exercise.isActive());
        // Import URLs can carry access credentials. Record whether media is configured.
        var content = exercise.getContent();
        state.put("imageConfigured", present(exercise.getImageUrl())
                || content.get("imageUrl") instanceof String image && present(image));
        state.put("audioConfigured", present(exercise.getAudioUrl()));
        state.put("content", content(content));
        state.put("answer", exercise.getCorrectAnswer().get("answer"));
        return state;
    }

    private static boolean present(String text) {
        return text != null && !text.isBlank();
    }

    private static Map<String, Object> content(Map<String, Object> source) {
        var selected = new LinkedHashMap<String, Object>();
        for (String field : TEXT_FIELDS) {
            if (source.get(field) instanceof String text) selected.put(field, text);
        }
        if (source.get("audioAlternativeInAssignments") instanceof Boolean allowed)
            selected.put("audioAlternativeInAssignments", allowed);
        if (source.get("options") instanceof List<?> options)
            selected.put("options", options.stream().filter(String.class::isInstance).toList());
        for (String field : List.of("questionParts", "hintParts")) {
            if (!(source.get(field) instanceof List<?> parts)) continue;
            var copied = new ArrayList<Map<String, String>>();
            for (Object part : parts) {
                if (part instanceof Map<?, ?> segment && segment.get("text") instanceof String text
                        && segment.get("lang") instanceof String language) {
                    copied.add(Map.of("text", text, "lang", language));
                }
            }
            selected.put(field, copied);
        }
        return selected;
    }
}
