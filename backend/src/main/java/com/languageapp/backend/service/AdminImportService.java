package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.ExerciseImportRequest;
import com.languageapp.backend.dto.request.LessonImportRequest;
import com.languageapp.backend.dto.request.TopicImportRequest;
import com.languageapp.backend.entity.Achievement;
import com.languageapp.backend.dto.response.AchievementAdminView;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.exception.ConflictException;
import com.languageapp.backend.exception.ResourceNotFoundException;
import com.languageapp.backend.repository.AchievementRepository;
import com.languageapp.backend.validation.AchievementImportRules;
import com.languageapp.backend.validation.AchievementImportRules.Appearance;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Compatibility imports commit their business operation and existing audit event together. */
@Service
@RequiredArgsConstructor
@Transactional
public class AdminImportService {
    private final CurriculumService curriculum;
    private final AdminService audit;
    private final AuditTrail auditTrail;
    private final AchievementRepository achievementRepository;

    public record AchievementPreview(String name, String description, String iconUrl, Map<String, Object> criteria,
                                     boolean active, int rewardPoints) { }
    public record AchievementEdit(Appearance expected, Appearance value) { }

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
    @Transactional(readOnly = true)
    public List<AchievementPreview> previewAchievements(JsonNode document) {
        var items = AchievementImportRules.parse(document);
        requireUnusedAchievementNames(items);
        return items.stream().map(item -> new AchievementPreview(item.getName(), item.getDescription(), item.getIconUrl(),
                item.getCriteria(), item.isActive(), AchievementRewardPolicy.points(item))).toList();
    }

    public void achievements(JsonNode document, String actor) {
        var requests = AchievementImportRules.parse(document);
        achievementRepository.lockBootstrapImports();
        requireUnusedAchievementNames(requests);
        achievementRepository.saveAll(requests);
        audit.logImportAction(actor,"ACHIEVEMENT_IMPORTED",requests.size()+" új kitüntetés importálva.");
        auditTrail.successForEmail(actor, "ACHIEVEMENT_IMPORTED", "ACHIEVEMENT_IMPORT", null, null,
                Map.of("achievements", requests.size()), null);
    }

    public AchievementAdminView editAchievement(UUID id, AchievementEdit request, String actor) {
        if (request == null || request.expected() == null) throw new BadRequestException("Hiányzik az eredeti kitüntetés.");
        var value = AchievementImportRules.appearance(request.value());
        achievementRepository.lockBootstrapImports();
        var achievement = achievementRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("A kitüntetés nem található."));
        var before = appearanceOf(achievement);
        if (!before.equals(request.expected())) {
            throw new ConflictException("A kitüntetés időközben megváltozott. Nyisd meg újra a szerkesztőt.");
        }
        if (before.equals(value)) return AchievementAdminView.from(achievement);
        if (!before.name().equals(value.name()) && !achievementRepository.findByNameIn(List.of(value.name())).isEmpty()) {
            throw new ConflictException("Már van ilyen nevű kitüntetés.");
        }
        achievement.setName(value.name());
        achievement.setDescription(value.description());
        achievement.setIconUrl(value.iconUrl());
        audit.logImportAction(actor, "ACHIEVEMENT_UPDATED", id.toString());
        auditTrail.successForEmail(actor, "ACHIEVEMENT_UPDATED", "ACHIEVEMENT", id, auditAppearance(before), auditAppearance(value), null);
        return AchievementAdminView.from(achievement);
    }

    private Appearance appearanceOf(Achievement achievement) {
        return new Appearance(achievement.getName(), achievement.getDescription(), achievement.getIconUrl());
    }

    private Map<String, ?> auditAppearance(Appearance appearance) {
        var state = new java.util.LinkedHashMap<String, Object>();
        state.put("name", appearance.name());
        state.put("description", appearance.description());
        state.put("iconUrl", appearance.iconUrl());
        return state;
    }

    private void requireUnusedAchievementNames(List<Achievement> items) {
        var names = items.stream().map(Achievement::getName).toList();
        var existing = achievementRepository.findByNameIn(names);
        if (!existing.isEmpty()) {
            throw new ConflictException("Már van ilyen nevű kitüntetés: " + existing.getFirst().getName() + ".");
        }
    }
}
