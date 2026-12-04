package com.languageapp.backend.controller;

import com.languageapp.backend.dto.request.TopicImportRequest;
import com.languageapp.backend.enums.AccountChangeReason;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.service.AdminService;
import com.languageapp.backend.service.AdminImportService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AdminController {

    private final AdminImportService imports;
    private final AdminService adminService;
    private final com.languageapp.backend.service.ListReadService lists;

    @GetMapping("/courses")
    public com.languageapp.backend.dto.response.CursorPage<com.languageapp.backend.dto.response.CourseAdminResponse> courses(
            @RequestParam java.util.Map<String, String> params) {
        return lists.adminCourses(com.languageapp.backend.dto.request.ListQuery.of(params, "ASC"), params.get("language"));
    }

    @GetMapping("/courses/languages")
    public List<com.languageapp.backend.service.ListReadService.CourseLanguage> courseLanguages() {
        return lists.courseLanguages(true, null);
    }

    // --- CURRICULUM MANAGEMENT ---
    @PostMapping("/curriculum/import")
    public ResponseEntity<String> importCurriculum(@RequestBody java.util.List<TopicImportRequest> requests,
            Authentication auth) {
        imports.topics(requests, auth.getName());
        return ResponseEntity.ok("Curriculum imported successfully!");
    }

    @PutMapping("/curriculum/topic/{id}/status")
    public ResponseEntity<String> toggleTopicStatus(@PathVariable UUID id, @RequestParam boolean isActive,
            Authentication auth) {
        adminService.toggleTopicStatus(id, isActive, auth.getName());
        return ResponseEntity.ok("Topic status updated.");
    }

    @PutMapping("/curriculum/lesson/{id}/status")
    public ResponseEntity<String> toggleLessonStatus(@PathVariable UUID id, @RequestParam boolean isActive,
            Authentication auth) {
        adminService.toggleLessonStatus(id, isActive, auth.getName());
        return ResponseEntity.ok("Lesson status updated.");
    }

    @PutMapping("/curriculum/exercise/{id}/status")
    public ResponseEntity<String> toggleExerciseStatus(@PathVariable UUID id, @RequestParam boolean isActive,
            Authentication auth) {
        adminService.toggleExerciseStatus(id, isActive, auth.getName());
        return ResponseEntity.ok("Exercise status updated.");
    }

    @GetMapping("/curriculum/topics")
    public ResponseEntity<com.languageapp.backend.dto.response.CursorPage<com.languageapp.backend.dto.response.ListViews.TopicRow>> getAllTopics(
            @RequestParam java.util.Map<String, String> params) {
        return ResponseEntity.ok(
                lists.topics(com.languageapp.backend.dto.request.ListQuery.of(params, "ASC"), courseFilter(params)));
    }

    private UUID courseFilter(java.util.Map<String, String> params) {
        String raw = params.get("courseId");
        if (raw == null) return null;
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException invalid) {
            throw new com.languageapp.backend.exception.BadRequestException("Érvénytelen kurzusazonosító.");
        }
    }

    @PostMapping("/curriculum/topic/{topicId}/lesson/import")
    public ResponseEntity<String> importLessonsToTopic(
            @PathVariable UUID topicId,
            @RequestBody List<com.languageapp.backend.dto.request.LessonImportRequest> requests,
            Authentication auth) {

        imports.lessons(topicId, requests, auth.getName());
        return ResponseEntity.ok("Lessons imported successfully to topic!");
    }

    @PostMapping("/curriculum/lesson/{lessonId}/exercise/import")
    public ResponseEntity<String> importExercisesToLesson(
            @PathVariable UUID lessonId,
            @RequestBody List<com.languageapp.backend.dto.request.ExerciseImportRequest> requests,
            Authentication auth) {

        imports.exercises(lessonId, requests, auth.getName());
        return ResponseEntity.ok("Exercises imported successfully to lesson!");
    }


    @GetMapping("/users")
    public ResponseEntity<com.languageapp.backend.dto.response.CursorPage<com.languageapp.backend.dto.response.ListViews.UserRow>> getAllUsers(
            @RequestParam java.util.Map<String, String> params) {
        return ResponseEntity.ok(lists.users(com.languageapp.backend.dto.request.ListQuery.of(params, "ASC"),
                params.getOrDefault("role", "ALL")));
    }

    @PutMapping("/users/{userId}/role")
    public ResponseEntity<String> updateUserRole(
            @PathVariable UUID userId,
            @RequestParam Role newRole,
            @RequestParam(required = false) AccountChangeReason reason,
            @RequestParam(required = false) Role expectedRole,
            @RequestParam(required = false) UUID successorId,
            Authentication authentication) {

        adminService.updateUserRole(userId, newRole, authentication.getName(), reason, expectedRole, successorId);
        return ResponseEntity.ok("User role updated successfully.");
    }

    @GetMapping("/users/{userId}/role-impact")
    public AdminService.RoleChangeImpact roleChangeImpact(@PathVariable UUID userId) {
        return adminService.roleChangeImpact(userId);
    }

    @PutMapping("/users/{userId}/status")
    public ResponseEntity<String> toggleUserStatus(
            @PathVariable UUID userId,
            @RequestParam boolean isActive,
            @RequestParam(required = false) AccountChangeReason reason,
            Authentication authentication) {

        adminService.toggleUserStatus(userId, isActive, authentication.getName(), reason);
        return ResponseEntity.ok("User status updated successfully.");
    }

    // --- ACHIEVEMENT MANAGEMENT ---
    @PostMapping("/achievements/import/preview")
    public List<AdminImportService.AchievementPreview> previewAchievements(@RequestBody JsonNode document) {
        return imports.previewAchievements(document);
    }

    @PostMapping("/achievements/import")
    public ResponseEntity<String> importAchievements(@RequestBody JsonNode document, Authentication auth) {
        imports.achievements(document, auth.getName());
        return ResponseEntity.ok("Achievements imported successfully!");
    }

    @PutMapping("/achievements/{id}/status")
    public ResponseEntity<String> toggleAchievementStatus(@PathVariable UUID id, @RequestParam boolean isActive,
            Authentication auth) {
        adminService.toggleAchievementStatus(id, isActive, auth.getName());
        return ResponseEntity.ok("Achievement status updated.");
    }

    @PutMapping("/achievements/{id}")
    public com.languageapp.backend.dto.response.AchievementAdminView editAchievement(@PathVariable UUID id,
            @RequestBody AdminImportService.AchievementEdit request, Authentication auth) {
        return imports.editAchievement(id, request, auth.getName());
    }

    @GetMapping("/achievements")
    public ResponseEntity<List<com.languageapp.backend.dto.response.AchievementAdminView>> getAllAchievements() {
        return ResponseEntity.ok(adminService.getAllAchievements());
    }

    // --- CLASSROOM MANAGEMENT ---
    @GetMapping("/classrooms")
    public ResponseEntity<com.languageapp.backend.dto.response.CursorPage<com.languageapp.backend.dto.response.ListViews.ClassroomRow>> getAllClassrooms(
            @RequestParam java.util.Map<String, String> params) {
        return ResponseEntity.ok(lists.classrooms(com.languageapp.backend.dto.request.ListQuery.of(params, "ASC")));
    }

    @PutMapping("/classrooms/{id}/status")
    public ResponseEntity<String> toggleClassroomStatus(
            @PathVariable UUID id,
            @RequestParam boolean isActive,
            Authentication auth) {
        adminService.toggleClassroomStatus(id, isActive, auth.getName());
        return ResponseEntity.ok("Classroom status updated.");
    }

    @PutMapping("/classrooms/{id}/teacher")
    public ResponseEntity<Void> reassignClassroom(@PathVariable UUID id, @RequestParam UUID expectedTeacherId,
            @RequestParam UUID successorId, @RequestParam AccountChangeReason reason, Authentication auth) {
        adminService.reassignClassroom(id, expectedTeacherId, successorId, auth.getName(), reason);
        return ResponseEntity.noContent().build();
    }

    // --- SYSTEM LOGS ---
    @GetMapping("/logs")
    public ResponseEntity<com.languageapp.backend.dto.response.CursorPage<com.languageapp.backend.dto.response.ListViews.LogRow>> getSystemLogs(
            @RequestParam java.util.Map<String, String> params) {
        return ResponseEntity.ok(lists.logs(com.languageapp.backend.dto.request.ListQuery.of(params, "DESC")));
    }

    @GetMapping("/curriculum/topic/{id}/lessons")
    public com.languageapp.backend.dto.response.CursorPage<com.languageapp.backend.dto.response.ListViews.LessonRow> lessons(
            @PathVariable UUID id, @RequestParam java.util.Map<String, String> params) {
        return lists.lessons(id, com.languageapp.backend.dto.request.ListQuery.of(params, "ASC"));
    }

    @GetMapping("/curriculum/lesson/{id}/exercises")
    public com.languageapp.backend.dto.response.CursorPage<com.languageapp.backend.dto.response.ListViews.ExerciseRow> exercises(
            @PathVariable UUID id, @RequestParam java.util.Map<String, String> params) {
        return lists.exercises(id, com.languageapp.backend.dto.request.ListQuery.of(params, "ASC"));
    }

    @GetMapping("/curriculum/exercise/{id}")
    public com.languageapp.backend.dto.response.AdminExercisePreview preview(@PathVariable UUID id) {
        return adminService.getExercisePreview(id);
    }

    @PutMapping("/curriculum/exercise/{id}/accepted-answers")
    public com.languageapp.backend.dto.response.AdminExercisePreview updateTranslationAnswers(@PathVariable UUID id,
            @RequestBody AdminService.TranslationAnswers request, Authentication auth) {
        return adminService.updateTranslationAnswers(id, request, auth.getName());
    }
}
