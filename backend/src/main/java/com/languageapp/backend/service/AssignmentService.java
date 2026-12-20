package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.*;
import com.languageapp.backend.dto.response.*;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.exception.ForbiddenException;
import com.languageapp.backend.exception.ResourceNotFoundException;
import com.languageapp.backend.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import com.languageapp.backend.dto.request.ExerciseSubmission;
import com.languageapp.backend.enums.GradePublicationMode;
import com.languageapp.backend.enums.MembershipStatus;

import java.time.Instant;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Service orchestrating the lifecycle of classroom assignments.
 * Handles the creation, session tracking, anti-cheat generation (dynamic sub-setting),
 * and secure server-side evaluation of student submissions.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssignmentService {
    private final CourseAccess courseAccess;
    private final StudentRemainingAssignments remainingAssignments;
    private final ClassroomAssignmentRepository assignmentRepository;
    private final ClassroomRepository classroomRepository;
    private final ExerciseRepository exerciseRepository;
    private final UserRepository userRepository;
    private final ClassroomMemberRepository classroomMemberRepository;
    private final AssignmentSessionRepository sessionRepository;
    private final CursorLists cursorLists;
    private final AssignmentAccommodationRepository accommodationRepository;
    private final EvaluationService evaluationService;
    private final Clock clock;

    private final ObjectMapper objectMapper;
    private final AssignmentJson savedJson;
    private final AssignmentTiming timing;
    private final AssignmentAllocation allocation;
    private final AssignmentDrafts drafts;
    private final AssignmentGrading grading;
    private final AssignmentEvents events;
    private final AssignmentReporting reporting;
    private final AuditTrail auditTrail;

    /**
     * Creates a new classroom assignment.
     * Supports standard fixed exercise lists and dynamic "RANDOM_SUBSET" generation for anti-cheat purposes.
     *
     * @param classroomId  The UUID of the classroom where the assignment is created.
     * @param request      The DTO containing scheduling rules, test constraints, and exercise configurations.
     * @param teacherEmail The email of the user attempting to create the assignment (must be the classroom owner).
     * @throws ResourceNotFoundException if the target classroom is not found.
     * @throws BadRequestException       if the user is unauthorized or no exercises are selected.
     */
    @Transactional
    public void createAssignment(UUID classroomId, AssignmentCreateRequest request, String teacherEmail) {
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResourceNotFoundException("Classroom not found."));

        if (!ClassroomPermissions.teaches(classroom, teacherEmail)) {
            throw new BadRequestException("Unauthorized to create assignments in this classroom.");
        }
        courseAccess.requireLearning(classroom.getTeacher().getUserId(), classroom.getCourse().getCourseId(), true);

        if (request.getAvailableFrom() != null && request.getAvailableUntil() != null
                && !request.getAvailableFrom().isBefore(request.getAvailableUntil())) {
            throw new BadRequestException("A határidőnek a kezdési időpont után kell lennie.");
        }

        if (request.isAllowRetries() && !request.isHasFeedback()) {
            throw new BadRequestException("Második esély csak azonnali visszajelzés mellett engedélyezhető.");
        }

        ClassroomAssignment assignment = new ClassroomAssignment();
        assignment.setClassroom(classroom);
        assignment.setTitle(request.getTitle());
        assignment.setDescription(request.getDescription());
        assignment.setTest(request.isTest());
        assignment.setRandomized(request.isRandomized());
        assignment.setAllowRetries(request.isAllowRetries());
        assignment.setHasFeedback(request.isHasFeedback());
        assignment.setAllowDictionary(request.isAllowDictionary());
        assignment.setAllowLateSubmission(request.isAllowLateSubmission());
        assignment.setMaxAttempts(request.getMaxAttempts());
        assignment.setAvailableFrom(request.getAvailableFrom());
        assignment.setAvailableUntil(request.getAvailableUntil());
        assignment.setTimeLimitMinutes(request.getTimeLimitMinutes());

        // Anti-Cheat generation settings
        assignment.setGenerationMode(request.getGenerationMode() != null ? request.getGenerationMode().name()
                : com.languageapp.backend.enums.AssignmentGenerationMode.FIXED.name());
        assignment.setQuestionCount(request.getQuestionCount());

        List<Exercise> exercises = exerciseRepository.findAllById(request.getExerciseIds());
        if (exercises.isEmpty()) {
            throw new BadRequestException("At least one valid exercise must be selected.");
        }
        assignment.setExercises(exercises);

        // Validate every student before publishing: no partially configured assignment on failure.
        List<AssignmentAccommodation> initialAccommodations = new ArrayList<>();
        var studentIds = new java.util.HashSet<UUID>();
        if (request.getAccommodations() != null) {
            for (var initial : request.getAccommodations()) {
                if (initial == null || initial.getUserId() == null || !studentIds.add(initial.getUserId())) {
                    throw new BadRequestException("Hiányzó vagy ismétlődő tanuló az egyéni időbeállításokban.");
                }
                var member = requireAcceptedMember(assignment, initial.getUserId());
                timing.validateAccommodation(assignment, initial);
                var accommodation = new AssignmentAccommodation();
                accommodation.setAssignment(assignment);
                accommodation.setUser(member.getUser());
                accommodation.setExtraMinutes(initial.getExtraMinutes());
                accommodation.setUnlimited(initial.isUnlimited());
                accommodation.setAvailableUntilOverride(initial.getAvailableUntilOverride());
                initialAccommodations.add(accommodation);
            }
        }
        assignmentRepository.save(assignment);
        if (!initialAccommodations.isEmpty()) accommodationRepository.saveAll(initialAccommodations);
        UUID teacherId = classroom.getTeacher().getUserId();
        auditTrail.success(teacherId, "ASSIGNMENT_CREATED", "ASSIGNMENT", assignment.getAssignmentId(),
                null, assignmentSettings(assignment), null);
        for (var accommodation : initialAccommodations) {
            recordAccommodation(teacherId, accommodation, null);
        }

        events.notifyAfterCommit(classroomMemberRepository.findAllByClassroom_ClassroomIdAndStatus(classroomId,
                        MembershipStatus.ACCEPTED)
                .stream().map(member -> member.getUser().getEmail()).toList());
    }

    /**
     * Retrieves the list of assignments for a specific classroom (Teacher perspective).
     *
     * @param classroomId The UUID of the target classroom.
     * @param email       The email of the requesting user.
     * @return List of {@link AssignmentResponse} containing metadata and completion status.
     */
    @Transactional(readOnly = true)
    public List<AssignmentResponse> getAssignmentsByClassroom(UUID classroomId, String email) {
        requireClassroomAccess(classroomId, email);
        return assignmentRepository.findAllByClassroom_ClassroomIdOrderByCreatedAtDesc(classroomId)
                .stream()
                .map(a -> mapToResponse(a, email))
                .toList();
    }

    /**
     * Retrieves all active, open assignments across all classrooms a student is enrolled in.
     *
     * @param email The email of the student.
     * @return List of currently available {@link AssignmentResponse}.
     */
    @Transactional(readOnly = true)
    public List<AssignmentResponse> getActiveAssignmentsForStudent(String email) {
        User student = userRepository.findByEmail(email).orElseThrow();
        if (!ClassroomPermissions.isStudent(student)) return List.of();
        return assignmentRepository.findActiveAssignmentsForStudent(student.getUserId(), clock.instant())
                .stream()
                .map(a -> mapToResponse(a, email))
                .toList();
    }

    /**
     * Initiates or resumes an assignment session for a student.
     * Handles the dynamic allocation of exercises based on the assignment's generation mode (e.g., RANDOM_SUBSET).
     *
     * @param assignmentId The UUID of the assignment to start.
     * @param email        The email of the requesting student.
     * @return {@link AssignmentStartResponse} containing session ID, timer details, and the finalized exercise subset.
     * @throws BadRequestException if access is denied, time window is closed, or max attempts are reached.
     */
    @Transactional
    public AssignmentStartResponse startAssignment(UUID assignmentId, String email) {
        User user = userRepository.findByEmailForAuthentication(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));
        ClassroomPermissions.requireStudent(user);

        ClassroomAssignment assignment = assignmentRepository.findForStudentWork(assignmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assignment not found."));

        boolean isMember = classroomMemberRepository.findByClassroom_ClassroomIdAndUser_UserId(
                        assignment.getClassroom().getClassroomId(), user.getUserId())
                .filter(m -> m.getStatus() == MembershipStatus.ACCEPTED).isPresent();

        if (!isMember) {
            throw new BadRequestException("Access denied: Not a member of this classroom.");
        }

        if (assignment.getAvailableFrom() != null && clock.instant().isBefore(assignment.getAvailableFrom())) {
            throw new BadRequestException("Ez a feladat még nem elérhető!");
        }

        assignmentRepository.lockStudentStart("assignment-start:" + assignmentId + ":" + user.getUserId());
        List<AssignmentSession> userSessions = sessionRepository.findLockedStudentAttempts(assignmentId,
                user.getUserId());

        Optional<AssignmentSession> ongoingSession = userSessions.stream()
                .filter(s -> s.getFinishedAt() == null)
                .findFirst();

        AssignmentSession session;
        if (ongoingSession.isPresent()) {
            session = ongoingSession.get();
            log.info("assignment.resumed");
        } else {
            courseAccess.requireLearning(user.getUserId(), assignment.getClassroom().getCourse().getCourseId(), true);
            Instant availableUntil = timing.configuredDeadline(assignment, user.getUserId());
            if (availableUntil != null && !clock.instant().isBefore(availableUntil)) {
                throw new BadRequestException("A feladat egyéni beadási határideje lejárt.");
            }
            long completedCount = userSessions.stream().filter(s -> s.getFinishedAt() != null).count();

            if (assignment.getMaxAttempts() != null && completedCount >= assignment.getMaxAttempts()) {
                throw new BadRequestException("Maximum próbálkozások száma elérve!");
            }

            session = new AssignmentSession();
            session.setAssignment(assignment);
            session.setUser(user);
            session.setStartedAt(clock.instant());
            timing.initializeTiming(session);
            session = sessionRepository.save(session);
            log.info("assignment.started");
        }

        timing.initializeTiming(session);

        List<Exercise> exercises = allocation.sessionExercises(session);

        return new AssignmentStartResponse(
                session.getSessionId(),
                session.getStartedAt(),
                session.getEffectiveTimeLimitMinutes(),
                assignment.isAllowRetries() && assignment.isHasFeedback(),
                assignment.isHasFeedback(),
                assignmentPrompts(assignment, exercises),
                assignment.getClassroom().getClassroomId(),
                timing.timingResponse(session), assignment.getClassroom().getCourse().getCourseId(),
                assignment.getClassroom().getCourse().getLanguageCode(),
                assignment.getClassroom().getCourse().isDictionaryEnabled()
        );
    }

    private List<ExerciseSnapshot> assignmentPrompts(ClassroomAssignment assignment, List<Exercise> exercises) {
        boolean allowAudioAlternative = !assignment.isTest() || assignment.isAllowDictionary();
        return StudentExerciseView.responses(exercises, !assignment.isHasFeedback(), allowAudioAlternative);
    }

    /**
     * Evaluates a completed assignment session securely on the server-side.
     * Adjusts the scoring logic dynamically if a subset generation mode was used.
     *
     * @param sessionId The UUID of the active session.
     * @param request   The DTO containing the student's raw answers.
     * @param email     The email of the student submitting the assignment.
     * @throws BadRequestException if the session is invalid, unauthorized, or submitted past the hard deadline.
     */
    @Transactional
    public AssignmentTimingResponse submitAssignment(UUID sessionId, AssignmentSubmitRequest request, String email) {
        Instant submittedAt = clock.instant();
        AssignmentSession session = lockedStudentSession(sessionId, email);

        if (!session.getUser().getEmail().equals(email)) {
            throw new BadRequestException("Unauthorized access to session.");
        }

        // A lost HTTP response may cause a deliberate retry. Never evaluate twice.
        requireAcceptedMember(session.getAssignment(), session.getUser().getUserId());
        ClassroomPermissions.requireStudent(session.getUser());
        if (session.getFinishedAt() != null) return timing.timingResponse(session, true);
        timing.initializeTiming(session);
        allocation.sessionExercises(session);
        if (!finishExpired(session)) {
            drafts.checkRevision(session, request.getRevision());
            grading.finishSession(session, request.getAnswers(), submittedAt, false);
        }
        return timing.timingResponse(session, true);
    }

    /**
     * Use the same learner lock as lesson/practice submissions, before locking their session.
     */
    private AssignmentSession lockedStudentSession(UUID id) {
        UUID studentId = sessionRepository.findStudentId(id)
                .orElseThrow(() -> new ResourceNotFoundException("Session not found."));
        return lockStudentAndSession(id, studentId);
    }

    private AssignmentSession lockedStudentSession(UUID id, String email) {
        return lockStudentAndSession(id, requireSessionOwner(id, email));
    }

    private UUID requireSessionOwner(UUID id, String email) {
        return sessionRepository.findOwnedStudentId(id, email)
                .orElseThrow(() -> new BadRequestException("Nincs jogosultságod ehhez a próbálkozáshoz."));
    }

    private AssignmentSession lockStudentAndSession(UUID id, UUID studentId) {
        userRepository.findForLearningUpdate(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));
        return lockedSession(id);
    }

    /**
     * Lock order: shared assignment metadata, then this session exclusively; no other student is excluded.
     */
    private AssignmentSession lockedSession(UUID id) {
        UUID assignmentId = sessionRepository.findAssignmentId(id)
                .orElseThrow(() -> new ResourceNotFoundException("Session not found."));
        return lockedSession(id, assignmentId);
    }

    private AssignmentSession lockedSession(UUID id, UUID assignmentId) {
        assignmentRepository.findForStudentWork(assignmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assignment not found."));
        return sessionRepository.findLockedById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Session not found."));
    }

    private void requireStudentSession(AssignmentSession s, String email) {
        if (!s.getUser().getEmail().equals(email))
            throw new BadRequestException("Nincs jogosultságod ehhez a próbálkozáshoz.");
        requireAcceptedMember(s.getAssignment(), s.getUser().getUserId());
        ClassroomPermissions.requireStudent(s.getUser());
    }

    @Transactional
    public AssignmentRecoveryResponse recoverSession(UUID id, String email) {
        AssignmentSession s = lockedStudentSession(id, email);
        requireStudentSession(s, email);
        if (s.getFinishedAt() == null) timing.initializeTiming(s);
        List<Exercise> exercises = s.getFinishedAt() != null && s.getAllocatedExerciseIds() == null
                ? List.of() : allocation.sessionExercises(s);
        finishExpired(s);
        var a = s.getAssignment();
        return new AssignmentRecoveryResponse(
                new AssignmentStartResponse(id, s.getStartedAt(), s.getEffectiveTimeLimitMinutes(),
                        a.isAllowRetries() && a.isHasFeedback(), a.isHasFeedback(), assignmentPrompts(a, exercises),
                        a.getClassroom().getClassroomId(), timing.timingResponse(s, true),
                        a.getClassroom().getCourse().getCourseId(), a.getClassroom().getCourse().getLanguageCode(),
                        a.getClassroom().getCourse().isDictionaryEnabled()),
                mapToResponse(a, email), drafts.draft(s), s.getDraftRevision(), s.getDraftSavedAt());
    }

    @Transactional
    public AssignmentDraftResponse saveDraft(UUID id, AssignmentDraftRequest request, String email) {
        AssignmentSession s = lockedStudentSession(id, email);
        requireStudentSession(s, email);
        timing.initializeTiming(s);
        List<Exercise> exercises = allocation.sessionExercises(s);
        if (s.getFinishedAt() != null || finishExpired(s))
            return new AssignmentDraftResponse(s.getDraftRevision(), s.getDraftSavedAt(),
                    timing.timingResponse(s, true));
        String savedState = drafts.validateAndEncode(s, request, exercises);
        Instant acceptedAt = clock.instant();
        if (finishExpired(s, acceptedAt)) return new AssignmentDraftResponse(s.getDraftRevision(), s.getDraftSavedAt(),
                timing.timingResponse(s, true));
        s.setDraftState(savedState);
        s.setDraftRevision(s.getDraftRevision() + 1);
        s.setDraftSavedAt(acceptedAt);
        return new AssignmentDraftResponse(s.getDraftRevision(), s.getDraftSavedAt(), timing.timingResponse(s));
    }

    /**
     * Reject late edits, but close using the last snapshot accepted before the deadline.
     */
    private boolean finishExpired(AssignmentSession s) {
        return finishExpired(s, clock.instant());
    }

    private boolean finishExpired(AssignmentSession s, Instant now) {
        if (s.getFinishedAt() != null) return true;
        Instant end = timing.timingResponse(s).deadline();
        if (s.getAssignment().isAllowLateSubmission() || end == null || now.isBefore(end)) return false;
        List<ExerciseSubmission> answers = drafts.expiryAnswers(s);
        var before = gradeState(s);
        grading.finishSession(s, answers, end, true);
        auditTrail.systemSuccessForSubject("ASSIGNMENT_EXPIRY", "ASSIGNMENT_SESSION_EXPIRED", "ASSIGNMENT_SESSION",
                s.getSessionId(), s.getUser().getUserId(), before, gradeState(s), null);
        return true;
    }

    @Transactional
    public void closeExpiredSession(UUID id) {
        AssignmentSession s = lockedStudentSession(id);
        if (s.getAllocatedExerciseIds() != null) finishExpired(s);
    }

    @Transactional(timeout = 10)
    public void closeClaimedExpiredSession(UUID id, UUID token) {
        AssignmentSession s = lockedStudentSession(id);
        if (sessionRepository.ownsExpiryClaim(id, token) && s.getAllocatedExerciseIds() != null) finishExpired(s);
    }

    /**
     * Deletes a classroom assignment and all its associated data.
     *
     * @param assignmentId The UUID of the assignment.
     * @param teacherEmail The email of the requesting user (must be the owner).
     */
    @Transactional
    public void deleteAssignment(UUID assignmentId, String teacherEmail) {
        ClassroomAssignment assignment = assignmentRepository.findLockedById(assignmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assignment not found."));

        if (!ClassroomPermissions.teaches(assignment.getClassroom(), teacherEmail)) {
            throw new BadRequestException("Unauthorized to delete this assignment.");
        }

        var before = assignmentSettings(assignment);
        assignmentRepository.delete(assignment);
        var after = new HashMap<>(before);
        after.put("active", false);
        auditTrail.success(assignment.getClassroom().getTeacher().getUserId(), "ASSIGNMENT_ARCHIVED", "ASSIGNMENT",
                assignmentId, before, after, null);
    }

    /**
     * Retrieves all completed sessions for a specific assignment for grading purposes.
     *
     * @param assignmentId The UUID of the assignment.
     * @param teacherEmail The email of the teacher requesting the data.
     * @return List of {@link AssignmentSessionResponse} with detailed student answers.
     */
    @Transactional(readOnly = true)
    public List<AssignmentSessionResponse> getSessionsForAssignment(UUID assignmentId, String teacherEmail) {
        ClassroomAssignment assignment = assignmentRepository.findById(assignmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assignment not found."));

        if (!ClassroomPermissions.teaches(assignment.getClassroom(), teacherEmail)) {
            throw new BadRequestException("Unauthorized access to these sessions.");
        }

        return sessionRepository.findAllByAssignment_AssignmentIdOrderByStartedAtDesc(assignmentId)
                .stream()
                .filter(session -> session.getFinishedAt() != null)
                .map(s -> sessionResponse(s, true, false)).toList();
    }

    /**
     * Retrieves a student's own completed sessions for a specific assignment.
     *
     * @param assignmentId The UUID of the assignment.
     * @param email        The email of the requesting student.
     * @return List of {@link AssignmentSessionResponse}.
     */
    @Transactional(readOnly = true)
    public List<AssignmentSessionResponse> getMySessionsForAssignment(UUID assignmentId, String email) {
        User student = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));

        ClassroomAssignment assignment = assignmentRepository.findById(assignmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assignment not found."));
        requireAcceptedMember(assignment, student.getUserId());
        return sessionRepository.findAllByAssignment_AssignmentIdAndUser_UserId(assignmentId, student.getUserId())
                .stream().filter(s -> s.getFinishedAt() != null)
                .map(s -> sessionResponse(s,
                        !s.getAssignment().isTest() || s.getAssignment().isHasFeedback() || s.isGraded(), true))
                .toList();
    }

    /**
     * Do not deserialize or transmit unpublished answers, correctness flags or even an aggregate score.
     */
    private AssignmentSessionResponse sessionResponse(AssignmentSession s, boolean visible, boolean ownResult) {
        List<AssignmentSessionResponse.AnswerDetail> answers = List.of();
        if (visible && s.getRawAnswers() != null) {
            try {
                answers = savedJson.answers(s.getRawAnswers());
            } catch (Exception invalid) {
                log.warn("Saved assignment answers could not be decoded.");
            }
        }
        var timing = this.timing.timingResponse(s);
        boolean gradeSaved = !ownResult && s.getDraftTeacherScore() != null;
        return new AssignmentSessionResponse(s.getSessionId(), s.getUser().getName(), s.getUser().getEmail(),
                s.getStartedAt(), s.getFinishedAt(), visible ? s.getFinalScore() : null,
                !visible ? null : gradeSaved ? s.getDraftTeacherScore() : s.getTeacherScore(),
                !visible ? null : gradeSaved ? s.getDraftTeacherComment() : s.getTeacherComment(), s.isGraded(),
                gradeSaved,
                answers, timing.timeLimitMinutes(), timing.deadline(), s.getDraftRevision(), visible,
                ownResult ? s.getStreakAwardedDay() : null, s.getUser().getUserId(),
                s.getUser().getProfilePictureUrl());
    }

    @Transactional(readOnly = true, timeout = 10)
    public CursorPage<AssignmentSessionResponse> sessionPage(UUID assignmentId, String email, boolean teacher,
            ListQuery query) {
        ClassroomAssignment assignment = assignmentRepository.findById(assignmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assignment not found."));
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));
        if (teacher) {
            if (!ClassroomPermissions.teaches(assignment.getClassroom(), email))
                throw new ForbiddenException("Nincs jogosultságod ezekhez a beadásokhoz.");
        } else requireAcceptedMember(assignment, user.getUserId());
        query.states("ALL", "GRADED", "UNGRADED");
        Map<String, Object> args = new HashMap<>();
        args.put("assignment", assignmentId);
        args.put("owner", user.getUserId());
        args.put("q", query.pattern());
        args.put("state", query.state());
        String visible = teacher ? "true" : "(not :test or :feedback or s.is_graded)";
        args.put("test", assignment.isTest());
        args.put("feedback", assignment.isHasFeedback());
        args.put("minutes", timing.positiveLimit(assignment.getTimeLimitMinutes()));
        args.put("until", assignment.getAvailableUntil() == null ? null : assignment.getAvailableUntil().toString());
        String from = "(select x.*,case when x.timing_initialized then x.effective_time_limit_minutes else cast" +
                "(:minutes as integer) end as page_minutes,case when x.timing_initialized then x" +
                ".effective_available_until else cast(:until as timestamptz) end as page_until from " +
                "assignment_sessions x where x.assignment_id=:assignment) s join users u on u.user_id=s.user_id";
        String streakField = teacher ? "" : ",'streakAwardedDay',s.streak_awarded_day";
        String gradeSaved = teacher ? "s.draft_teacher_score is not null" : "false";
        String fields = """
                jsonb_build_object('sessionId',s.session_id,'studentName',u.name,'studentEmail',u.email,
                    'studentId',u.user_id,'studentPictureUrl',u.profile_picture_url,
                    'startedAt',s.started_at,'finishedAt',s.finished_at,'finalScore',case when %s then s.final_score end,
                    'teacherScore',case when %s then s.draft_teacher_score when %s then s.teacher_score end,
                    'teacherComment',case when %s then s.draft_teacher_comment when %s then s.teacher_comment end,
                    'graded',s.is_graded,'gradeSaved',%s,'answers','[]'::jsonb,'timeLimitMinutes',s.page_minutes,
                    'submissionDeadline',least(s.page_until,s.started_at+s.page_minutes*interval '1 minute'),
                    'gradingRevision',s.draft_revision,'resultsAvailable',%s%s)::text
                """.formatted(visible, gradeSaved, visible, gradeSaved, visible, gradeSaved, visible, streakField);
        return cursorLists.page(from,
                "s.assignment_id=:assignment and s.finished_at is not null" + (teacher ? "" : " and s.user_id=:owner")
                        +
                        " and (lower(u.name) like :q escape '!' or lower(u.email) like :q escape '!') and " +
                        "(:state='ALL' or s.is_graded=(:state='GRADED'))",
                "s.session_id", "s.started_at", "timestamptz", fields, args, query, row -> {
                    var n = objectMapper.readTree(row.payload());
                    return new AssignmentSessionResponse(row.id(), n.path("studentName").asText(),
                            n.path("studentEmail").asText(),
                            Instant.parse(n.path("startedAt").asText()), Instant.parse(n.path("finishedAt").asText()),
                            nullableInt(n, "finalScore"), nullableInt(n, "teacherScore"),
                            n.path("teacherComment").isNull() ? null : n.path("teacherComment").asText(),
                            n.path("graded").asBoolean(), n.path("gradeSaved").asBoolean(), List.of(),
                            nullableInt(n, "timeLimitMinutes"),
                            n.path("submissionDeadline").isNull() ? null :
                                    Instant.parse(n.path("submissionDeadline").asText()),
                            n.path("gradingRevision").asLong(), n.path("resultsAvailable").asBoolean(),
                            n.hasNonNull("streakAwardedDay") ?
                                    java.time.LocalDate.parse(n.path("streakAwardedDay").asText()) : null,
                            UUID.fromString(n.path("studentId").asText()), n.path("studentPictureUrl").asText(null));
                });
    }

    private Integer nullableInt(tools.jackson.databind.JsonNode node, String field) {
        return node.path(field).isNull() ? null : node.path(field).asInt();
    }

    @Transactional(readOnly = true, timeout = 10)
    public AssignmentSessionResponse publishedSession(UUID id, String email) {
        var s = sessionRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Session not found."));
        if (s.getFinishedAt() == null) throw new ResourceNotFoundException("A beadás még nem zárult le.");
        var assignment = s.getAssignment();
        boolean teacher = ClassroomPermissions.teaches(assignment.getClassroom(), email);
        if (!teacher) {
            if (!s.getUser().getEmail().equals(email))
                throw new ForbiddenException("Nincs jogosultságod ehhez a beadáshoz.");
            requireAcceptedMember(assignment, s.getUser().getUserId());
        }
        return sessionResponse(s, teacher || !assignment.isTest() || assignment.isHasFeedback() || s.isGraded(),
                !teacher);
    }

    public record OwnSubmission(UUID sessionId, String classroomName, String assignmentTitle, String finishedAt) {}

    @Transactional(readOnly = true, timeout = 10)
    public CursorPage<OwnSubmission> ownSubmissionHistory(String email, ListQuery query) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("A fiók nem található."));
        query.states("ALL");
        return cursorLists.page(
                "assignment_sessions s join classroom_assignments a on a.assignment_id=s.assignment_id " +
                        "join classrooms c on c.classroom_id=a.classroom_id",
                "s.user_id=:owner and s.finished_at is not null and a.is_active and c.is_active and " +
                        "exists(select 1 from classroom_members m where m.classroom_id=c.classroom_id " +
                        "and m.user_id=s.user_id and m.status='ACCEPTED')",
                "s.session_id", "s.finished_at", "timestamptz",
                "jsonb_build_object('sessionId',s.session_id,'classroomName',c.name," +
                        "'assignmentTitle',a.title,'finishedAt',s.finished_at)::text",
                Map.of("owner", user.getUserId()), query,
                row -> objectMapper.readValue(row.payload(), OwnSubmission.class));
    }

    @Transactional(readOnly = true, timeout = 10)
    public AssignmentSubmissionSummary submissionSummary(UUID id, String email) {
        var assignment = assignmentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Assignment not found."));
        if (!ClassroomPermissions.teaches(assignment.getClassroom(), email))
            throw new ForbiddenException("Nincs jogosultságod ezekhez a beadásokhoz.");
        return reporting.submissionSummary(id);
    }

    /**
     * An answer oracle is available only inside the caller's live, feedback-enabled allocation.
     */
    @Transactional
    public ExerciseCheckResponse checkSessionExercise(UUID sessionId, UUID exerciseId, String email, String answer) {
        com.languageapp.backend.validation.AnswerLimits.requireText(answer);
        requireSessionOwner(sessionId, email);
        AssignmentSession s = lockedSession(sessionId);
        requireStudentSession(s, email);
        if (!s.getAssignment().isHasFeedback())
            throw new ForbiddenException("Ehhez a feladathoz nincs azonnali visszajelzés.");
        var timing = this.timing.timingResponse(s);
        if (s.getFinishedAt() != null || (!s.getAssignment().isAllowLateSubmission()
                && timing.deadline() != null && !clock.instant().isBefore(timing.deadline())))
            throw new com.languageapp.backend.exception.ConflictException("A próbálkozás már lezárult vagy lejárt.");
        if (s.getAllocatedExerciseIds() == null)
            throw new ForbiddenException("A feladat nincs kiosztva ebben a próbálkozásban.");
        Exercise allocated = allocation.sessionExercises(s).stream().filter(e -> e.getExerciseId().equals(exerciseId))
                .findFirst()
                .orElseThrow(() -> new ForbiddenException("A feladat nincs kiosztva ebben a próbálkozásban."));
        return allocated.getAudioUrl() == null &&
                !com.languageapp.backend.validation.WordMatching.TYPE.equals(allocated.getType())
                ? evaluationService.checkSingleExercise(exerciseId, answer)
                : evaluationService.checkExerciseAnswer(allocated, answer);
    }

    /**
     * Saves the teacher's manual evaluation as a private draft.
     *
     * @param sessionId    The UUID of the session being graded.
     * @param request      The {@link TeacherGradeRequest} containing score and optional comments.
     * @param teacherEmail The email of the teacher performing the grading.
     */
    @Transactional
    public long gradeSession(UUID sessionId, TeacherGradeRequest request, String teacherEmail) {
        grading.validateGrade(request);
        // Shared assignment-before-exclusive-session order; read the current revision only after the lock.
        UUID assignmentId = sessionRepository.findOwnedTeachingAssignmentId(sessionId, teacherEmail)
                .orElseThrow(() -> new ForbiddenException("Nincs jogosultságod ezt a beadást értékelni."));
        AssignmentSession session = lockedSession(sessionId, assignmentId);

        if (!ClassroomPermissions.teaches(session.getAssignment().getClassroom(), teacherEmail)) {
            throw new com.languageapp.backend.exception.ForbiddenException(
                    "Nincs jogosultságod ezt a beadást értékelni.");
        }

        var before = gradeState(session);
        long revision = grading.saveGrade(session, request);
        auditTrail.successForSubject(session.getAssignment().getClassroom().getTeacher().getUserId(),
                "ASSIGNMENT_GRADE_SAVED", "ASSIGNMENT_SESSION", sessionId, session.getUser().getUserId(),
                before, gradeState(session),
                request.getScoreChangeReason() == null ? null : request.getScoreChangeReason().name());
        events.notifyAfterCommit(List.of(teacherEmail));
        return revision;
    }

    @Transactional(timeout = 30)
    public int publishGrades(UUID assignmentId, GradePublicationMode mode, String teacherEmail) {
        // Take the assignment lock first, as in submission and individual grading.
        // This keeps the selection stable against concurrent saves, submissions and publication.
        ClassroomAssignment assignment = assignmentRepository.findLockedById(assignmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assignment not found."));
        User teacher = assignment.getClassroom().getTeacher();
        if (!ClassroomPermissions.teaches(assignment.getClassroom(), teacherEmail)) {
            throw new ForbiddenException("Nincs jogosultságod közzétenni ezeket az értékeléseket.");
        }

        var sessions = sessionRepository.findLockedGradesForPublication(
                assignmentId, mode != GradePublicationMode.AUTOMATIC, mode != GradePublicationMode.SAVED);
        List<String> recipients = new ArrayList<>();
        for (AssignmentSession session : sessions) {
            var before = gradeState(session);
            grading.publishGrade(session);
            auditTrail.successForSubject(teacher.getUserId(), "ASSIGNMENT_GRADE_PUBLISHED", "ASSIGNMENT_SESSION",
                    session.getSessionId(), session.getUser().getUserId(), before, gradeState(session), mode.name());
            recipients.add(session.getUser().getEmail());
        }
        if (!sessions.isEmpty()) {
            recipients.add(teacherEmail);
            events.notifyAfterCommit(recipients);
        }
        return sessions.size();
    }

    private Map<String, Object> gradeState(AssignmentSession session) {
        var state = new HashMap<String, Object>();
        state.put("assignmentId", session.getAssignment().getAssignmentId());
        state.put("finishedAt", session.getFinishedAt());
        state.put("finalScore", session.getFinalScore());
        state.put("teacherScore", session.getTeacherScore());
        state.put("draftTeacherScore", session.getDraftTeacherScore());
        state.put("effectiveScore",
                session.getTeacherScore() == null ? session.getFinalScore() : session.getTeacherScore());
        state.put("graded", session.isGraded());
        state.put("revision", session.getDraftRevision());
        return state;
    }

    private Map<String, Object> assignmentSettings(ClassroomAssignment assignment) {
        var state = new HashMap<String, Object>();
        state.put("classroomId", assignment.getClassroom().getClassroomId());
        state.put("active", assignment.isActive());
        state.put("test", assignment.isTest());
        state.put("randomized", assignment.isRandomized());
        state.put("allowRetries", assignment.isAllowRetries());
        state.put("hasFeedback", assignment.isHasFeedback());
        state.put("allowDictionary", assignment.isAllowDictionary());
        state.put("allowLateSubmission", assignment.isAllowLateSubmission());
        state.put("maxAttempts", assignment.getMaxAttempts());
        state.put("availableFrom", assignment.getAvailableFrom());
        state.put("availableUntil", assignment.getAvailableUntil());
        state.put("timeLimitMinutes", assignment.getTimeLimitMinutes());
        state.put("generationMode", assignment.getGenerationMode());
        state.put("questionCount", assignment.getQuestionCount());
        state.put("exerciseIds", assignment.getExercises().stream().map(Exercise::getExerciseId).toList());
        return state;
    }

    /**
     * Helper method to map a ClassroomAssignment entity to its API response DTO.
     */
    private AssignmentResponse mapToResponse(ClassroomAssignment a, String email) {
        boolean isCompleted = false;
        int attemptsUsed = 0;
        boolean hasGradedSession = false;
        UUID ongoingSessionId = null;
        Integer effectiveMinutes = timing.positiveLimit(a.getTimeLimitMinutes());
        Instant effectiveUntil = a.getAvailableUntil();

        if (email != null) {
            Optional<User> userOpt = userRepository.findByEmail(email);
            if (userOpt.isPresent()) {
                List<AssignmentSession> sessions = sessionRepository.findAllByAssignment_AssignmentIdAndUser_UserId(
                        a.getAssignmentId(), userOpt.get().getUserId());
                attemptsUsed = (int) sessions.stream().filter(session -> session.getFinishedAt() != null).count();
                isCompleted = attemptsUsed > 0;
                hasGradedSession = sessions.stream().anyMatch(AssignmentSession::isGraded);
                if (!ClassroomPermissions.teaches(a.getClassroom(), email)) {
                    effectiveMinutes = timing.configuredMinutes(a, userOpt.get().getUserId());
                    effectiveUntil = timing.configuredDeadline(a, userOpt.get().getUserId());
                    Optional<AssignmentSession> ongoing = sessions.stream().filter(s -> s.getFinishedAt() == null)
                            .findFirst();
                    if (ongoing.isPresent()) {
                        ongoingSessionId = ongoing.get().getSessionId();
                        if (ongoing.get().isTimingInitialized()) {
                            effectiveMinutes = ongoing.get().getEffectiveTimeLimitMinutes();
                            effectiveUntil = ongoing.get().getEffectiveAvailableUntil();
                        }
                    }
                }
            }
        }

        return new AssignmentResponse(
                a.getAssignmentId(),
                a.getTitle(),
                a.getDescription(),
                a.isTest(),
                effectiveMinutes,
                a.getAvailableFrom(),
                effectiveUntil,
                a.getExercises().size(),
                a.isRandomized(),
                a.isAllowRetries() && a.isHasFeedback(),
                a.isHasFeedback(),
                a.isAllowDictionary(),
                a.isAllowLateSubmission(),
                isCompleted,
                a.getMaxAttempts(),
                attemptsUsed,
                hasGradedSession,
                ongoingSessionId
        );
    }

    @Transactional(readOnly = true)
    public AssignmentResponse getAssignmentDetails(UUID id, String email) {
        ClassroomAssignment a = assignmentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Assignment not found."));
        if (!ClassroomPermissions.teaches(a.getClassroom(), email)) {
            User user = userRepository.findByEmail(email)
                    .orElseThrow(() -> new ResourceNotFoundException("User not found."));
            ClassroomPermissions.requireStudent(user);
            requireAcceptedMember(a, user.getUserId());
        }
        return mapToResponse(a, email);
    }

    @Transactional(readOnly = true)
    public List<AssignmentAccommodationResponse> getAccommodations(UUID id, String email) {
        ClassroomAssignment a = assignmentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Assignment not found."));
        requireOwner(a, email);
        return classroomMemberRepository.findAllByClassroom_ClassroomIdAndStatus(a.getClassroom().getClassroomId(),
                        MembershipStatus.ACCEPTED)
                .stream().map(m -> timing.accommodationResponse(a, m.getUser())).toList();
    }

    /**
     * Only extends active snapshots. Finished attempts are deliberately never rewritten.
     */
    @Transactional
    public void updateAccommodation(UUID id, UUID userId, AssignmentAccommodationRequest request, String email) {
        ClassroomAssignment a = assignmentRepository.findLockedById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Assignment not found."));
        requireOwner(a, email);
        ClassroomMember member = requireAcceptedMember(a, userId);
        timing.validateAccommodation(a, request);
        Integer minutes = timing.effectiveMinutes(a, request.getExtraMinutes(), request.isUnlimited());
        Instant until = request.getAvailableUntilOverride() != null ? request.getAvailableUntilOverride() :
                a.getAvailableUntil();
        List<AssignmentSession> ongoing = sessionRepository.findAllByAssignment_AssignmentIdAndUser_UserId(id, userId)
                .stream().filter(s -> s.getFinishedAt() == null).toList();
        for (AssignmentSession s : ongoing) {
            timing.initializeTiming(s);
            if (timing.shorter(s.getEffectiveTimeLimitMinutes(), minutes) ||
                    timing.earlier(s.getEffectiveAvailableUntil(), until)) {
                throw new BadRequestException("Elkezdett próbálkozás időkerete és határideje csak hosszabbítható.");
            }
        }
        AssignmentAccommodation ac = accommodationRepository.findByAssignment_AssignmentIdAndUser_UserId(id, userId)
                .orElseGet(AssignmentAccommodation::new);
        var before = ac.getId() == null ? null : accommodationState(ac);
        ac.setAssignment(a);
        ac.setUser(member.getUser());
        ac.setExtraMinutes(request.getExtraMinutes());
        ac.setUnlimited(request.isUnlimited());
        ac.setAvailableUntilOverride(request.getAvailableUntilOverride());
        accommodationRepository.save(ac);
        recordAccommodation(a.getClassroom().getTeacher().getUserId(), ac, before);
        ongoing.forEach(s -> {
            s.setEffectiveTimeLimitMinutes(minutes);
            s.setEffectiveAvailableUntil(until);
        });
        events.notifyAfterCommit(List.of(member.getUser().getEmail()));
    }

    private void recordAccommodation(UUID teacherId, AssignmentAccommodation accommodation,
            Map<String, Object> before) {
        auditTrail.successForSubject(teacherId, "ASSIGNMENT_TIMING_CHANGED", "ASSIGNMENT_ACCOMMODATION",
                accommodation.getId(), accommodation.getUser().getUserId(), before, accommodationState(accommodation),
                null);
    }

    private Map<String, Object> accommodationState(AssignmentAccommodation accommodation) {
        var state = new HashMap<String, Object>();
        state.put("assignmentId", accommodation.getAssignment().getAssignmentId());
        state.put("extraMinutes", accommodation.getExtraMinutes());
        state.put("unlimited", accommodation.isUnlimited());
        state.put("availableUntilOverride", accommodation.getAvailableUntilOverride());
        return state;
    }

    @Transactional(readOnly = true)
    public AssignmentTimingResponse getSessionTiming(UUID id, String email) {
        AssignmentSession s = sessionRepository.findVisibleById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Session not found."));
        boolean student = s.getUser().getEmail().equals(email);
        if (student) ClassroomPermissions.requireStudent(s.getUser());
        if (!student && !ClassroomPermissions.teaches(s.getAssignment().getClassroom(), email)) {
            throw new BadRequestException("Nincs jogosultságod ehhez a próbálkozáshoz.");
        }
        return timing.timingResponse(s, student);
    }

    private void requireOwner(ClassroomAssignment a, String email) {
        if (!ClassroomPermissions.teaches(a.getClassroom(), email))
            throw new BadRequestException("Csak az osztály tanára módosíthatja az időbeállításokat.");
    }

    private ClassroomMember requireAcceptedMember(ClassroomAssignment a, UUID id) {
        return classroomMemberRepository.findByClassroom_ClassroomIdAndUser_UserId(a.getClassroom().getClassroomId(),
                        id)
                .filter(m -> m.getStatus() == MembershipStatus.ACCEPTED)
                .orElseThrow(() -> new BadRequestException("Access denied: A tanuló nem elfogadott osztálytag."));
    }

    /**
     * Generates aggregated statistics for a classroom dashboard.
     *
     * @param classroomId The UUID of the target classroom.
     * @return {@link ClassroomStatisticsResponse} containing class averages and individual student progress.
     */
    @Transactional(readOnly = true)
    public ClassroomStatisticsResponse getClassroomStatistics(UUID classroomId, String email) {
        Classroom classroom = findClassroom(classroomId);
        if (!ClassroomPermissions.teaches(classroom, email)) {
            throw new ForbiddenException("Csak az osztályterem tanára láthatja a teljes statisztikát.");
        }
        return reporting.statistics(classroomId, false);
    }

    /**
     * Retrieves specific classroom statistics tailored for a single student's perspective.
     *
     * @param classroomId The UUID of the target classroom.
     * @param email       The email of the requesting student.
     * @return Published progress counters and average comparisons, without other students' details.
     */
    @Transactional(readOnly = true)
    public StudentClassroomStatisticsResponse getStudentClassroomStats(UUID classroomId, String email) {
        requireClassroomAccess(classroomId, email);
        ClassroomStatisticsResponse allStats = reporting.statistics(classroomId, true);

        ClassroomStatisticsResponse.StudentProgressDTO myProgress = allStats.getStudentProgress().stream()
                .filter(p -> p.getStudentEmail().equals(email))
                .findFirst()
                .orElse(null);

        int completedCount = myProgress != null ? myProgress.getCompletedCount() : 0;
        double myAvg = myProgress != null ? myProgress.getAverageScore() : 0.0;

        return new StudentClassroomStatisticsResponse(completedCount, allStats.getTotalAssignments(), myAvg,
                allStats.getClassAverage(), remainingAssignments.count(classroomId, email, clock.instant()));
    }

    private Classroom findClassroom(UUID classroomId) {
        return classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResourceNotFoundException("Classroom not found."));
    }

    /**
     * Authentication alone is insufficient: the caller must own or belong to this classroom.
     */
    private void requireClassroomAccess(UUID classroomId, String email) {
        Classroom classroom = findClassroom(classroomId);
        if (ClassroomPermissions.teaches(classroom, email)) return;
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));
        ClassroomPermissions.requireStudent(user);
        boolean accepted = classroomMemberRepository.findByClassroom_ClassroomIdAndUser_UserId(classroomId,
                        user.getUserId())
                .filter(member -> member.getStatus() == MembershipStatus.ACCEPTED).isPresent();
        if (!accepted) throw new ForbiddenException("Nincs jogosultságod az osztályterem adatainak megtekintéséhez.");
    }

    /**
     * Generates advanced analytics for a classroom, including a performance heatmap
     * matrix and an item analysis of the most frequently failed questions.
     *
     * @param classroomId  The UUID of the target classroom.
     * @param teacherEmail The email of the teacher requesting the analytics.
     * @return {@link ClassroomAnalyticsResponse} containing the heatmap and mistake data.
     */
    @Transactional(readOnly = true)
    public ClassroomAnalyticsResponse getClassroomAnalytics(UUID classroomId, String teacherEmail) {
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResourceNotFoundException("Classroom not found."));

        if (!ClassroomPermissions.teaches(classroom, teacherEmail)) {
            throw new BadRequestException("Unauthorized to view detailed analytics.");
        }

        return reporting.analytics(classroomId);
    }
}
