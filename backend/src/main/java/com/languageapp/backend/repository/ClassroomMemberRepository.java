package com.languageapp.backend.repository;

import com.languageapp.backend.entity.ClassroomMember;
import com.languageapp.backend.enums.MembershipStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ClassroomMemberRepository extends JpaRepository<ClassroomMember, UUID> {

    @Query("SELECT new com.languageapp.backend.dto.projection.PendingJoinNotification(m.classroom.classroomId, m.user" +
            ".userId) " +
            "FROM ClassroomMember m WHERE m.classroom.teacher.userId = :teacherId " +
            "AND m.classroom.teacher.role = com.languageapp.backend.enums.Role.TEACHER " +
            "AND m.status = com.languageapp.backend.enums.MembershipStatus.PENDING " +
            "ORDER BY m.classroom.classroomId, m.user.userId")
    List<com.languageapp.backend.dto.projection.PendingJoinNotification> findPendingNotificationReferences(
            @org.springframework.data.repository.query.Param("teacherId") UUID teacherId);

    boolean existsByClassroom_ClassroomIdAndUser_UserId(UUID classroomId, UUID userId);

    List<ClassroomMember> findAllByClassroom_ClassroomIdOrderByJoinedAtDesc(UUID classroomId);

    List<ClassroomMember> findAllByClassroom_ClassroomIdAndStatus(UUID classroomId, MembershipStatus status);

    Optional<ClassroomMember> findByClassroom_ClassroomIdAndUser_UserId(UUID classroomId, UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<ClassroomMember> findForModerationByClassroom_ClassroomIdAndUser_UserId(UUID classroomId, UUID userId);

    int countByClassroom_ClassroomIdAndStatus(UUID classroomId, MembershipStatus status);

    // An archived classroom may still have membership rows. Never load its filtered lazy proxy.
    @Query("select m from ClassroomMember m join fetch m.classroom c where m.user.userId=:userId and m.status=:status" +
            " and c.isActive=true")
    List<ClassroomMember> findAllByUser_UserIdAndStatus(
            @org.springframework.data.repository.query.Param("userId") UUID userId,
            @org.springframework.data.repository.query.Param("status") MembershipStatus status);

    @Query("SELECT u.name AS studentName, COUNT(p.progressId) AS totalCompletedLessons, AVG(p.highestScore) AS " +
            "averageScore " +
            "FROM ClassroomMember cm " +
            "JOIN cm.user u " +
            "LEFT JOIN Progress p ON p.user.userId = u.userId AND p.isCompleted = true " +
            "WHERE cm.classroom.classroomId = :classroomId " +
            "GROUP BY u.userId, u.name")
    List<com.languageapp.backend.dto.projection.ClassroomMemberStatDTO> getClassroomStats(
            @org.springframework.data.repository.query.Param("classroomId") UUID classroomId);

    int countByClassroom_Teacher_UserIdAndStatus(UUID userId, MembershipStatus membershipStatus);

    interface AcceptedStudent {
        UUID getUserId();

        String getName();

        String getEmail();

        String getProfilePictureUrl();
    }

    @Query("select m.user.userId as userId, m.user.name as name, m.user.email as email, m.user.profilePictureUrl as " +
            "profilePictureUrl from ClassroomMember m " +
            "where m.classroom.classroomId = :classroomId and m.status = com.languageapp.backend.enums" +
            ".MembershipStatus.ACCEPTED")
    List<AcceptedStudent> findAcceptedStudents(
            @org.springframework.data.repository.query.Param("classroomId") UUID classroomId);
}
