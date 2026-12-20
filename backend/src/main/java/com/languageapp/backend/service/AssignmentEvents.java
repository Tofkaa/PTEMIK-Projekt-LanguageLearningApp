package com.languageapp.backend.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import java.util.List;

/** Commit-bound assignment notifications. Uses the caller transaction and never reports rolled-back work. */
@Component
@RequiredArgsConstructor
@Slf4j
class AssignmentEvents {
    private final SseService sseService;

    /** Capture scalar recipients before leaving the transaction; never notify for a rolled-back write. */
    void notifyAfterCommit(List<String> recipients) {
        List<String> unique = recipients.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (unique.isEmpty()) return;
        Runnable notify = () -> {
            for (String recipient : unique) {
                try { sseService.sendPing(recipient); }
                catch (RuntimeException failure) { log.warn("Committed assignment notification could not be delivered."); }
            }
        };
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { notify.run(); }
                    });
        } else notify.run();
    }

}
