package com.languageapp.backend.scheduler;

import com.languageapp.backend.enums.ChallengeStatus;
import com.languageapp.backend.repository.ChallengeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Clock;

@Service
@RequiredArgsConstructor
public class ChallengeExpiryWorker {
    private final ChallengeRepository challenges;
    private final com.languageapp.backend.service.ChallengeSettlementService settlement;
    private final Clock clock;

    @Transactional(timeout=10)
    public void close(ExpiryWorkStore.Claim claim) {
        var challenge=challenges.findLockedById(claim.id()).orElse(null);
        if (challenge==null || !challenges.ownsExpiryClaim(claim.id(),claim.token())) return;
        if (challenge.getEndTime()==null || challenge.getEndTime().isAfter(clock.instant())) return;
        if (challenge.getStatus()!=ChallengeStatus.DRAFT && challenge.getStatus()!=ChallengeStatus.PENDING) return;
        settlement.trySettle(challenge,challenge.getStatus()==ChallengeStatus.PENDING ? challenge.getChallenger() : null,
                ChallengeStatus.EXPIRED);
    }
}
