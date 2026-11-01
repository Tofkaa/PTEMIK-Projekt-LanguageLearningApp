package com.languageapp.backend.scheduler;

import com.languageapp.backend.enums.ChallengeStatus;
import com.languageapp.backend.repository.ChallengeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Clock;

@Service
@RequiredArgsConstructor
public class ChallengeExpiryWorker {
    private final ChallengeRepository challenges;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    @Transactional(timeout=10)
    public void close(ExpiryWorkStore.Claim claim) {
        var challenge=challenges.findLockedById(claim.id()).orElse(null);
        if (challenge==null || !challenges.ownsExpiryClaim(claim.id(),claim.token())) return;
        if (challenge.getEndTime()==null || challenge.getEndTime().isAfter(clock.instant())) return;
        if (challenge.getStatus()!=ChallengeStatus.DRAFT && challenge.getStatus()!=ChallengeStatus.PENDING) return;
        if (challenge.getStatus()==ChallengeStatus.PENDING) {
            // Submissions lock their user before the challenge. Never wait in the reverse order:
            // defer a busy winner and let the next tick retry instead of forming a lock cycle.
            var unlocked=jdbc.queryForList("select user_id from users where user_id=? for update skip locked",
                    java.util.UUID.class,challenge.getChallenger().getUserId());
            if (unlocked.isEmpty()) return;
            challenge.setWinner(challenge.getChallenger());
            // Independent expired challenges may reward the same user.
            jdbc.update("update users set xp=xp+50 where user_id=?",challenge.getChallenger().getUserId());
        } else challenge.setWinner(null);
        challenge.setStatus(ChallengeStatus.EXPIRED);
    }
}
