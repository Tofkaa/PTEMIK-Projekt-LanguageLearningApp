package com.languageapp.backend.repository;

import com.languageapp.backend.entity.LessonAttempt;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.util.Optional;
import java.util.UUID;
import java.util.List;

public interface LessonAttemptRepository extends JpaRepository<LessonAttempt, UUID> {
    List<LessonAttempt> findByUserUserId(UUID userId);
    List<LessonAttempt> findTop2ByChallengeIdAndUserUserIdOrderByStartedAtAscAttemptIdAsc(UUID challengeId,UUID userId);
    Optional<LessonAttempt> findFirstByUserUserIdAndLessonLessonIdAndDifficultyAndManualPracticeAndChallengeIdIsNullAndSubmissionResultIsNullOrderByStartedAtDesc(
            UUID userId, UUID lessonId, String difficulty, boolean manualPractice);

    @Modifying
    @Query("delete from LessonAttempt a where a.user.userId = :id")
    void deleteByUserUserId(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from LessonAttempt a where a.attemptId = :id and a.user.userId = :userId")
    Optional<LessonAttempt> findForSubmission(@Param("id") UUID id, @Param("userId") UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from LessonAttempt a where a.attemptId = :id and a.user.email = :email")
    Optional<LessonAttempt> findForMatching(@Param("id") UUID id, @Param("email") String email);
}
