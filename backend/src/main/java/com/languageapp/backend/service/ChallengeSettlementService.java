package com.languageapp.backend.service;

import com.languageapp.backend.entity.Challenge;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.enums.ChallengeStatus;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

/** Terminal outcomes share the caller's challenge row lock and transaction. */
@Service
@RequiredArgsConstructor
@Slf4j
public class ChallengeSettlementService {
    private final EntityManager em;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    private final SseService sse;

    /** Caller must hold the challenge write lock. A busy winner is retried, never waited on in reverse lock order. */
    @Transactional(propagation=Propagation.MANDATORY)
    public boolean trySettle(Challenge challenge, User winner, ChallengeStatus outcome) {
        if (outcome!=ChallengeStatus.COMPLETED && outcome!=ChallengeStatus.EXPIRED)
            throw new IllegalArgumentException("A terminal challenge outcome is required");
        if (challenge.getStatus()!=ChallengeStatus.DRAFT && challenge.getStatus()!=ChallengeStatus.PENDING) return false;
        if (outcome==ChallengeStatus.COMPLETED && challenge.getStatus()!=ChallengeStatus.PENDING) return false;
        if (winner!=null) {
            // Persist the submitter's pending lesson XP before native SQL, then refresh the managed winner.
            // Otherwise a later ORM flush or achievement check could restore the pre-bonus snapshot.
            em.flush();
            var locked=jdbc.queryForList("select user_id from users where user_id=? for update skip locked",
                    UUID.class,winner.getUserId());
            if (locked.isEmpty()) return false;
            jdbc.update("update users set xp=xp+50, row_version=row_version+1 where user_id=?",winner.getUserId());
            em.refresh(winner);
        }
        challenge.setWinner(winner);
        challenge.setStatus(outcome);
        challenge.setCompletedAt(clock.instant());
        events.publishEvent(new SocialAchievementEvent(List.of(challenge.getChallenger().getUserId(),challenge.getOpponent().getUserId())));
        var recipients=List.of(challenge.getChallenger().getEmail(),challenge.getOpponent().getEmail()).stream().distinct().toList();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                for (String email:recipients) {
                    try {sse.sendPing(email);}
                    catch (RuntimeException failure) {
                        com.languageapp.backend.observability.SafeDiagnostics.failure(log,"challenge.notification.failed",failure);
                    }
                }
            }
        });
        return true;
    }
}
