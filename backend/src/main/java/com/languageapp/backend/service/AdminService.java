package com.languageapp.backend.service;

import com.languageapp.backend.entity.Achievement;
import com.languageapp.backend.entity.AdminLog;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.enums.AccountChangeReason;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.exception.ResourceNotFoundException;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.exception.ConflictException;
import com.languageapp.backend.validation.CurriculumRules;
import com.languageapp.backend.dto.request.ExerciseImportRequest;
import com.languageapp.backend.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AdminService {
    private final Clock clock;

    private final UserRepository userRepository;
    private final AdminLogRepository adminLogRepository;
    private final AchievementRepository achievementRepository;
    private final LessonTopicRepository topicRepository;
    private final LessonRepository lessonRepository;
    private final ExerciseRepository exerciseRepository;
    private final ClassroomRepository classroomRepository;
    private final com.languageapp.backend.security.TotpService totp;
    private final AuditTrail auditTrail;
    private final InvitationLinkRepository invitations;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final SseService sse;

    public record UserAdminDTO(UUID userId, String name, String userTag, String email, Instant createdAt,
                               boolean active, Role role) {
    }

    @Transactional(readOnly = true)
    public List<UserAdminDTO> getAllUsers() {
        return userRepository.findAllUsersIncludingDeleted().stream()
                .map(u -> new UserAdminDTO(
                        u.getUserId(),
                        u.getName(),
                        u.getUserTag() != null ? u.getUserTag() : "0000",
                        u.getEmail(),
                        u.getCreatedAt() != null ? u.getCreatedAt() : clock.instant(),
                        u.isActive(),
                        u.getRole()
                ))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<com.languageapp.backend.dto.response.AdminLogResponse> getSystemLogs() {
        return adminLogRepository.findAll(
                        org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC,
                                "loggedAt"))
                .stream()
                .map(log -> {
                    com.languageapp.backend.dto.response.AdminLogResponse dto =
                            new com.languageapp.backend.dto.response.AdminLogResponse();
                    dto.setLogId(log.getLogId());
                    dto.setActionType(log.getActionType());
                    dto.setDetails(log.getDetails());
                    dto.setLoggedAt(log.getLoggedAt());

                    // Itt "erőszakoljuk" ki a Lazy betöltést a tranzakción belül!
                    dto.setAdmin(new com.languageapp.backend.dto.response.AdminLogResponse.AdminUserDto(
                            log.getAdmin().getName(),
                            log.getAdmin().getEmail()
                    ));

                    return dto;
                })
                .collect(Collectors.toList());
    }

    @Transactional
    public void updateUserRole(UUID targetUserId, Role newRole, String adminEmail, AccountChangeReason reason) {
        updateUserRole(targetUserId, newRole, adminEmail, reason, null, null);
    }

    @Transactional
    public void updateUserRole(UUID targetUserId, Role newRole, String adminEmail, AccountChangeReason reason,
            Role expectedRole, UUID successorId) {
        if (newRole == null || newRole == Role.DELETED)
            throw new com.languageapp.backend.exception.BadRequestException(
                    "Törölt állapot nem adható jogosultságként.");
        User admin = adminMutationActor(adminEmail);
        User targetUser = userRepository.findForSessionUpdate(targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));

        if (targetUser.getRole() == Role.DELETED)
            throw new com.languageapp.backend.exception.ConflictException("Törölt fiók jogosultsága nem módosítható.");
        if (targetUser.getUserId().equals(admin.getUserId()) && newRole != Role.ADMIN)
            throw new com.languageapp.backend.exception.ForbiddenException(
                    "Saját adminjogosultságodat nem szüntetheted meg. Kérj meg egy másik adminisztrátort.");
        if (expectedRole != null && targetUser.getRole() != expectedRole)
            throw new ConflictException("A szerepkör közben megváltozott. Nyisd meg újra a módosítást.");
        if (targetUser.getRole() == newRole) return;
        protectLastAdmin(targetUser, newRole != Role.ADMIN);
        requireAccountChangeReason(reason);
        if (successorId != null) {
            if (targetUser.getRole() != Role.TEACHER || newRole == Role.TEACHER)
                throw new BadRequestException("Osztályátadás tanári szerepkör megszüntetésekor kérhető.");
            User successor = transferRecipient(successorId, targetUserId);
            var rooms = classroomRepository.findOwnedForTransfer(targetUserId);
            if (rooms.isEmpty()) throw new ConflictException("A fióknak már nincs aktív osztályterme.");
            for (var room : rooms) transferClassroom(room, successor, admin, reason);
        }
        String oldRole = targetUser.getRole().name();
        targetUser.setRole(newRole);
        userRepository.save(targetUser);
        totp.clearLoginState(targetUserId);
        sse.sendPingAfterCommit(targetUser.getEmail());
        auditTrail.success(admin.getUserId(), "ROLE_CHANGED", "ACCOUNT", targetUserId,
                Map.of("role", oldRole), Map.of("role", newRole.name()), reason.name());

        logAdminAction(admin, "ROLE_CHANGED", targetUserId,
                "Jogosultság módosítva: " + oldRole + " -> " + newRole.name() + " (" + targetUser.getEmail() +
                        ") [ID: " + targetUserId + "]");
    }

    public record AffectedClassroom(UUID classroomId, String name, long pendingGrades) {}

    public record RoleChangeImpact(Role currentRole, long pendingStudentAttempts, List<AffectedClassroom> classrooms) {}

    @Transactional(readOnly = true)
    public RoleChangeImpact roleChangeImpact(UUID userId) {
        var user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("A fiók nem található."));
        long attempts = jdbc.queryForObject("""
                select count(*) from assignment_sessions s
                join classroom_assignments a on a.assignment_id=s.assignment_id
                join classrooms c on c.classroom_id=a.classroom_id
                join classroom_members m on m.classroom_id=c.classroom_id and m.user_id=s.user_id
                where s.user_id=? and s.finished_at is null and a.is_active and c.is_active and m.status='ACCEPTED'
                """, Long.class, userId);
        var rooms = jdbc.query("""
                select c.classroom_id,c.name,(select count(*) from assignment_sessions s
                    join classroom_assignments a on a.assignment_id=s.assignment_id
                    where a.classroom_id=c.classroom_id and a.is_active and s.finished_at is not null
                        and (s.draft_teacher_score is not null or (s.final_score is not null and not s.is_graded))
                    ) pending_grades
                from classrooms c where teacher_id=? and is_active order by name,classroom_id
                """, (rs, row) -> new AffectedClassroom(rs.getObject(1, UUID.class), rs.getString(2), rs.getLong(3)),
                userId);
        return new RoleChangeImpact(user.getRole(), attempts, rooms);
    }

    @Transactional
    public void reassignClassroom(UUID classroomId, UUID expectedTeacherId, UUID successorId, String email,
            AccountChangeReason reason) {
        User admin = adminMutationActor(email);
        requireAccountChangeReason(reason);
        User successor = transferRecipient(successorId, expectedTeacherId);
        var room = classroomRepository.findForInvitationUpdate(classroomId)
                .orElseThrow(() -> new ResourceNotFoundException("Az aktív osztályterem nem található."));
        if (!room.getTeacher().getUserId().equals(expectedTeacherId))
            throw new ConflictException("Az osztályterem tanára időközben megváltozott.");
        sse.sendPingAfterCommit(room.getTeacher().getEmail());
        transferClassroom(room, successor, admin, reason);
    }

    private User transferRecipient(UUID successorId, UUID currentTeacherId) {
        if (successorId.equals(currentTeacherId)) throw new BadRequestException("Válassz másik tanárt.");
        return userRepository.findForSessionUpdate(successorId)
                .filter(user -> user.isActive() && user.isVerified() && user.getRole() == Role.TEACHER)
                .orElseThrow(() -> new BadRequestException("Az átvevő aktív, megerősített tanári fiók legyen."));
    }

    private void transferClassroom(com.languageapp.backend.entity.Classroom room, User successor, User admin,
            AccountChangeReason reason) {
        UUID previous = room.getTeacher().getUserId();
        room.setTeacher(successor);
        invitations.findScopeForUpdate("classroom:" + room.getClassroomId()).ifPresent(link -> {
            link.setOwner(successor);
            link.setToken(null);
            link.setRevokedAt(clock.instant());
            link.setUpdatedAt(clock.instant());
        });
        auditTrail.successForSubject(admin.getUserId(), "CLASSROOM_TEACHER_CHANGED", "CLASSROOM",
                room.getClassroomId(), successor.getUserId(), Map.of("teacherId", previous),
                Map.of("teacherId", successor.getUserId()), reason.name());
        sse.sendPingAfterCommit(successor.getEmail());
    }

    @Transactional
    public void toggleUserStatus(UUID targetUserId, boolean isActive, String adminEmail, AccountChangeReason reason) {
        User admin = adminMutationActor(adminEmail);
        User targetUser = userRepository.findForSessionUpdate(targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));
        if (targetUser.getRole() == Role.DELETED)
            throw new com.languageapp.backend.exception.ConflictException("A törölt fiók nem állítható vissza.");
        if (targetUser.getUserId().equals(admin.getUserId()) && !isActive)
            throw new com.languageapp.backend.exception.ForbiddenException(
                    "Saját adminfiókodat nem függesztheted fel. Kérj meg egy másik adminisztrátort.");
        boolean wasActive = targetUser.isActive();
        if (wasActive == isActive) return;
        protectLastAdmin(targetUser, !isActive);
        requireAccountChangeReason(reason);
        targetUser.setActive(isActive);
        userRepository.save(targetUser);
        if (!isActive) totp.clearLoginState(targetUserId);

        String action = isActive ? "USER_UNBANNED" : "USER_BANNED";
        auditTrail.success(admin.getUserId(), action, "ACCOUNT", targetUserId,
                Map.of("active", wasActive), Map.of("active", isActive), reason.name());
        logAdminAction(admin, action, targetUserId,
                "Fiók " + (isActive ? "visszaállítva" : "felfüggesztve") + ": " + targetUser.getEmail() + " [ID: " +
                        targetUserId + "]");
    }

    private static void requireAccountChangeReason(AccountChangeReason reason) {
        if (reason == null) {
            throw new com.languageapp.backend.exception.BadRequestException("Válassz indoklást a fiók módosításához.");
        }
    }

    /**
     * Recheck the actor after the shared DB guard: a concurrent demotion must revoke this mutation too.
     */
    private User adminMutationActor(String email) {
        try {
            userRepository.lockAdminMutations();
        } catch (org.springframework.dao.ConcurrencyFailureException |
                 org.springframework.dao.QueryTimeoutException busy) {
            throw new com.languageapp.backend.exception.ConflictException(
                    "Másik adminművelet van folyamatban. Töltsd újra az adatokat, majd próbáld ismét.");
        }
        User actor = userRepository.findByEmail(email).orElseThrow(
                () -> new com.languageapp.backend.exception.ForbiddenException(
                        "Adminisztrátori jogosultság szükséges."));
        if (!actor.isActive() || !actor.isVerified() || actor.getRole() != Role.ADMIN)
            throw new com.languageapp.backend.exception.ForbiddenException("Aktív, megerősített adminfiók szükséges.");
        return actor;
    }

    private void protectLastAdmin(User target, boolean removesAccess) {
        if (removesAccess && target.getRole() == Role.ADMIN && target.isActive() && target.isVerified()
                && userRepository.countUsableAdmins() <= 1)
            throw new com.languageapp.backend.exception.ConflictException(
                    "Az utolsó aktív, megerősített adminisztrátor hozzáférése nem szüntethető meg.");
    }

    private void logAdminAction(User admin, String actionType, UUID targetUserId, String details) {
        AdminLog log = new AdminLog();
        log.setAdmin(admin);
        log.setActionType(actionType);
        log.setTargetUserId(targetUserId);
        log.setDetails(details);
        adminLogRepository.save(log);
    }

    public void logImportAction(String adminEmail, String actionType, String details) {
        User admin = userRepository.findByEmail(adminEmail).orElseThrow();
        logAdminAction(admin, actionType, null, details);
    }

    @Transactional
    public void toggleTopicStatus(UUID topicId, boolean isActive, String adminEmail) {
        topicRepository.lockBootstrapImports();
        User admin = userRepository.findByEmail(adminEmail).orElseThrow();
        var topic = topicRepository.findById(topicId)
                .orElseThrow(() -> new ResourceNotFoundException("Topic not found"));

        boolean previous = topic.isActive();
        topic.setActive(isActive);
        topicRepository.save(topic);

        String action = isActive ? "TOPIC_RESTORED" : "TOPIC_SUSPENDED";
        logAdminAction(admin, action, null,
                "Témakör " + (isActive ? "visszaállítva" : "felfüggesztve") + ": " + topic.getName() + " [ID: " +
                        topicId + "]");
        auditTrail.success(admin.getUserId(), action, "TOPIC", topicId,
                Map.of("active", previous), Map.of("active", isActive), null);
    }

    @Transactional
    public void toggleLessonStatus(UUID lessonId, boolean isActive, String adminEmail) {
        topicRepository.lockBootstrapImports();
        User admin = userRepository.findByEmail(adminEmail).orElseThrow();
        var lesson = lessonRepository.findById(lessonId)
                .orElseThrow(() -> new ResourceNotFoundException("Lesson not found"));

        boolean previous = lesson.isActive();
        lesson.setActive(isActive);
        lessonRepository.save(lesson);

        String action = isActive ? "LESSON_RESTORED" : "LESSON_SUSPENDED";
        logAdminAction(admin, action, null,
                "Lecke " + (isActive ? "visszaállítva" : "felfüggesztve") + ": " + lesson.getTitle() + " [ID: " +
                        lessonId + "]");
        auditTrail.success(admin.getUserId(), action, "LESSON", lessonId,
                Map.of("active", previous), Map.of("active", isActive), null);
    }

    @Transactional
    public void toggleExerciseStatus(UUID exerciseId, boolean isActive, String adminEmail) {
        topicRepository.lockBootstrapImports();
        User admin = userRepository.findByEmail(adminEmail).orElseThrow();
        var exercise = exerciseRepository.findById(exerciseId)
                .orElseThrow(() -> new ResourceNotFoundException("Exercise not found"));

        boolean previous = exercise.isActive();
        exercise.setActive(isActive);
        exerciseRepository.save(exercise);

        String action = isActive ? "EXERCISE_RESTORED" : "EXERCISE_SUSPENDED";
        logAdminAction(admin, action, null,
                "Feladat (" + exercise.getType() + " - " + exercise.getDifficulty() + ") " +
                        (isActive ? "visszaállítva" : "felfüggesztve") + " [ID: " + exerciseId + "]");
        auditTrail.success(admin.getUserId(), action, "EXERCISE", exerciseId,
                Map.of("active", previous), Map.of("active", isActive), null);
    }

    @Transactional
    public void toggleAchievementStatus(UUID achievementId, boolean isActive, String adminEmail) {
        achievementRepository.lockBootstrapImports();
        User admin = userRepository.findByEmail(adminEmail).orElseThrow();
        var achievement = achievementRepository.findById(achievementId)
                .orElseThrow(() -> new ResourceNotFoundException("Achievement not found"));

        boolean previous = achievement.isActive();
        achievement.setActive(isActive);
        achievementRepository.save(achievement);

        String action = isActive ? "ACHIEVEMENT_RESTORED" : "ACHIEVEMENT_SUSPENDED";
        logAdminAction(admin, action, null,
                "Kitüntetés " + (isActive ? "visszaállítva" : "felfüggesztve") + ": " + achievement.getName() +
                        " [ID: " + achievementId + "]");
        auditTrail.success(admin.getUserId(), action, "ACHIEVEMENT", achievementId,
                Map.of("active", previous), Map.of("active", isActive), null);
    }

    @Transactional(readOnly = true)
    public List<com.languageapp.backend.dto.response.ClassroomAdminResponse> getAllClassrooms() {
        return classroomRepository.findAllClassroomsIncludingDeleted().stream().map(c ->
                com.languageapp.backend.dto.response.ClassroomAdminResponse.builder()
                        .classroomId(c.getClassroomId())
                        .name(c.getName())
                        .description(c.getDescription())
                        .inviteCode(c.getInviteCode())
                        .createdAt(c.getCreatedAt())
                        .isActive(c.isActive())
                        .teacherName(c.getTeacher().getName())
                        .teacherEmail(c.getTeacher().getEmail())
                        .build()
        ).collect(Collectors.toList());
    }

    @Transactional
    public void toggleClassroomStatus(UUID classroomId, boolean isActive, String adminEmail) {
        User admin = userRepository.findByEmail(adminEmail).orElseThrow();
        var classroom = classroomRepository.findIncludingDeletedById(classroomId)
                .orElseThrow(() -> new ResourceNotFoundException("Classroom not found"));

        classroomRepository.updateClassroomStatus(classroomId, isActive);

        String action = isActive ? "CLASSROOM_RESTORED" : "CLASSROOM_BANNED";
        logAdminAction(admin, action, null,
                "Osztályterem " + (isActive ? "visszaállítva" : "felfüggesztve") + ": " + classroom.getName() +
                        " [ID: " + classroomId + "]");
    }

    @Transactional(readOnly = true)
    public List<com.languageapp.backend.dto.response.TopicAdminResponse> getAllTopics() {
        return topicRepository.findAllTopicsIncludingDeleted().stream().map(topic ->
                com.languageapp.backend.dto.response.TopicAdminResponse.builder()
                        .topicId(topic.getTopicId())
                        .topicName(topic.getName())
                        .courseId(topic.getCourse() != null ? topic.getCourse().getCourseId() : null)
                        .courseName(topic.getCourse() != null ? topic.getCourse().getTitle() : null)
                        .courseCode(topic.getCourse() != null ? topic.getCourse().getLanguageCode() : null)
                        .isActive(topic.isActive())
                        .lessons(topic.getLessons().stream().map(lesson ->
                                com.languageapp.backend.dto.response.TopicAdminResponse.LessonDto.builder()
                                        .lessonId(lesson.getLessonId())
                                        .title(lesson.getTitle())
                                        .orderIndex(lesson.getOrderIndex())
                                        .isActive(lesson.isActive())
                                        .exercises(lesson.getExercises().stream().map(exercise ->
                                                com.languageapp.backend.dto.response.TopicAdminResponse.ExerciseDto.builder()
                                                        .exerciseId(exercise.getExerciseId())
                                                        .type(exercise.getType())
                                                        .difficulty(exercise.getDifficulty())
                                                        .content(exercise.getContent())
                                                        .correctAnswer(exercise.getCorrectAnswer())
                                                        .isActive(exercise.isActive())
                                                        .build()
                                        ).collect(Collectors.toList()))
                                        .build()
                        ).collect(Collectors.toList()))
                        .build()
        ).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<com.languageapp.backend.dto.response.AchievementAdminView> getAllAchievements() {
        return achievementRepository.findAll().stream()
                .map(com.languageapp.backend.dto.response.AchievementAdminView::from).toList();
    }

    @Transactional(readOnly = true)
    public com.languageapp.backend.dto.response.AdminExercisePreview getExercisePreview(UUID id) {
        var e = exerciseRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Exercise not found"));
        return new com.languageapp.backend.dto.response.AdminExercisePreview(e.getExerciseId(), e.getType(),
                e.getDifficulty(),
                e.getContent(), e.getCorrectAnswer(), e.getImageUrl(), e.getAudioUrl(), e.isActive());
    }

    public record TranslationAnswers(String answer, List<String> previousAcceptedAnswers,
                                     List<String> acceptedAnswers) {
    }

    @Transactional
    public com.languageapp.backend.dto.response.AdminExercisePreview updateTranslationAnswers(UUID id,
            TranslationAnswers request, String adminEmail) {
        if (request == null || request.answer() == null || request.previousAcceptedAnswers() == null ||
                request.acceptedAnswers() == null)
            throw new BadRequestException("Hiányzó fordítási válaszlista.");
        topicRepository.lockBootstrapImports();
        User admin = userRepository.findByEmail(adminEmail).orElseThrow();
        var exercise = exerciseRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Exercise not found"));
        if (!"TRANSLATION".equals(exercise.getType()))
            throw new BadRequestException("Csak fordítási feladat további válaszai szerkeszthetők.");
        var current = exercise.getCorrectAnswer();
        var previous = current.get("acceptedAnswers") instanceof List<?> values ? values : List.of();
        if (!request.answer().equals(current.get("answer")) || !request.previousAcceptedAnswers().equals(previous))
            throw new ConflictException("A feladat megoldása időközben megváltozott. Nyisd meg újra.");
        var next = new java.util.HashMap<String, Object>(current);
        next.put("acceptedAnswers", request.acceptedAnswers());
        var candidate = new ExerciseImportRequest();
        candidate.setType(exercise.getType());
        candidate.setDifficulty(exercise.getDifficulty());
        candidate.setContent(exercise.getContent());
        candidate.setCorrectAnswer(next);
        candidate.setImageUrl(exercise.getImageUrl());
        candidate.setAudioUrl(exercise.getAudioUrl());
        CurriculumRules.exercise(candidate);
        if (previous.equals(request.acceptedAnswers())) return getExercisePreview(id);
        exercise.setCorrectAnswer(next);
        exerciseRepository.saveAndFlush(exercise);
        auditTrail.success(admin.getUserId(), "EXERCISE_ANSWERS_UPDATED", "EXERCISE", id,
                Map.of("acceptedCount", previous.size()), Map.of("acceptedCount", request.acceptedAnswers().size()),
                null);
        return getExercisePreview(id);
    }
}
