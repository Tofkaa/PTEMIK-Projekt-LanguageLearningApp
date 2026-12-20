package com.languageapp.backend.scheduler;

import com.languageapp.backend.service.ProfileMediaCleanup;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@lombok.extern.slf4j.Slf4j
@ConditionalOnProperty(name = "app.media.cleanup.enabled", havingValue = "true", matchIfMissing = true)
public class ProfileMediaCleanupScheduler {
    private final ProfileMediaCleanup cleanup;
    private java.util.concurrent.ScheduledExecutorService worker;

    @jakarta.annotation.PostConstruct
    void start() {
        // Provider latency must not block the shared exam/token/observability scheduler.
        worker = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(task -> {
            var thread = new Thread(task, "profile-media-cleanup");
            thread.setDaemon(true);
            return thread;
        });
        worker.scheduleWithFixedDelay(() -> {
            try {
                cleanup.drain();
            } catch (RuntimeException failure) {
                log.warn("media.cleanup.scan_failed");
            }
        }, 60, 60, java.util.concurrent.TimeUnit.SECONDS);
    }

    @jakarta.annotation.PreDestroy
    void stop() {
        worker.shutdownNow();
    }
}
