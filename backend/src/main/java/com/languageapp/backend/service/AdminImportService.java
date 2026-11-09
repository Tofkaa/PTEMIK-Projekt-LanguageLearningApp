package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.ExerciseImportRequest;
import com.languageapp.backend.dto.request.LessonImportRequest;
import com.languageapp.backend.dto.request.TopicImportRequest;
import com.languageapp.backend.entity.Achievement;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.UUID;

/** Compatibility imports commit their business operation and existing audit event together. */
@Service
@RequiredArgsConstructor
@Transactional
public class AdminImportService {
    private final CurriculumService curriculum;
    private final AdminService audit;

    public void topics(List<TopicImportRequest> requests,String actor) {
        curriculum.importCurriculum(requests);
        audit.logImportAction(actor,"CURRICULUM_IMPORTED",requests.size()+" teljes témakör importálva.");
    }
    public void lessons(UUID topic,List<LessonImportRequest> requests,String actor) {
        curriculum.importLessonsToExistingTopic(topic,requests);
        audit.logImportAction(actor,"LESSON_IMPORTED",requests.size()+" új lecke importálva egy meglévő témakörhöz.");
    }
    public void exercises(UUID lesson,List<ExerciseImportRequest> requests,String actor) {
        curriculum.importExercisesToExistingLesson(lesson,requests);
        audit.logImportAction(actor,"EXERCISE_IMPORTED",requests.size()+" új feladat importálva egy meglévő leckéhez.");
    }
    public void achievements(List<Achievement> requests,String actor) {
        audit.importAchievements(requests);
        audit.logImportAction(actor,"ACHIEVEMENT_IMPORTED",requests.size()+" új kitüntetés importálva.");
    }
}
