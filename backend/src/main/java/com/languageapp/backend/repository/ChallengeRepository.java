package com.languageapp.backend.repository;

import com.languageapp.backend.entity.Challenge;
import com.languageapp.backend.enums.ChallengeStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface ChallengeRepository extends JpaRepository<Challenge, UUID> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Challenge c where c.challengeId=:id")
    java.util.Optional<Challenge> findLockedById(@Param("id") UUID id);

    @Query(value = "select exists(select 1 from challenges where challenge_id=:id and expiry_token=:token)",
            nativeQuery = true)
    boolean ownsExpiryClaim(@Param("id") UUID id, @Param("token") UUID token);

    List<Challenge> findByChallengerUserIdOrOpponentUserId(UUID challengerId, UUID opponentId);

    List<Challenge> findByOpponentUserIdAndStatus(UUID opponentId, ChallengeStatus status);

    /**
     * Looks up expired challenges.
     */
    List<Challenge> findByStatusInAndEndTimeLessThanEqual(List<ChallengeStatus> statuses, java.time.Instant time);

    int countByOpponentUserIdAndStatus(UUID opponentId, ChallengeStatus status);

    /**
     * Calculates the total number of closed challenges (history) for a specific user.
     * A challenge is considered 'closed' if the user is a participant and the status is COMPLETED, DECLINED, or
     * EXPIRED.
     *
     * @param userId The UUID of the user.
     * @return The total count of historical challenges.
     */
    @Query("SELECT COUNT(c) FROM Challenge c WHERE (c.challenger.userId = :userId OR c.opponent.userId = :userId) AND" +
            " c.status IN (com.languageapp.backend.enums.ChallengeStatus.COMPLETED, com.languageapp.backend.enums" +
            ".ChallengeStatus.DECLINED, com.languageapp.backend.enums.ChallengeStatus.EXPIRED)")
    int countHistoryForUser(@Param("userId") UUID userId);

    @Query("select count(c) from Challenge c where (c.challenger.userId = :userId or c.opponent.userId = :userId) and" +
            " c.status = :status and c.winner.userId = :userId")
    long countWins(@Param("userId") UUID userId, @Param("status") ChallengeStatus status);
}
