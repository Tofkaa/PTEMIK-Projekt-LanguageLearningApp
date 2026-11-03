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
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.languageapp.backend.dto.request.ExerciseSubmission;
import com.languageapp.backend.enums.MembershipStatus;
import java.time.Instant;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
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
    private final ClassroomAssignmentRepository assignmentRepository;
    private final ClassroomRepository classroomRepository;
    private final ExerciseRepository exerciseRepository;
    private final UserRepository userRepository;
    private final ClassroomMemberRepository classroomMemberRepository;
    private final AssignmentSessionRepository sessionRepository;
    private final CursorLists cursorLists;
    private final org.springframework.jdbc.core.JdbcTemplate listJdbc;
    private final tools.jackson.databind.ObjectMapper listJson;
    private final AssignmentAccommodationRepository accommodationRepository;
    private final EvaluationService evaluationService;
    private final StreakService streakService;
    private final Clock clock;

    private final SseService sseService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** Capture scalar recipients before leaving the transaction; never notify for a rolled-back write. */
    private void notifyAfterCommit(List<String> recipients) {
        List<String> unique = recipients.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (unique.isEmpty()) return;
        Runnable notify = () -> {
            for (String recipient : unique) {
                try { sseService.sendPing(recipient); }
                catch (RuntimeException failure) { log.warn("Committed assignment notification could not be delivered."); }
            }
        };
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { notify.run(); }
                    });
        } else notify.run();
    }

    /**
     * Creates a new classroom assignment.
     * Supports standard fixed exercise lists and dynamic "RANDOM_SUBSET" generation for anti-cheat purposes.
     *
     * @param classroomId  The UUID of the classroom where the assignment is created.
     * @param request      The DTO containing scheduling rules, test constraints, and exercise configurations.
     * @param teacherEmail The email of the user attempting to create the assignment (must be the classroom owner).
     * @throws ResourceNotFoundException if the target classroom is not found.
     * @throws BadRequestException if the user is unauthorized or no exercises are selected.
     */
    @Transactional
    public void createAssignment(UUID classroomId, AssignmentCreateRequest request, String teacherEmail) {
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResourceNotFoundException("Classroom not found."));

        if (!classroom.getTeacher().getEmail().equals(teacherEmail)) {
            throw new BadRequestException("Unauthorized to create assignments in this classroom.");
        }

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
        assignment.setGenerationMode(request.getGenerationMode() != null ? request.getGenerationMode() : "FIXED");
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
                validateAccommodation(assignment, initial);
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

        notifyAfterCommit(classroomMemberRepository.findAllByClassroom_ClassroomIdAndStatus(classroomId, MembershipStatus.ACCEPTED)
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
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));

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
        List<AssignmentSession> userSessions = sessionRepository.findLockedStudentAttempts(assignmentId, user.getUserId());

        Optional<AssignmentSession> ongoingSession = userSessions.stream()
                .filter(s -> s.getFinishedAt() == null)
                .findFirst();

        AssignmentSession session;
        if (ongoingSession.isPresent()) {
            session = ongoingSession.get();
            log.info("assignment.resumed");
        } else {
            Instant availableUntil = configuredDeadline(assignment, user.getUserId());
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
            initializeTiming(session);
            session = sessionRepository.save(session);
            log.info("assignment.started");
        }

        initializeTiming(session);

        List<Exercise> exercises = sessionExercises(session);

        return new AssignmentStartResponse(
                session.getSessionId(),
                session.getStartedAt(),
                session.getEffectiveTimeLimitMinutes(),
                assignment.isAllowRetries() && assignment.isHasFeedback(),
                assignment.isHasFeedback(),
                StudentExerciseView.exercises(exercises,!assignment.isHasFeedback()),
                assignment.getClassroom().getClassroomId(),
                timingResponse(session), assignment.getClassroom().getCourse().getCourseId(), assignment.getClassroom().getCourse().getLanguageCode()
        );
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
    public void submitAssignment(UUID sessionId, AssignmentSubmitRequest request, String email) {
        AssignmentSession session = lockedSession(sessionId);

        if (!session.getUser().getEmail().equals(email)) {
            throw new BadRequestException("Unauthorized access to session.");
        }

        // A lost HTTP response may cause a deliberate retry. Never evaluate twice.
        if (session.getFinishedAt() != null) return;
        requireAcceptedMember(session.getAssignment(), session.getUser().getUserId());
        initializeTiming(session);
        sessionExercises(session);
        if (finishExpired(session)) return;
        checkRevision(session, request.getRevision());
        finishSession(session, request.getAnswers(), clock.instant());
    }

    private void finishSession(AssignmentSession session, List<ExerciseSubmission> submitted, Instant finishedAt) {
        List<Exercise> assignmentExercises = sessionExercises(session);
        List<MistakeDTO> mistakes = new ArrayList<>();
        List<ExerciseSubmission> rawAnswers = submitted != null ? submitted : List.of();
        validateAnswers(assignmentExercises, rawAnswers);

        LessonSubmitRequest dummyRequest = new LessonSubmitRequest();
        dummyRequest.setAnswers(rawAnswers);
        dummyRequest.setTimeTakenSeconds(0);

        EvaluationService.EvaluationDetails details = evaluationService.calculateEvaluationDetails(
                assignmentExercises,
                dummyRequest,
                mistakes
        );

        // Dinamikus feladatszámítás
        int totalExercises = assignmentExercises.size();

        int correctCount = details.getCorrectCount();
        int finalScore = totalExercises == 0 ? 0 : (int) Math.round(((double) correctCount / totalExercises) * 100);

        session.setFinishedAt(finishedAt);
        session.setFinalScore(finalScore);

        List<AssignmentSessionResponse.AnswerDetail> detailedAnswers = new ArrayList<>();

        // Hogy a tanár lássa a hiányzó kérdéseket is, végigmegyünk a kiosztott feladatokon
        List<Exercise> targetExercises = assignmentExercises;

        for (Exercise ex : targetExercises) {
            ExerciseSubmission studentSub = rawAnswers.stream()
                    .filter(sub -> sub.getExerciseId().equals(ex.getExerciseId()))
                    .findFirst()
                    .orElse(null);

            String questionText = "Ismeretlen kérdés";
            if (ex.getContent() != null) {
                if (ex.getContent().containsKey("question")) {
                    questionText = ex.getContent().get("question").toString();
                } else {
                    questionText = ex.getType();
                }
            }

            boolean isCorrect = false;
            boolean isRetried = false;
            String studentAnswerText = "Nincs válasz (Időtúllépés)";

            if (studentSub != null) {
                isRetried = studentSub.isRetried();
                studentAnswerText = studentSub.getAnswer() != null ? studentSub.getAnswer().toString() : "Nincs válasz";

                isCorrect = true;
                for (MistakeDTO m : mistakes) {
                    if (m.getExerciseId() != null && m.getExerciseId().equals(ex.getExerciseId())) {
                        isCorrect = false;
                        break;
                    }
                }
            }

            String serverCorrectAnswer = null;
            if (ex.getCorrectAnswer() != null) {
                java.util.Map<String, Object> ca = ex.getCorrectAnswer();
                if (ca.containsKey("answer")) {
                    serverCorrectAnswer = ca.get("answer").toString();
                } else if (ca.containsKey("translation")) {
                    serverCorrectAnswer = ca.get("translation").toString();
                } else if (ca.containsKey("text")) {
                    serverCorrectAnswer = ca.get("text").toString();
                } else {
                    serverCorrectAnswer = ca.values().iterator().next().toString();
                }
            }

            detailedAnswers.add(new AssignmentSessionResponse.AnswerDetail(
                    questionText,
                    studentAnswerText,
                    isCorrect,
                    isRetried,
                    ex,
                    serverCorrectAnswer
            ));
        }

        try {
            session.setRawAnswers(objectMapper.writeValueAsString(detailedAnswers));
        } catch (Exception e) {
            throw new IllegalStateException("A válaszok mentése nem sikerült.", e);
        }

        sessionRepository.save(session);
        notifyAfterCommit(List.of(session.getAssignment().getClassroom().getTeacher().getEmail()));

        streakService.updateActivity(session.getUser());

        log.info("assignment.submitted");
    }

    /** Lock order: shared assignment metadata, then this session exclusively; no other student is excluded. */
    private AssignmentSession lockedSession(UUID id) {
        UUID assignmentId = sessionRepository.findAssignmentId(id)
                .orElseThrow(() -> new ResourceNotFoundException("Session not found."));
        assignmentRepository.findForStudentWork(assignmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Assignment not found."));
        return sessionRepository.findLockedById(id).orElseThrow(() -> new ResourceNotFoundException("Session not found."));
    }

    private void requireStudentSession(AssignmentSession s, String email) {
        if (!s.getUser().getEmail().equals(email)) throw new BadRequestException("Nincs jogosultságod ehhez a próbálkozáshoz.");
        requireAcceptedMember(s.getAssignment(), s.getUser().getUserId());
    }

    /** Persist allocation once. Reloading can never re-roll the subset or its order. */
    private List<Exercise> sessionExercises(AssignmentSession s) {
        List<Exercise> pool = s.getAssignment().getExercises();
        if (s.getAllocatedExerciseIds() == null) {
            List<Exercise> chosen = new ArrayList<>(pool);
            if (s.getAssignment().isRandomized() || "RANDOM_SUBSET".equals(s.getAssignment().getGenerationMode())) java.util.Collections.shuffle(chosen);
            Integer count = s.getAssignment().getQuestionCount();
            if ("RANDOM_SUBSET".equals(s.getAssignment().getGenerationMode()) && count != null && count > 0)
                chosen = new ArrayList<>(chosen.subList(0, Math.min(count, chosen.size())));
            s.setAllocatedExerciseIds(json(chosen.stream().map(Exercise::getExerciseId).toList()));
            return chosen;
        }
        try {
            List<UUID> ids = objectMapper.readValue(s.getAllocatedExerciseIds(), new TypeReference<List<UUID>>() {});
            return ids.stream().map(id -> pool.stream().filter(e -> id.equals(e.getExerciseId())).findFirst()
                    .orElseThrow(() -> new BadRequestException("A kiosztott feladat megváltozott. Kérj segítséget a tanártól."))).toList();
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException("Invalid exercise allocation", e); }
    }

    private String json(Object value) {
        try { return objectMapper.writeValueAsString(value); }
        catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException("A mentés nem sikerült.", e); }
    }

    private AssignmentDraftRequest draft(AssignmentSession s) {
        if (s.getDraftState() == null) return null;
        try { return objectMapper.readValue(s.getDraftState(), AssignmentDraftRequest.class); }
        catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException("Invalid saved draft", e); }
    }

    private void checkRevision(AssignmentSession s, Long revision) {
        if (revision == null || revision != s.getDraftRevision()) throw new com.languageapp.backend.exception.ConflictException(
                "A próbálkozás egy másik ablakban megváltozott. Töltsd újra a szerveren mentett állapotot; az itteni nem mentett módosítások nem írják felül azt.");
    }

    private void validateAnswers(List<Exercise> exercises, List<ExerciseSubmission> answers) {
        com.languageapp.backend.validation.AnswerLimits.requireSubmissions(answers,
                com.languageapp.backend.validation.AnswerLimits.MAX_ASSIGNMENT_SUBMISSIONS);
        var allowed = exercises.stream().map(Exercise::getExerciseId).collect(java.util.stream.Collectors.toSet());
        var seen = new java.util.HashSet<UUID>();
        for (ExerciseSubmission a : answers) {
            if (a == null || !allowed.contains(a.getExerciseId()) || !seen.add(a.getExerciseId()) || a.getAnswer() == null
                    || a.getAnswer().toString().length() > 10000) throw new BadRequestException("Érvénytelen vagy ismételt feladatválasz.");
        }
    }

    @Transactional
    public AssignmentRecoveryResponse recoverSession(UUID id, String email) {
        AssignmentSession s = lockedSession(id);
        requireStudentSession(s, email);
        if (s.getFinishedAt() == null) initializeTiming(s);
        List<Exercise> exercises = s.getFinishedAt() != null && s.getAllocatedExerciseIds() == null
                ? List.of() : sessionExercises(s);
        finishExpired(s);
        var a = s.getAssignment();
        return new AssignmentRecoveryResponse(new AssignmentStartResponse(id, s.getStartedAt(), s.getEffectiveTimeLimitMinutes(),
                a.isAllowRetries() && a.isHasFeedback(), a.isHasFeedback(), StudentExerciseView.exercises(exercises,!a.isHasFeedback()), a.getClassroom().getClassroomId(), timingResponse(s), a.getClassroom().getCourse().getCourseId(), a.getClassroom().getCourse().getLanguageCode()),
                mapToResponse(a, email), draft(s), s.getDraftRevision(), s.getDraftSavedAt());
    }

    @Transactional
    public AssignmentDraftResponse saveDraft(UUID id, AssignmentDraftRequest request, String email) {
        AssignmentSession s = lockedSession(id);
        requireStudentSession(s, email);
        initializeTiming(s);
        List<Exercise> exercises = sessionExercises(s);
        if (s.getFinishedAt() != null || finishExpired(s)) return new AssignmentDraftResponse(s.getDraftRevision(), s.getDraftSavedAt(), timingResponse(s));
        checkRevision(s, request.getRevision());
        validateAnswers(exercises, request.getAnswers());
        List<UUID> base = exercises.stream().map(Exercise::getExerciseId).toList();
        var queue = request.getQueue();
        if (queue == null || queue.size() < base.size() || queue.size() > base.size() * 2
                || !queue.subList(0, base.size()).equals(base) || queue.stream().anyMatch(idValue -> !base.contains(idValue))
                || (!(s.getAssignment().isAllowRetries() && s.getAssignment().isHasFeedback()) && queue.size() != base.size())
                || queue.stream().anyMatch(idValue -> java.util.Collections.frequency(queue, idValue) > 2)
                || request.getCurrentIndex() < 0 || request.getCurrentIndex() >= queue.size()
                || request.getCurrentAnswer() == null || request.getCurrentAnswer().length() > 10000)
            throw new BadRequestException("Érvénytelen folytatási állapot.");
        String savedState = json(request);
        Instant acceptedAt = clock.instant();
        if (finishExpired(s, acceptedAt)) return new AssignmentDraftResponse(s.getDraftRevision(), s.getDraftSavedAt(), timingResponse(s));
        s.setDraftState(savedState);
        s.setDraftRevision(s.getDraftRevision() + 1);
        s.setDraftSavedAt(acceptedAt);
        return new AssignmentDraftResponse(s.getDraftRevision(), s.getDraftSavedAt(), timingResponse(s));
    }

    /** Reject late edits, but close using the last snapshot accepted before the deadline. */
    private boolean finishExpired(AssignmentSession s) {
        return finishExpired(s, clock.instant());
    }

    private boolean finishExpired(AssignmentSession s, Instant now) {
        if (s.getFinishedAt() != null) return true;
        Instant end = timingResponse(s).deadline();
        if (s.getAssignment().isAllowLateSubmission() || end == null || now.isBefore(end)) return false;
        AssignmentDraftRequest saved = draft(s);
        List<ExerciseSubmission> answers = saved == null ? new ArrayList<>() : new ArrayList<>(saved.getAnswers());
        if (saved != null && !saved.isReviewing() && !saved.getCurrentAnswer().isBlank()) {
            UUID current = saved.getQueue().get(saved.getCurrentIndex());
            boolean retried = answers.stream().anyMatch(a -> a.getExerciseId().equals(current));
            answers.removeIf(a -> a.getExerciseId().equals(current));
            ExerciseSubmission answer = new ExerciseSubmission();
            answer.setExerciseId(current); answer.setAnswer(saved.getCurrentAnswer()); answer.setRetried(retried);
            answers.add(answer);
        }
        finishSession(s, answers, end);
        return true;
    }

    @Transactional
    public void closeExpiredSession(UUID id) {
        AssignmentSession s = lockedSession(id);
        if (s.getAllocatedExerciseIds() != null) finishExpired(s);
    }

    @Transactional(timeout=10)
    public void closeClaimedExpiredSession(UUID id, UUID token) {
        // Keep the established assignment -> session lock order, then fence stale workers.
        AssignmentSession s = lockedSession(id);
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

        if (!assignment.getClassroom().getTeacher().getEmail().equals(teacherEmail)) {
            throw new BadRequestException("Unauthorized to delete this assignment.");
        }

        assignmentRepository.delete(assignment);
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

        if (!assignment.getClassroom().getTeacher().getEmail().equals(teacherEmail)) {
            throw new BadRequestException("Unauthorized access to these sessions.");
        }

        return sessionRepository.findAllByAssignment_AssignmentIdOrderByStartedAtDesc(assignmentId)
                .stream()
                .filter(session -> session.getFinishedAt() != null)
                .map(s -> sessionResponse(s, true)).toList();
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
                .map(s -> sessionResponse(s, !s.getAssignment().isTest() || s.getAssignment().isHasFeedback() || s.isGraded()))
                .toList();
    }

    /** Do not deserialize or transmit unpublished answers, correctness flags or even an aggregate score. */
    private AssignmentSessionResponse sessionResponse(AssignmentSession s, boolean visible) {
        List<AssignmentSessionResponse.AnswerDetail> answers = List.of();
        if (visible && s.getRawAnswers() != null) {
            try { answers = objectMapper.readValue(s.getRawAnswers(), new TypeReference<List<AssignmentSessionResponse.AnswerDetail>>() {}); }
            catch (Exception invalid) { log.warn("Saved assignment answers could not be decoded."); }
        }
        var timing = timingResponse(s);
        return new AssignmentSessionResponse(s.getSessionId(), s.getUser().getName(), s.getUser().getEmail(),
                s.getStartedAt(), s.getFinishedAt(), visible ? s.getFinalScore() : null,
                visible ? s.getTeacherScore() : null, visible ? s.getTeacherComment() : null, s.isGraded(),
                answers, timing.timeLimitMinutes(), timing.deadline(), s.getDraftRevision(), visible);
    }

    @Transactional(readOnly=true, timeout=10)
    public CursorPage<AssignmentSessionResponse> sessionPage(UUID assignmentId,String email,boolean teacher,ListQuery query) {
        ClassroomAssignment assignment=assignmentRepository.findById(assignmentId)
                .orElseThrow(()->new ResourceNotFoundException("Assignment not found."));
        User user=userRepository.findByEmail(email).orElseThrow(()->new ResourceNotFoundException("User not found."));
        if (teacher) {
            if (!assignment.getClassroom().getTeacher().getEmail().equals(email)) throw new ForbiddenException("Nincs jogosultságod ezekhez a beadásokhoz.");
        } else requireAcceptedMember(assignment,user.getUserId());
        query.states("ALL","GRADED","UNGRADED");
        Map<String,Object> args=new HashMap<>(); args.put("assignment",assignmentId);args.put("owner",user.getUserId());args.put("q",query.pattern());args.put("state",query.state());
        String visible=teacher?"true":"(not :test or :feedback or s.is_graded)";
        args.put("test",assignment.isTest());args.put("feedback",assignment.isHasFeedback());
        args.put("minutes",positiveLimit(assignment.getTimeLimitMinutes()));args.put("until",assignment.getAvailableUntil()==null?null:assignment.getAvailableUntil().toString());
        String from="(select x.*,case when x.timing_initialized then x.effective_time_limit_minutes else cast(:minutes as integer) end as page_minutes,case when x.timing_initialized then x.effective_available_until else cast(:until as timestamptz) end as page_until from assignment_sessions x where x.assignment_id=:assignment) s join users u on u.user_id=s.user_id";
        String fields="jsonb_build_object('sessionId',s.session_id,'studentName',u.name,'studentEmail',u.email,'startedAt',s.started_at,'finishedAt',s.finished_at,'finalScore',case when "+visible+" then s.final_score end,'teacherScore',case when "+visible+" then s.teacher_score end,'teacherComment',case when "+visible+" then s.teacher_comment end,'graded',s.is_graded,'answers','[]'::jsonb,'timeLimitMinutes',s.page_minutes,'submissionDeadline',least(s.page_until,s.started_at+s.page_minutes*interval '1 minute'),'gradingRevision',s.draft_revision,'resultsAvailable',"+visible+")::text";
        return cursorLists.page(from,
                "s.assignment_id=:assignment and s.finished_at is not null" + (teacher?"":" and s.user_id=:owner")
                        +" and (lower(u.name) like :q escape '!' or lower(u.email) like :q escape '!') and (:state='ALL' or s.is_graded=(:state='GRADED'))",
                "s.session_id","s.started_at","timestamptz",fields,args,query,row->{
                    var n=listJson.readTree(row.payload());
                    return new AssignmentSessionResponse(row.id(),n.path("studentName").asText(),n.path("studentEmail").asText(),
                            Instant.parse(n.path("startedAt").asText()),Instant.parse(n.path("finishedAt").asText()),
                            nullableInt(n,"finalScore"),nullableInt(n,"teacherScore"),n.path("teacherComment").isNull()?null:n.path("teacherComment").asText(),
                            n.path("graded").asBoolean(),List.of(),nullableInt(n,"timeLimitMinutes"),
                            n.path("submissionDeadline").isNull()?null:Instant.parse(n.path("submissionDeadline").asText()),n.path("gradingRevision").asLong(),n.path("resultsAvailable").asBoolean());
                });
    }
    private Integer nullableInt(tools.jackson.databind.JsonNode node,String field) { return node.path(field).isNull()?null:node.path(field).asInt(); }

    @Transactional(readOnly=true, timeout=10)
    public AssignmentSessionResponse publishedSession(UUID id,String email) {
        var s=sessionRepository.findById(id).orElseThrow(()->new ResourceNotFoundException("Session not found."));
        if (s.getFinishedAt()==null) throw new ResourceNotFoundException("A beadás még nem zárult le.");
        var assignment=s.getAssignment();
        boolean teacher=assignment.getClassroom().getTeacher().getEmail().equals(email);
        if (!teacher) {
            if (!s.getUser().getEmail().equals(email)) throw new ForbiddenException("Nincs jogosultságod ehhez a beadáshoz.");
            requireAcceptedMember(assignment,s.getUser().getUserId());
        }
        return sessionResponse(s,teacher || !assignment.isTest() || assignment.isHasFeedback() || s.isGraded());
    }

    @Transactional(readOnly=true, timeout=10)
    public Map<String,Object> submissionSummary(UUID id,String email) {
        var assignment=assignmentRepository.findById(id).orElseThrow(()->new ResourceNotFoundException("Assignment not found."));
        if (!assignment.getClassroom().getTeacher().getEmail().equals(email)) throw new ForbiddenException("Nincs jogosultságod ezekhez a beadásokhoz.");
        var summary=listJdbc.queryForMap("select count(*) as total, coalesce(round(avg(coalesce(teacher_score,final_score))),0) as average, count(*) filter(where is_graded) as published from assignment_sessions where assignment_id=? and finished_at is not null",id);
        var hardest=listJdbc.queryForList("select answer->>'question' as question,count(*) as count from assignment_sessions s cross join lateral jsonb_array_elements(coalesce(nullif(s.raw_answers,''),'[]')::jsonb) answer where s.assignment_id=? and s.finished_at is not null and answer->>'correct'='false' group by answer->>'question' order by count(*) desc,answer->>'question' asc limit 1",id);
        summary.put("hardest",hardest.isEmpty()?null:hardest.getFirst());
        return summary;
    }

    /** An answer oracle is available only inside the caller's live, feedback-enabled allocation. */
    @Transactional
    public ExerciseCheckResponse checkSessionExercise(UUID sessionId, UUID exerciseId, String email, String answer) {
        com.languageapp.backend.validation.AnswerLimits.requireText(answer);
        AssignmentSession s = lockedSession(sessionId);
        requireStudentSession(s, email);
        if (!s.getAssignment().isHasFeedback())
            throw new ForbiddenException("Ehhez a feladathoz nincs azonnali visszajelzés.");
        var timing = timingResponse(s);
        if (s.getFinishedAt() != null || (!s.getAssignment().isAllowLateSubmission()
                && timing.deadline() != null && !clock.instant().isBefore(timing.deadline())))
            throw new com.languageapp.backend.exception.ConflictException("A próbálkozás már lezárult vagy lejárt.");
        if (s.getAllocatedExerciseIds() == null || sessionExercises(s).stream().noneMatch(e -> e.getExerciseId().equals(exerciseId)))
            throw new ForbiddenException("A feladat nincs kiosztva ebben a próbálkozásban.");
        return evaluationService.checkSingleExercise(exerciseId, answer);
    }

    /**
     * Saves the teacher's manual evaluation for a specific session and marks it as graded.
     *
     * @param sessionId    The UUID of the session being graded.
     * @param request      The {@link TeacherGradeRequest} containing score and optional comments.
     * @param teacherEmail The email of the teacher performing the grading.
     */
    @Transactional
    public long gradeSession(UUID sessionId, TeacherGradeRequest request, String teacherEmail) {
        if (request.getTeacherScore() == null || request.getTeacherScore() < 0 || request.getTeacherScore() > 100
                || request.getRevision() == null || request.getRevision() < 0
                || request.getTeacherComment() != null && request.getTeacherComment().length() > 4000)
            throw new BadRequestException("A pontszám 0 és 100 közötti egész szám, a megjegyzés legfeljebb 4000 karakter, és érvényes mentési verzió szükséges.");
        // Shared assignment-before-exclusive-session order; read the current revision only after the lock.
        AssignmentSession session = lockedSession(sessionId);

        if (!session.getAssignment().getClassroom().getTeacher().getEmail().equals(teacherEmail)) {
            throw new com.languageapp.backend.exception.ForbiddenException("Nincs jogosultságod ezt a beadást értékelni.");
        }

        if (session.getFinishedAt() == null) throw new com.languageapp.backend.exception.ConflictException("Folyamatban lévő próbálkozás még nem értékelhető.");
        if (session.getDraftRevision() != request.getRevision()) throw new com.languageapp.backend.exception.ConflictException(
                "Az értékelés közben megváltozott. Töltsd be a legfrissebb értékelést, és vesd össze a saját módosításaiddal.");

        session.setTeacherScore(request.getTeacherScore());
        session.setTeacherComment(request.getTeacherComment());
        session.setGraded(true);
        session.setDraftRevision(session.getDraftRevision() + 1);

        sessionRepository.save(session);
        notifyAfterCommit(List.of(session.getUser().getEmail()));

        log.info("assignment.published");
        return session.getDraftRevision();
    }

    /**
     * Helper method to map a ClassroomAssignment entity to its API response DTO.
     */
    private AssignmentResponse mapToResponse(ClassroomAssignment a, String email) {
        boolean isCompleted = false;
        int attemptsUsed = 0;
        boolean hasGradedSession = false;
        UUID ongoingSessionId = null;
        Integer effectiveMinutes = positiveLimit(a.getTimeLimitMinutes());
        Instant effectiveUntil = a.getAvailableUntil();

        if (email != null) {
            Optional<User> userOpt = userRepository.findByEmail(email);
            if (userOpt.isPresent()) {
                List<AssignmentSession> sessions = sessionRepository.findAllByAssignment_AssignmentIdAndUser_UserId(a.getAssignmentId(), userOpt.get().getUserId());
                attemptsUsed = (int) sessions.stream().filter(session -> session.getFinishedAt() != null).count();
                isCompleted = attemptsUsed > 0;
                hasGradedSession = sessions.stream().anyMatch(AssignmentSession::isGraded);
                if (!a.getClassroom().getTeacher().getEmail().equals(email)) {
                    effectiveMinutes = configuredMinutes(a, userOpt.get().getUserId());
                    effectiveUntil = configuredDeadline(a, userOpt.get().getUserId());
                    Optional<AssignmentSession> ongoing = sessions.stream().filter(s -> s.getFinishedAt() == null).findFirst();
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
        ClassroomAssignment a = assignmentRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Assignment not found."));
        if (!a.getClassroom().getTeacher().getEmail().equals(email)) {
            User user = userRepository.findByEmail(email).orElseThrow(() -> new ResourceNotFoundException("User not found."));
            requireAcceptedMember(a, user.getUserId());
        }
        return mapToResponse(a, email);
    }

    @Transactional(readOnly = true)
    public List<AssignmentAccommodationResponse> getAccommodations(UUID id, String email) {
        ClassroomAssignment a = assignmentRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Assignment not found."));
        requireOwner(a, email);
        return classroomMemberRepository.findAllByClassroom_ClassroomIdAndStatus(a.getClassroom().getClassroomId(), MembershipStatus.ACCEPTED)
                .stream().map(m -> accommodationResponse(a, m.getUser())).toList();
    }

    /** Only extends active snapshots. Finished attempts are deliberately never rewritten. */
    @Transactional
    public void updateAccommodation(UUID id, UUID userId, AssignmentAccommodationRequest request, String email) {
        ClassroomAssignment a = assignmentRepository.findLockedById(id).orElseThrow(() -> new ResourceNotFoundException("Assignment not found."));
        requireOwner(a, email);
        ClassroomMember member = requireAcceptedMember(a, userId);
        validateAccommodation(a, request);
        Integer minutes = effectiveMinutes(a, request.getExtraMinutes(), request.isUnlimited());
        Instant until = request.getAvailableUntilOverride() != null ? request.getAvailableUntilOverride() : a.getAvailableUntil();
        List<AssignmentSession> ongoing = sessionRepository.findAllByAssignment_AssignmentIdAndUser_UserId(id, userId)
                .stream().filter(s -> s.getFinishedAt() == null).toList();
        for (AssignmentSession s : ongoing) {
            initializeTiming(s);
            if (shorter(s.getEffectiveTimeLimitMinutes(), minutes) || earlier(s.getEffectiveAvailableUntil(), until)) {
                throw new BadRequestException("Elkezdett próbálkozás időkerete és határideje csak hosszabbítható.");
            }
        }
        AssignmentAccommodation ac = accommodationRepository.findByAssignment_AssignmentIdAndUser_UserId(id, userId)
                .orElseGet(AssignmentAccommodation::new);
        ac.setAssignment(a);
        ac.setUser(member.getUser());
        ac.setExtraMinutes(request.getExtraMinutes());
        ac.setUnlimited(request.isUnlimited());
        ac.setAvailableUntilOverride(request.getAvailableUntilOverride());
        accommodationRepository.save(ac);
        ongoing.forEach(s -> { s.setEffectiveTimeLimitMinutes(minutes); s.setEffectiveAvailableUntil(until); });
        notifyAfterCommit(List.of(member.getUser().getEmail()));
    }

    @Transactional(readOnly = true)
    public AssignmentTimingResponse getSessionTiming(UUID id, String email) {
        AssignmentSession s = sessionRepository.findVisibleById(id).orElseThrow(() -> new ResourceNotFoundException("Session not found."));
        if (!s.getUser().getEmail().equals(email) && !s.getAssignment().getClassroom().getTeacher().getEmail().equals(email)) {
            throw new BadRequestException("Nincs jogosultságod ehhez a próbálkozáshoz.");
        }
        return timingResponse(s);
    }

    private AssignmentAccommodationResponse accommodationResponse(ClassroomAssignment a, User user) {
        var ac = accommodationRepository.findByAssignment_AssignmentIdAndUser_UserId(a.getAssignmentId(), user.getUserId());
        boolean ongoing = sessionRepository.findAllByAssignment_AssignmentIdAndUser_UserId(a.getAssignmentId(), user.getUserId())
                .stream().anyMatch(s -> s.getFinishedAt() == null);
        return new AssignmentAccommodationResponse(user.getUserId(), user.getName(), user.getEmail(),
                ac.map(AssignmentAccommodation::getExtraMinutes).orElse(0), ac.map(AssignmentAccommodation::isUnlimited).orElse(false),
                ac.map(AssignmentAccommodation::getAvailableUntilOverride).orElse(null), configuredMinutes(a, user.getUserId()),
                configuredDeadline(a, user.getUserId()), ongoing);
    }

    private void requireOwner(ClassroomAssignment a, String email) {
        if (!a.getClassroom().getTeacher().getEmail().equals(email)) throw new BadRequestException("Csak az osztály tanára módosíthatja az időbeállításokat.");
    }

    private ClassroomMember requireAcceptedMember(ClassroomAssignment a, UUID id) {
        return classroomMemberRepository.findByClassroom_ClassroomIdAndUser_UserId(a.getClassroom().getClassroomId(), id)
                .filter(m -> m.getStatus() == MembershipStatus.ACCEPTED)
                .orElseThrow(() -> new BadRequestException("Access denied: A tanuló nem elfogadott osztálytag."));
    }

    private Integer configuredMinutes(ClassroomAssignment a, UUID userId) {
        var ac = accommodationRepository.findByAssignment_AssignmentIdAndUser_UserId(a.getAssignmentId(), userId);
        return effectiveMinutes(a, ac.map(AssignmentAccommodation::getExtraMinutes).orElse(0), ac.map(AssignmentAccommodation::isUnlimited).orElse(false));
    }

    private void validateAccommodation(ClassroomAssignment a, AssignmentAccommodationRequest request) {
        if (request.getExtraMinutes() == null || request.getExtraMinutes() < 0 || (request.isUnlimited() && request.getExtraMinutes() != 0)) {
            throw new BadRequestException("Érvénytelen többletidő.");
        }
        effectiveMinutes(a, request.getExtraMinutes(), request.isUnlimited());
        Instant until = request.getAvailableUntilOverride() != null ? request.getAvailableUntilOverride() : a.getAvailableUntil();
        if (until != null && a.getAvailableFrom() != null && !until.isAfter(a.getAvailableFrom())) {
            throw new BadRequestException("Az egyéni határidőnek a kezdés után kell lennie.");
        }
    }

    private Instant configuredDeadline(ClassroomAssignment a, UUID userId) {
        return accommodationRepository.findByAssignment_AssignmentIdAndUser_UserId(a.getAssignmentId(), userId)
                .map(AssignmentAccommodation::getAvailableUntilOverride).orElse(a.getAvailableUntil());
    }

    private Integer positiveLimit(Integer minutes) { return minutes != null && minutes > 0 ? minutes : null; }

    private Integer effectiveMinutes(ClassroomAssignment a, int extra, boolean unlimited) {
        Integer base = positiveLimit(a.getTimeLimitMinutes());
        if (unlimited || base == null) return null;
        long total = (long) base + extra;
        if (total > Integer.MAX_VALUE) throw new BadRequestException("Túl nagy időkeret.");
        return (int) total;
    }

    private boolean shorter(Integer oldValue, Integer newValue) { return newValue != null && (oldValue == null || newValue < oldValue); }
    private boolean earlier(Instant oldValue, Instant newValue) { return newValue != null && (oldValue == null || newValue.isBefore(oldValue)); }

    private void initializeTiming(AssignmentSession s) {
        if (s.isTimingInitialized()) return;
        s.setEffectiveTimeLimitMinutes(configuredMinutes(s.getAssignment(), s.getUser().getUserId()));
        s.setEffectiveAvailableUntil(configuredDeadline(s.getAssignment(), s.getUser().getUserId()));
        s.setTimingInitialized(true);
    }

    private AssignmentTimingResponse timingResponse(AssignmentSession s) {
        // Legacy attempts use the original common settings, never a subsequently granted accommodation.
        Integer minutes = s.isTimingInitialized() ? s.getEffectiveTimeLimitMinutes() : positiveLimit(s.getAssignment().getTimeLimitMinutes());
        Instant until = s.isTimingInitialized() ? s.getEffectiveAvailableUntil() : s.getAssignment().getAvailableUntil();
        Instant deadline = minutes == null ? until : s.getStartedAt().plus(minutes, ChronoUnit.MINUTES);
        if (until != null && (deadline == null || until.isBefore(deadline))) deadline = until;
        return new AssignmentTimingResponse(s.getSessionId(), s.getStartedAt(), minutes, until, deadline,
                s.getAssignment().isAllowLateSubmission(), s.getFinishedAt() != null, clock.instant());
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
        if (!classroom.getTeacher().getEmail().equals(email)) {
            throw new ForbiddenException("Csak az osztályterem tanára láthatja a teljes statisztikát.");
        }
        return calculateClassroomStatistics(classroomId, false);
    }

    /** Only called after the public entry point has authorized the classroom. */
    private ClassroomStatisticsResponse calculateClassroomStatistics(UUID classroomId, boolean publishedOnly) {
        long assignmentCount = assignmentRepository.countByClassroom_ClassroomId(classroomId);
        var students = classroomMemberRepository.findAcceptedStudents(classroomId);
        Map<UUID, AssignmentSessionRepository.StudentStatistics> byStudent = new HashMap<>();
        var scoreRows = publishedOnly ? sessionRepository.aggregatePublishedClassroomStatistics(classroomId)
                : sessionRepository.aggregateClassroomStatistics(classroomId);
        scoreRows.forEach(row -> byStudent.put(row.getUserId(), row));
        List<ClassroomStatisticsResponse.StudentProgressDTO> progressList = new ArrayList<>();
        for (var student : students) {
            var row = byStudent.get(student.getUserId());
            progressList.add(new ClassroomStatisticsResponse.StudentProgressDTO(
                    student.getName(), student.getEmail(), row == null ? 0 : Math.toIntExact(row.getCompletedCount()),
                    row == null ? 0.0 : Math.round(row.getAverageScore() * 10.0) / 10.0,
                    row == null ? "Nincs adat" : row.getLastActivity().toString()));
        }

        double totalAvg = progressList.stream()
                .mapToDouble(ClassroomStatisticsResponse.StudentProgressDTO::getAverageScore)
                .filter(a -> a > 0).average().orElse(0.0);


        return new ClassroomStatisticsResponse(
                Math.round(totalAvg * 10.0) / 10.0,
                Math.toIntExact(assignmentCount),
                progressList
        );
    }

    /**
     * Retrieves specific classroom statistics tailored for a single student's perspective.
     *
     * @param classroomId The UUID of the target classroom.
     * @param email       The email of the requesting student.
     * @return Map containing progress counters and average comparisons.
     */
    @Transactional(readOnly = true)
    public java.util.Map<String, Object> getStudentClassroomStats(UUID classroomId, String email) {
        requireClassroomAccess(classroomId, email);
        ClassroomStatisticsResponse allStats = calculateClassroomStatistics(classroomId, true);

        ClassroomStatisticsResponse.StudentProgressDTO myProgress = allStats.getStudentProgress().stream()
                .filter(p -> p.getStudentEmail().equals(email))
                .findFirst()
                .orElse(null);

        int completedCount = myProgress != null ? myProgress.getCompletedCount() : 0;
        double myAvg = myProgress != null ? myProgress.getAverageScore() : 0.0;

        return java.util.Map.of(
                "completedCount", completedCount,
                "totalAssignments", allStats.getTotalAssignments(),
                "myAverage", myAvg,
                "classAverage", allStats.getClassAverage()
        );
    }

    private Classroom findClassroom(UUID classroomId) {
        return classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResourceNotFoundException("Classroom not found."));
    }

    /** Authentication alone is insufficient: the caller must own or belong to this classroom. */
    private void requireClassroomAccess(UUID classroomId, String email) {
        Classroom classroom = findClassroom(classroomId);
        if (classroom.getTeacher().getEmail().equals(email)) return;
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));
        boolean accepted = classroomMemberRepository.findByClassroom_ClassroomIdAndUser_UserId(classroomId, user.getUserId())
                .filter(member -> member.getStatus() == MembershipStatus.ACCEPTED).isPresent();
        if (!accepted) throw new ForbiddenException("Nincs jogosultságod az osztályterem adatainak megtekintéséhez.");
    }

    /**
     * Generates advanced analytics for a classroom, including a performance heatmap
     * matrix and an item analysis of the most frequently failed questions.
     *
     * @param classroomId The UUID of the target classroom.
     * @param teacherEmail The email of the teacher requesting the analytics.
     * @return {@link ClassroomAnalyticsResponse} containing the heatmap and mistake data.
     */
    @Transactional(readOnly = true)
    public ClassroomAnalyticsResponse getClassroomAnalytics(UUID classroomId, String teacherEmail) {
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResourceNotFoundException("Classroom not found."));

        if (!classroom.getTeacher().getEmail().equals(teacherEmail)) {
            throw new BadRequestException("Unauthorized to view detailed analytics.");
        }

        var assignments = assignmentRepository.findAnalyticsHeaders(classroomId);
        var students = classroomMemberRepository.findAcceptedStudents(classroomId);
        var bestSessions = sessionRepository.findBestClassroomAnalyticsSessions(classroomId);
        Map<UUID, Map<UUID, AssignmentSessionRepository.BestAnalyticsSession>> byStudent = new HashMap<>();
        Map<UUID, List<AssignmentSessionResponse.AnswerDetail>> parsed = new HashMap<>();
        Set<UUID> fallbackIds = new HashSet<>();
        for (var session : bestSessions) {
            byStudent.computeIfAbsent(session.getUserId(), key -> new HashMap<>()).put(session.getAssignmentId(), session);
            List<AssignmentSessionResponse.AnswerDetail> answers = parseAnalyticsAnswers(session);
            parsed.put(session.getSessionId(), answers);
            for (var answer : answers) {
                if (answer != null && !answer.isCorrect() && answer.getExercise() != null
                        && answer.getExercise().getExerciseId() != null && answer.getServerCorrectAnswer() == null)
                    fallbackIds.add(answer.getExercise().getExerciseId());
            }
        }
        Map<AssignmentExerciseKey, String> fallbackAnswers = loadAnalyticsFallbackAnswers(classroomId, fallbackIds);
        List<ClassroomAnalyticsResponse.AssignmentHeaderDTO> headers = assignments.stream()
                .map(a -> ClassroomAnalyticsResponse.AssignmentHeaderDTO.builder()
                        .assignmentId(a.getAssignmentId().toString()).title(a.getTitle()).build()).toList();
        List<ClassroomAnalyticsResponse.StudentHeatmapRowDTO> heatmapData = new ArrayList<>();
        Map<String, ClassroomAnalyticsResponse.FrequentMistakeDTO> globalMistakes = new HashMap<>();
        for (var student : students) {
            Map<String, Integer> scores = new HashMap<>();
            var studentSessions = byStudent.getOrDefault(student.getUserId(), Map.of());
            for (var assignment : assignments) {
                var session = studentSessions.get(assignment.getAssignmentId());
                scores.put(assignment.getAssignmentId().toString(), session == null ? null : session.getScore());
                if (session == null) continue;
                for (var answer : parsed.get(session.getSessionId())) {
                    if (answer == null || answer.isCorrect() || answer.getExercise() == null || answer.getExercise().getExerciseId() == null) continue;
                    UUID exerciseId = answer.getExercise().getExerciseId();
                    String correctAnswer = answer.getServerCorrectAnswer() != null ? answer.getServerCorrectAnswer()
                            : fallbackAnswers.get(new AssignmentExerciseKey(assignment.getAssignmentId(), exerciseId));
                    var existing = globalMistakes.get(exerciseId.toString());
                    if (existing == null) {
                        globalMistakes.put(exerciseId.toString(), ClassroomAnalyticsResponse.FrequentMistakeDTO.builder()
                                .question(answer.getQuestion()).mistakeCount(1).assignmentTitle(assignment.getTitle())
                                .exercise(answer.getExercise()).serverCorrectAnswer(correctAnswer).build());
                    } else {
                        existing.setMistakeCount(existing.getMistakeCount() + 1);
                        if (existing.getServerCorrectAnswer() == null && correctAnswer != null) existing.setServerCorrectAnswer(correctAnswer);
                    }
                }
            }
            heatmapData.add(ClassroomAnalyticsResponse.StudentHeatmapRowDTO.builder()
                    .studentName(student.getName()).studentEmail(student.getEmail()).scores(scores).build());
        }

        // 4. Sort and Extract Top 5 Mistakes
        List<ClassroomAnalyticsResponse.FrequentMistakeDTO> topMistakes = globalMistakes.values().stream()
                .sorted((a, b) -> Integer.compare(b.getMistakeCount(), a.getMistakeCount()))
                .limit(5)
                .toList();

        return ClassroomAnalyticsResponse.builder()
                .assignmentHeaders(headers)
                .heatmapData(heatmapData)
                .topMistakes(topMistakes)
                .build();
    }

    private record AssignmentExerciseKey(UUID assignmentId, UUID exerciseId) { }

    private List<AssignmentSessionResponse.AnswerDetail> parseAnalyticsAnswers(AssignmentSessionRepository.BestAnalyticsSession session) {
        if (session.getRawAnswers() == null) return List.of();
        try {
            List<AssignmentSessionResponse.AnswerDetail> answers = objectMapper.readValue(session.getRawAnswers(), new TypeReference<>() { });
            return answers == null ? List.of() : answers;
        } catch (Exception failure) {
            // Parser messages may contain student answers: keep them out of operational logs.
            log.warn("assignment.analytics.invalid");
            return List.of();
        }
    }

    private Map<AssignmentExerciseKey, String> loadAnalyticsFallbackAnswers(UUID classroomId, Set<UUID> exerciseIds) {
        Map<AssignmentExerciseKey, String> result = new HashMap<>();
        List<UUID> ids = new ArrayList<>(exerciseIds);
        // Bound the SQL parameter list; no per-student, per-assignment, or per-answer queries.
        for (int offset = 0; offset < ids.size(); offset += 500) {
            for (var row : assignmentRepository.findAnswerReferences(classroomId, ids.subList(offset, Math.min(offset + 500, ids.size())))) {
                String answer = analyticsAnswerText(row.correctAnswer());
                if (answer != null) result.put(new AssignmentExerciseKey(row.assignmentId(), row.exerciseId()), answer);
            }
        }
        return result;
    }

    private String analyticsAnswerText(Map<String, Object> values) {
        if (values == null || values.isEmpty()) return null;
        Object answer = values.containsKey("answer") ? values.get("answer")
                : values.containsKey("translation") ? values.get("translation")
                : values.containsKey("text") ? values.get("text") : values.values().iterator().next();
        return answer == null ? null : answer.toString();
    }
}
