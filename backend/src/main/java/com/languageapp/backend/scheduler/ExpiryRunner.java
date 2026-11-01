package com.languageapp.backend.scheduler;

import com.languageapp.backend.observability.OperationsMetrics;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import java.time.Clock;
import java.util.function.Consumer;

@Component
@RequiredArgsConstructor
@Slf4j
public class ExpiryRunner {
    static final int MAX_ITEMS = 1000;
    private static final long SCAN_NANOS = java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
    private final ExpiryWorkStore store;
    private final OperationsMetrics metrics;
    private final Clock clock;

    public void run(ExpiryWorkStore.Kind kind, OperationsMetrics.Operation operation, Consumer<ExpiryWorkStore.Claim> consumer) {
        var work=metrics.begin(operation);
        boolean successful=true;
        var cutoff=clock.instant();
        long started=System.nanoTime();
        try {
            for(int i=0;i<MAX_ITEMS;i++) {
                if(System.nanoTime()-started>=SCAN_NANOS) {metrics.scanSaturated();return;}
                var next=store.claim(kind,cutoff,clock.instant());
                if(next.isEmpty()) return;
                var claim=next.orElseThrow();
                try { consumer.accept(claim); }
                catch(RuntimeException failure) {
                    successful=false;
                    metrics.jobItemFailed();
                    log.warn("job.expiry.item_failed");
                } finally { store.release(kind,claim,clock.instant()); }
            }
            metrics.scanSaturated();
        } catch(RuntimeException failure) { successful=false;throw failure; }
        finally {
            try { metrics.jobLag(operation,store.lagSeconds(kind,clock.instant())); }
            catch(RuntimeException failure) {successful=false;throw failure;}
            finally { metrics.finishJob(work,successful); }
        }
    }
}
