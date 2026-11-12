package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.ExerciseImportRequest;
import com.languageapp.backend.dto.request.LessonImportRequest;
import com.languageapp.backend.dto.request.TopicImportRequest;
import com.languageapp.backend.entity.Achievement;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Compatibility imports commit their business operation and existing audit event together. */
@Service
@RequiredArgsConstructor
@Transactional
public class AdminImportService {
    private final CurriculumService curriculum;
    private final AdminService audit;
    private final AuditTrail auditTrail;

    public void topics(List<TopicImportRequest> requests,String actor) {
        curriculum.importCurriculum(requests, actor);
        audit.logImportAction(actor,"CURRICULUM_IMPORTED",requests.size()+" teljes témakör importálva.");
        auditTrail.successForEmail(actor, "CURRICULUM_IMPORTED", "CURRICULUM_IMPORT", null, null,
                Map.of("topics", requests.size()), null);
    }
    public void lessons(UUID topic,List<LessonImportRequest> requests,String actor) {
        curriculum.importLessonsToExistingTopic(topic, requests, actor);
        audit.logImportAction(actor,"LESSON_IMPORTED",requests.size()+" új lecke importálva egy meglévő témakörhöz.");
        auditTrail.successForEmail(actor, "LESSON_IMPORTED", "TOPIC", topic, null,
                Map.of("lessons", requests.size()), null);
    }
    public void exercises(UUID lesson,List<ExerciseImportRequest> requests,String actor) {
        curriculum.importExercisesToExistingLesson(lesson, requests, actor);
        audit.logImportAction(actor,"EXERCISE_IMPORTED",requests.size()+" új feladat importálva egy meglévő leckéhez.");
        auditTrail.successForEmail(actor, "EXERCISE_IMPORTED", "LESSON", lesson, null,
                Map.of("exercises", requests.size()), null);
    }
    public void achievements(List<Achievement> requests,String actor) {
        audit.importAchievements(requests);
        audit.logImportAction(actor,"ACHIEVEMENT_IMPORTED",requests.size()+" új kitüntetés importálva.");
        auditTrail.successForEmail(actor, "ACHIEVEMENT_IMPORTED", "ACHIEVEMENT_IMPORT", null, null,
                Map.of("achievements", requests.size()), null);
    }
}
