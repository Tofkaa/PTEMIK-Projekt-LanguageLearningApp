package com.languageapp.backend.scheduler;

import com.languageapp.backend.service.AssignmentService;
import com.languageapp.backend.observability.OperationsMetrics.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "app.jobs.expiry.enabled",
        havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class AssignmentExpiryScheduler {
    private final ExpiryRunner runner;
    private final AssignmentService assignments;

    @Scheduled(fixedDelayString = "${app.assignments.expiry-scan-ms:15000}")
    public synchronized void closeExpired() {
        runner.run(ExpiryWorkStore.Kind.ASSIGNMENT, Operation.ASSIGNMENT_EXPIRY,
                claim -> assignments.closeClaimedExpiredSession(claim.id(), claim.token()));
    }
}
