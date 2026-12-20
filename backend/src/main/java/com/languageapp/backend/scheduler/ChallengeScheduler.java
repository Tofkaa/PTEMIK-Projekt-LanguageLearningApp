package com.languageapp.backend.scheduler;

import com.languageapp.backend.scheduler.ChallengeExpiryWorker;
import com.languageapp.backend.observability.OperationsMetrics.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="app.jobs.expiry.enabled",havingValue="true",matchIfMissing=true)
@RequiredArgsConstructor
public class ChallengeScheduler {
    private final ExpiryRunner runner;
    private final ChallengeExpiryWorker worker;

    @Scheduled(fixedDelayString="${app.challenges.expiry-scan-ms:15000}")
    public synchronized void closeExpiredChallenges() {
        runner.run(ExpiryWorkStore.Kind.CHALLENGE,Operation.CHALLENGE_EXPIRY,worker::close);
    }
}
