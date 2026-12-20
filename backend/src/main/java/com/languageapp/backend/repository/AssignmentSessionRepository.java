package com.languageapp.backend.repository;

import com.languageapp.backend.entity.AssignmentSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for managing user-specific assignment sessions.
 * Tracks when students start and finish their tasks.
 */
@Repository
public interface AssignmentSessionRepository extends JpaRepository<AssignmentSession, UUID> {

    @Query("SELECT new com.languageapp.backend.dto.projection.SubmissionNotification(" +
            "s.assignment.classroom.classroomId, s.assignment.assignmentId, s.sessionId) " +
            "FROM AssignmentSession s WHERE s.assignment.classroom.teacher.userId = :teacherId " +
            "AND s.assignment.classroom.teacher.role = com.languageapp.backend.enums.Role.TEACHER " +
            "AND s.assignment.classroom.isActive=true AND s.isGraded = false AND s.finishedAt IS NOT NULL " +
            "AND s.draftTeacherScore IS NULL AND s.finalScore IS NOT NULL ORDER BY s.startedAt DESC, s.sessionId")
    List<com.languageapp.backend.dto.projection.SubmissionNotification> findUngradedNotificationReferences(
            @Param("teacherId") UUID teacherId);

    @Query("SELECT new com.languageapp.backend.dto.projection.SubmissionNotification(" +
            "s.assignment.classroom.classroomId, s.assignment.assignmentId, s.sessionId) " +
            "FROM AssignmentSession s WHERE s.user.userId = :studentId AND s.assignment.classroom.isActive=true AND s" +
            ".isGraded = true " +
            "ORDER BY s.startedAt DESC, s.sessionId")
    List<com.languageapp.backend.dto.projection.SubmissionNotification> findGradedNotificationReferences(
            @Param("studentId") UUID studentId);

    /**
     * Historical rows are retained, but the interactive timing endpoint requires a visible parent chain.
     */
    @Query("select s from AssignmentSession s join fetch s.assignment a join fetch a.classroom c " +
            "where s.sessionId=:id and c.isActive=true")
    Optional<AssignmentSession> findVisibleById(@Param("id") UUID id);

    /**
     * Matches timingResponse: initialized attempts use their frozen settings, legacy attempts the common settings.
     */
    @Query(value = """
            select s.session_id from assignment_sessions s
            where s.expiry_due_at <= :cutoff
              and (cast(:afterId as uuid) is null or s.session_id > cast(:afterId as uuid))
            order by s.session_id
            limit :batchSize
            """, nativeQuery = true)
    List<UUID> findExpiredCandidateIds(@Param("cutoff") java.time.Instant cutoff,
            @Param("afterId") UUID afterId, @Param("batchSize") int batchSize);

    @Query(value = "select exists(select 1 from assignment_sessions where session_id=:id and expiry_token=:token and " +
            "expiry_due_at is not null)", nativeQuery = true)
    boolean ownsExpiryClaim(@Param("id") UUID id, @Param("token") UUID token);

    @Query("SELECT s.assignment.assignmentId FROM AssignmentSession s WHERE s.sessionId = :id")
    Optional<UUID> findAssignmentId(@Param("id") UUID id);

    @Query("SELECT s.user.userId FROM AssignmentSession s WHERE s.sessionId = :id")
    Optional<UUID> findStudentId(@Param("id") UUID id);

    @Query("select s.user.userId from AssignmentSession s where s.sessionId = :id and s.user.email = :email")
    Optional<UUID> findOwnedStudentId(@Param("id") UUID id, @Param("email") String email);

    @Query("select s.assignment.assignmentId from AssignmentSession s where s.sessionId = :id " +
            "and s.assignment.classroom.teacher.email = :email and s.assignment.classroom.teacher.isActive=true " +
            "and s.assignment.classroom.teacher.role=com.languageapp.backend.enums.Role.TEACHER")
    Optional<UUID> findOwnedTeachingAssignmentId(@Param("id") UUID id, @Param("email") String email);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM AssignmentSession s WHERE s.sessionId = :id")
    Optional<AssignmentSession> findLockedById(@Param("id") UUID id);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select s from AssignmentSession s
            where s.assignment.assignmentId = :assignmentId and s.finishedAt is not null
              and ((:includeSaved = true and s.draftTeacherScore is not null)
                or (:includeAutomatic = true and s.draftTeacherScore is null
                    and s.isGraded = false and s.finalScore is not null))
            order by s.sessionId
            """)
    List<AssignmentSession> findLockedGradesForPublication(@Param("assignmentId") UUID assignmentId,
            @Param("includeSaved") boolean includeSaved, @Param("includeAutomatic") boolean includeAutomatic);

    /**
     * Read current attempt counts/status only after the per-student start guard; cooperate with submissions.
     */
    @Query(value = "SELECT s.* FROM assignment_sessions s WHERE s.assignment_id = :assignmentId "
            + "AND s.user_id = :userId ORDER BY s.started_at, s.session_id FOR UPDATE OF s", nativeQuery = true)
    List<AssignmentSession> findLockedStudentAttempts(@Param("assignmentId") UUID assignmentId,
            @Param("userId") UUID userId);


    /**
     * Finds a session for a specific user and assignment.
     * Used to prevent multiple start attempts and to resume existing timers.
     */
    List<AssignmentSession> findAllByAssignment_AssignmentIdAndUser_UserId(UUID assignmentId, UUID userId);

    /**
     * Lekéri egy adott feladat összes próbálkozását, a legújabb kezdéssel legelöl.
     */
    List<AssignmentSession> findAllByAssignment_AssignmentIdOrderByStartedAtDesc(UUID assignmentId);

    int countByAssignment_Classroom_Teacher_UserIdAndIsGradedFalseAndFinishedAtIsNotNull(UUID userId);

    interface StudentStatistics {
        UUID getUserId();

        long getCompletedCount();

        double getAverageScore();

        java.time.Instant getLastActivity();
    }

    @Query("select s.user.userId as userId, count(distinct a.assignmentId) as completedCount, " +
            "avg(coalesce(s.teacherScore, s.finalScore, 0)) as averageScore, max(s.finishedAt) as lastActivity " +
            "from AssignmentSession s join s.assignment a where a.classroom.classroomId = :classroomId " +
            "and s.finishedAt is not null and exists (select m.classroomMemberId from ClassroomMember m " +
            "where m.classroom = a.classroom and m.user = s.user " +
            "and m.status = com.languageapp.backend.enums.MembershipStatus.ACCEPTED) group by s.user.userId")
    List<StudentStatistics> aggregateClassroomStatistics(@Param("classroomId") UUID classroomId);

    /**
     * Completion is not secret; score aggregates must not reveal an unpublished strict result.
     */
    @Query("select s.user.userId as userId, count(distinct a.assignmentId) as completedCount, " +
            "coalesce(avg(case when (a.isTest = false or a.hasFeedback = true or s.isGraded = true) " +
            "then coalesce(s.teacherScore, s.finalScore, 0) else null end), 0.0) as averageScore, max(s.finishedAt) " +
            "as lastActivity " +
            "from AssignmentSession s join s.assignment a where a.classroom.classroomId = :classroomId " +
            "and s.finishedAt is not null and exists (select m.classroomMemberId from ClassroomMember m " +
            "where m.classroom = a.classroom and m.user = s.user " +
            "and m.status = com.languageapp.backend.enums.MembershipStatus.ACCEPTED) group by s.user.userId")
    List<StudentStatistics> aggregatePublishedClassroomStatistics(@Param("classroomId") UUID classroomId);

    interface BestAnalyticsSession {
        UUID getSessionId();

        UUID getUserId();

        UUID getAssignmentId();

        int getScore();

        String getRawAnswers();
    }

    // PostgreSQL DISTINCT ON selects one best attempt BEFORE transferring any answer JSON.
    // Equal scores are stable: earliest start, then session UUID. All joins retain classroom ownership.
    @Query(value = """
            select distinct on (s.user_id, s.assignment_id)
                s.session_id as "sessionId", s.user_id as "userId", s.assignment_id as "assignmentId",
                coalesce(s.teacher_score, s.final_score, 0) as score, s.raw_answers as "rawAnswers"
            from assignment_sessions s
            join classroom_assignments a on a.assignment_id = s.assignment_id and a.is_active = true
            join classroom_members m on m.classroom_id = a.classroom_id and m.user_id = s.user_id and m.status = 'ACCEPTED'
            where a.classroom_id = :classroomId and s.finished_at is not null
            order by s.user_id, s.assignment_id, coalesce(s.teacher_score, s.final_score, 0) desc, s.started_at, s.session_id
            """, nativeQuery = true)
    List<BestAnalyticsSession> findBestClassroomAnalyticsSessions(@Param("classroomId") UUID classroomId);
}
