package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.ExerciseImportRequest;
import com.languageapp.backend.entity.Course;
import com.languageapp.backend.exception.BadRequestException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.*;

/**
 * Bounded pages, under the same advisory lock used by CMS writes. No provider IO.
 */
@Component
@RequiredArgsConstructor
public class CoursePublicationRules {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final CurriculumService curriculum;

    public void requireReady(Course course) {
        UUID after = null;
        int count = 0;
        while (true) {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "select e.exercise_id,e.type,e.difficulty,e.content::text,e.correct_answer::text,e.image_url,e" +
                            ".audio_url from exercises e join lessons l on l.lesson_id=e.lesson_id join lesson_topics" +
                            " t on t.topic_id=l.topic_id where t.course_id=? and t.is_active and l.is_active and e" +
                            ".is_active and (?::uuid is null or e.exercise_id>?::uuid) order by e.exercise_id limit " +
                            "100",
                    course.getCourseId(), after, after);
            if (rows.isEmpty()) break;
            for (var row : rows) {
                var exercise = new ExerciseImportRequest();
                exercise.setType((String) row.get("type"));
                exercise.setDifficulty((String) row.get("difficulty"));
                exercise.setImageUrl((String) row.get("image_url"));
                exercise.setAudioUrl((String) row.get("audio_url"));
                try {
                    exercise.setContent(json.readValue((String) row.get("content"),
                            new tools.jackson.core.type.TypeReference<Map<String, Object>>() {
                            }));
                    exercise.setCorrectAnswer(json.readValue((String) row.get("correct_answer"),
                            new tools.jackson.core.type.TypeReference<Map<String, Object>>() {
                            }));
                    curriculum.validateCourseExercise(course.getLanguageCode(), exercise);
                } catch (RuntimeException invalid) {
                    throw new BadRequestException(
                            "A kurzus nem publikálható. Hibás aktív feladat: " + row.get("exercise_id") + ". " +
                                    (invalid instanceof BadRequestException ? invalid.getMessage() :
                                            "Érvénytelen feladatszerkezet."));
                }
                after = (UUID) row.get("exercise_id");
                count++;
            }
            if (rows.size() < 100) break;
        }
        if (count == 0) throw new BadRequestException(
                "Publikáláshoz legalább egy aktív témakör, benne aktív lecke és érvényes feladat szükséges.");
    }
}
