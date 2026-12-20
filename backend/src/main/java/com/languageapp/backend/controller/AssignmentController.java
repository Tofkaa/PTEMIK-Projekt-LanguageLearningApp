package com.languageapp.backend.controller;

import com.languageapp.backend.dto.request.AssignmentCreateRequest;
import com.languageapp.backend.dto.request.AssignmentSubmitRequest;
import com.languageapp.backend.dto.request.TeacherGradeRequest;
import com.languageapp.backend.dto.response.*;
import com.languageapp.backend.enums.GradePublicationMode;
import com.languageapp.backend.service.AssignmentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/assignments")
@RequiredArgsConstructor
public class AssignmentController {

    private final AssignmentService assignmentService;

    @GetMapping("/sessions/{sessionId}")
    public ResponseEntity<AssignmentRecoveryResponse> recover(@PathVariable UUID sessionId, Authentication auth) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(assignmentService.recoverSession(sessionId, auth.getName()));
    }

    @PutMapping("/sessions/{sessionId}/draft")
    public ResponseEntity<AssignmentDraftResponse> saveDraft(@PathVariable UUID sessionId,
            @Valid @RequestBody com.languageapp.backend.dto.request.AssignmentDraftRequest request,
            Authentication auth) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(assignmentService.saveDraft(sessionId, request, auth.getName()));
    }

    @PostMapping("/sessions/{sessionId}/exercises/{exerciseId}/check")
    public ResponseEntity<ExerciseCheckResponse> checkSessionExercise(@PathVariable UUID sessionId,
            @PathVariable UUID exerciseId,
            @Valid @RequestBody com.languageapp.backend.dto.request.ExerciseCheckRequest request,
            Authentication auth) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(assignmentService.checkSessionExercise(sessionId, exerciseId, auth.getName(),
                        request.getAnswer()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<AssignmentResponse> getDetails(@PathVariable UUID id, Authentication auth) {
        return ResponseEntity.ok(assignmentService.getAssignmentDetails(id, auth.getName()));
    }

    @GetMapping("/{id}/accommodations")
    @PreAuthorize("hasRole('TEACHER')")
    public ResponseEntity<List<AssignmentAccommodationResponse>> getAccommodations(@PathVariable UUID id,
            Authentication auth) {
        return ResponseEntity.ok(assignmentService.getAccommodations(id, auth.getName()));
    }

    @PutMapping("/{id}/accommodations/{userId}")
    @PreAuthorize("hasRole('TEACHER')")
    public ResponseEntity<Void> updateAccommodation(@PathVariable UUID id, @PathVariable UUID userId,
            @Valid @RequestBody com.languageapp.backend.dto.request.AssignmentAccommodationRequest request,
            Authentication auth) {
        assignmentService.updateAccommodation(id, userId, request, auth.getName());
        return ResponseEntity.ok().build();
    }

    @GetMapping("/sessions/{sessionId}/timing")
    public ResponseEntity<AssignmentTimingResponse> getSessionTiming(@PathVariable UUID sessionId,
            Authentication auth) {
        return ResponseEntity.ok(assignmentService.getSessionTiming(sessionId, auth.getName()));
    }

    /**
     * Teacher creates a new assignment for a specific classroom.
     */
    @PostMapping("/classroom/{classroomId}")
    @PreAuthorize("hasRole('TEACHER')")
    public ResponseEntity<Void> createAssignment(
            @PathVariable UUID classroomId,
            @Valid @RequestBody AssignmentCreateRequest request,
            Authentication auth) {
        assignmentService.createAssignment(classroomId, request, auth.getName());
        return ResponseEntity.ok().build();
    }

    /**
     * Teacher retrieves all assignments created for their classroom.
     */
    @GetMapping("/classroom/{classroomId}")
    public ResponseEntity<List<AssignmentResponse>> getClassroomAssignments(
            @PathVariable UUID classroomId,
            Authentication auth) {
        return ResponseEntity.ok(assignmentService.getAssignmentsByClassroom(classroomId, auth.getName()));
    }

    /**
     * Student retrieves their active assignments across all classrooms.
     */
    @GetMapping("/active")
    public ResponseEntity<List<AssignmentResponse>> getMyActiveAssignments(Authentication auth) {
        return ResponseEntity.ok(assignmentService.getActiveAssignmentsForStudent(auth.getName()));
    }

    @GetMapping("/my-history")
    public ResponseEntity<CursorPage<AssignmentService.OwnSubmission>> ownSubmissionHistory(
            Authentication auth, @RequestParam Map<String, String> params) {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(assignmentService.ownSubmissionHistory(
                auth.getName(), com.languageapp.backend.dto.request.ListQuery.of(params, "DESC")));
    }

    /**
     * Student starts or resumes an assignment.
     */
    @PostMapping("/{id}/start")
    public ResponseEntity<AssignmentStartResponse> startAssignment(
            @PathVariable UUID id,
            Authentication auth) {
        return ResponseEntity.ok(assignmentService.startAssignment(id, auth.getName()));
    }

    /**
     * Student submits the final results for an assignment.
     */
    @PostMapping("/sessions/{sessionId}/submit")
    public ResponseEntity<AssignmentTimingResponse> submitAssignment(
            @PathVariable UUID sessionId,
            @Valid @RequestBody AssignmentSubmitRequest request,
            Authentication auth) {
        return ResponseEntity.ok(assignmentService.submitAssignment(sessionId, request, auth.getName()));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('TEACHER')")
    public ResponseEntity<Void> deleteAssignment(
            @PathVariable UUID id,
            Authentication auth) {
        assignmentService.deleteAssignment(id, auth.getName());
        return ResponseEntity.ok().build();
    }

    /**
     * Teacher retrieves all submissions to a specific assignment.
     */
    @GetMapping("/{id}/sessions")
    @PreAuthorize("hasRole('TEACHER')")
    public ResponseEntity<CursorPage<AssignmentSessionResponse>> getAssignmentSessions(@PathVariable UUID id,
            Authentication auth, @RequestParam java.util.Map<String, String> params) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(assignmentService.sessionPage(id, auth.getName(), true,
                        com.languageapp.backend.dto.request.ListQuery.of(params, "DESC")));
    }

    /**
     * Teacher saves a private grade for a submission.
     */
    @PostMapping("/sessions/{sessionId}/grade")
    @PreAuthorize("hasRole('TEACHER')")
    public ResponseEntity<TeacherGradeResponse> gradeAssignmentSession(
            @PathVariable UUID sessionId,
            @Valid @RequestBody TeacherGradeRequest request,
            Authentication auth) {
        return ResponseEntity.ok(
                new TeacherGradeResponse(assignmentService.gradeSession(sessionId, request, auth.getName())));
    }

    @PostMapping("/{id}/grades/publish")
    @PreAuthorize("hasRole('TEACHER')")
    public Map<String, Integer> publishGrades(@PathVariable UUID id, @RequestParam GradePublicationMode mode,
            Authentication auth) {
        return Map.of("published", assignmentService.publishGrades(id, mode, auth.getName()));
    }

    @GetMapping("/{id}/my-sessions")
    public ResponseEntity<CursorPage<AssignmentSessionResponse>> getMyAssignmentSessions(@PathVariable UUID id,
            Authentication auth, @RequestParam java.util.Map<String, String> params) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(assignmentService.sessionPage(id, auth.getName(), false,
                        com.languageapp.backend.dto.request.ListQuery.of(params, "DESC")));
    }

    @GetMapping("/classroom/{classroomId}/statistics")
    public ResponseEntity<ClassroomStatisticsResponse> getClassroomStatistics(@PathVariable UUID classroomId,
            Authentication auth) {
        return ResponseEntity.ok(assignmentService.getClassroomStatistics(classroomId, auth.getName()));
    }


    @GetMapping("/classroom/{classroomId}/my-statistics")
    public ResponseEntity<StudentClassroomStatisticsResponse> getMyClassroomStatistics(
            @PathVariable UUID classroomId,
            Authentication auth) {
        return ResponseEntity.ok(assignmentService.getStudentClassroomStats(classroomId, auth.getName()));
    }

    /**
     * Teacher retrieves advanced analytics (heatmap and item analysis) for a classroom.
     */
    @GetMapping("/classroom/{classroomId}/advanced-statistics")
    @PreAuthorize("hasRole('TEACHER')")
    public ResponseEntity<ClassroomAnalyticsResponse> getClassroomAdvancedStatistics(
            @PathVariable UUID classroomId,
            Authentication auth) {
        return ResponseEntity.ok(assignmentService.getClassroomAnalytics(classroomId, auth.getName()));
    }

    @GetMapping("/sessions/{id}/published")
    public ResponseEntity<AssignmentSessionResponse> published(@PathVariable UUID id, Authentication auth) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(assignmentService.publishedSession(id, auth.getName()));
    }

    @GetMapping("/{id}/submission-summary")
    @PreAuthorize("hasRole('TEACHER')")
    public AssignmentSubmissionSummary submissionSummary(@PathVariable UUID id, Authentication auth) {
        return assignmentService.submissionSummary(id, auth.getName());
    }
}
