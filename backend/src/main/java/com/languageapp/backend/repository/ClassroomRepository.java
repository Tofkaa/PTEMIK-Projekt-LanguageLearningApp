package com.languageapp.backend.repository;

import com.languageapp.backend.entity.Classroom;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ClassroomRepository extends JpaRepository<Classroom, UUID> {
    Optional<Classroom> findByInviteCode(String inviteCode);
    List<Classroom> findAllByTeacher_UserIdOrderByCreatedAtDesc(UUID teacherId);
    boolean existsByInviteCode(String inviteCode);

    @Query(value = "SELECT * FROM classrooms ORDER BY created_at DESC", nativeQuery = true)
    List<Classroom> findAllClassroomsIncludingDeleted();

    @Query(value="select * from classrooms where classroom_id=:id",nativeQuery=true)
    Optional<Classroom> findIncludingDeletedById(@Param("id") UUID id);

    @Modifying
    @Query(value = "UPDATE classrooms SET is_active = :status WHERE classroom_id = :classroomId", nativeQuery = true)
    void updateClassroomStatus(@Param("classroomId") java.util.UUID classroomId, @Param("status") boolean status);
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Classroom c where c.inviteCode=:code")
    Optional<Classroom> findByInviteCodeForJoin(@Param("code") String code);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Classroom c where c.classroomId=:id")
    Optional<Classroom> findForInvitationUpdate(@Param("id") UUID id);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Classroom c where c.teacher.userId=:teacher order by c.classroomId")
    List<Classroom> findOwnedForTransfer(@Param("teacher") UUID teacherId);

}
