package com.languageapp.backend.repository;

import com.languageapp.backend.entity.ClassroomAssignment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;
import java.time.Instant;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;

import java.util.Optional;

/**
 * Repository for managing classroom assignments and their metadata.
 */
@Repository
public interface ClassroomAssignmentRepository extends JpaRepository<ClassroomAssignment, UUID> {

    /**
     * Ordinary assignment APIs expose only live work in a live classroom. Admin archives use explicit native queries.
     */
    @Override
    @Query("select a from ClassroomAssignment a where a.assignmentId=:id and a.classroom.isActive=true")
    Optional<ClassroomAssignment> findById(@Param("id") UUID id);

    /**
     * Notification means an uncompleted assignment before its effective deadline, including scheduled work.
     */
    @Query("SELECT new com.languageapp.backend.dto.projection.AssignmentNotification(a.classroom.classroomId, a" +
            ".assignmentId) " +
            "FROM ClassroomAssignment a JOIN ClassroomMember m ON m.classroom = a.classroom " +
            "LEFT JOIN AssignmentAccommodation ac ON ac.assignment = a AND ac.user.userId = :studentId " +
            "WHERE a.classroom.isActive=true AND m.user.userId = :studentId AND m.status = com.languageapp.backend" +
            ".enums.MembershipStatus.ACCEPTED " +
            "AND m.user.role = com.languageapp.backend.enums.Role.STUDENT " +
            "AND (COALESCE(ac.availableUntilOverride, a.availableUntil) IS NULL " +
            "OR COALESCE(ac.availableUntilOverride, a.availableUntil) > :now) " +
            "AND NOT EXISTS (SELECT s.sessionId FROM AssignmentSession s " +
            "WHERE s.assignment = a AND s.user.userId = :studentId AND s.finishedAt IS NOT NULL) " +
            "ORDER BY a.createdAt DESC, a.assignmentId")
    List<com.languageapp.backend.dto.projection.AssignmentNotification> findActiveNotificationReferences(
            @Param("studentId") UUID studentId, @Param("now") Instant now);

    /**
     * Exclusive metadata guard for teacher timing edits and deletion.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM ClassroomAssignment a WHERE a.assignmentId = :id AND EXISTS " +
            "(SELECT c.classroomId FROM Classroom c WHERE c.classroomId=a.classroom.classroomId AND c.isActive=true)")
    Optional<ClassroomAssignment> findLockedById(@Param("id") UUID id);

    /**
     * Student work shares metadata access; only teacher metadata changes exclude it.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT a FROM ClassroomAssignment a WHERE a.assignmentId = :id AND EXISTS " +
            "(SELECT c.classroomId FROM Classroom c WHERE c.classroomId=a.classroom.classroomId AND c.isActive=true)")
    Optional<ClassroomAssignment> findForStudentWork(@Param("id") UUID id);

    /**
     * Serialize the initially absent attempt for this assignment/student, never the entire class.
     */
    @Query(value = "select 1 from pg_advisory_xact_lock(hashtextextended(:key, 0))", nativeQuery = true)
    int lockStudentStart(@Param("key") String key);


    /**
     * Retrieves all assignments for a classroom, sorted by creation date.
     */
    List<ClassroomAssignment> findAllByClassroom_ClassroomIdOrderByCreatedAtDesc(UUID classroomId);

    /**
     * Retrieves currently active assignments for a student across all their classrooms.
     * Checks for valid membership and ensures the current time falls within the allowed window.
     *
     * @param userId The ID of the student
     * @param now    The current instant; start is inclusive and end is exclusive
     * @return List of assignments that are currently open for submission
     */
    @Query("SELECT a FROM ClassroomAssignment a " +
            "JOIN ClassroomMember cm ON cm.classroom = a.classroom " +
            "LEFT JOIN AssignmentAccommodation ac ON ac.assignment = a AND ac.user.userId = :userId " +
            "WHERE a.classroom.isActive=true AND cm.user.userId = :userId " +
            "AND cm.status = 'ACCEPTED' " +
            "AND (a.availableFrom IS NULL OR a.availableFrom <= :now) " +
            "AND (COALESCE(ac.availableUntilOverride, a.availableUntil) IS NULL OR COALESCE(ac" +
            ".availableUntilOverride, a.availableUntil) > :now " +
            "OR (a.allowLateSubmission = true AND EXISTS (SELECT s.sessionId FROM AssignmentSession s WHERE s" +
            ".assignment = a AND s.user.userId = :userId AND s.finishedAt IS NULL)))")
    List<ClassroomAssignment> findActiveAssignmentsForStudent(@Param("userId") UUID userId,
            @Param("now") Instant now);

    long countByClassroom_ClassroomId(UUID classroomId);

    interface AnalyticsHeader {
        UUID getAssignmentId();

        String getTitle();
    }

    @Query("select a.assignmentId as assignmentId, a.title as title from ClassroomAssignment a " +
            "where a.classroom.classroomId = :classroomId order by a.createdAt desc, a.assignmentId")
    List<AnalyticsHeader> findAnalyticsHeaders(@Param("classroomId") UUID classroomId);

    @Query("select new com.languageapp.backend.dto.projection.AssignmentAnswerReference(a.assignmentId, e.exerciseId," +
            " e.correctAnswer) " +
            "from ClassroomAssignment a join a.exercises e " +
            "where a.classroom.classroomId = :classroomId and e.exerciseId in :exerciseIds")
    List<com.languageapp.backend.dto.projection.AssignmentAnswerReference> findAnswerReferences(
            @Param("classroomId") UUID classroomId, @Param("exerciseIds") List<UUID> exerciseIds);
}
