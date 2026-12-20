package com.languageapp.backend.mail;

import com.languageapp.backend.observability.*;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.*;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * Bounded two-slot dispatcher; persisted leases support restart and multiple backends.
 */
@Component
@Slf4j
public class MailOutboxDispatcher {
    private final MailOutboxStore store;
    private final MailOutboxCrypto crypto;
    private final MailDeliveryPolicy policy;
    private final SmtpMailTransport transport;
    private final Executor executor;
    private final Clock clock;
    private final MeterRegistry metrics;
    private final OperationsMetrics operations;
    private final Map<UUID, Work> active = new ConcurrentHashMap<>();
    private final Semaphore slots = new Semaphore(2);
    private final AtomicLong pending = new AtomicLong();
    private final AtomicReference<Double> oldest = new AtomicReference<>(0d);
    private ScheduledExecutorService scheduler;
    private volatile boolean stopped;
    @Value("${app.mail.outbox.enabled:true}")
    private boolean enabled = true;
    private long lastHousekeeping = System.nanoTime() - TimeUnit.SECONDS.toNanos(31);

    private static final class Work {
        final MailOutboxStore.Job job;
        volatile FutureTask<Void> future;
        boolean started, cancelled;
        final AtomicBoolean released = new AtomicBoolean();
        long renewed = System.nanoTime();

        Work(MailOutboxStore.Job job) {
            this.job = job;
        }
    }

    public MailOutboxDispatcher(MailOutboxStore store, MailOutboxCrypto crypto, MailDeliveryPolicy policy,
            SmtpMailTransport transport,
            @Qualifier("mailExecutor") Executor executor, Clock clock, MeterRegistry metrics,
            OperationsMetrics operations) {
        this.store = store;
        this.crypto = crypto;
        this.policy = policy;
        this.transport = transport;
        this.executor = executor;
        this.clock = clock;
        this.metrics = metrics;
        this.operations = operations;
        metrics.gauge("app.mail.outbox.pending", pending, AtomicLong::get);
        metrics.gauge("app.mail.outbox.oldest", oldest, AtomicReference::get);
        metrics.gauge("app.mail.outbox.active", active, Map::size);
        metrics.counter("app.mail.outbox.failures");
    }

    @PostConstruct
    void start() {
        if (enabled) {
            scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
                var thread = new Thread(task, "mail-outbox-control");
                thread.setDaemon(true);
                return thread;
            });
            scheduler.scheduleWithFixedDelay(() -> {
                try {
                    tick();
                } catch (RuntimeException failure) {
                    SafeDiagnostics.failure(log, "mail.outbox.scan_failed", failure);
                }
            }, 1000, 1000, TimeUnit.MILLISECONDS);
        }
    }

    public synchronized void tick() {
        if (stopped) return;
        long now = System.nanoTime();
        for (var work : active.values())
            if (now - work.renewed > TimeUnit.SECONDS.toNanos(10)) {
                if (!store.renew(work.job)) cancel(work);
                work.renewed = now;
            }
        if (now - lastHousekeeping > TimeUnit.SECONDS.toNanos(30)) {
            store.cleanup();
            var stats = store.stats();
            pending.set(stats.pending());
            oldest.set(stats.oldestSeconds());
            lastHousekeeping = now;
        }
        for (int claimed = 0; claimed < 16 && !stopped && slots.tryAcquire(); claimed++) {
            MailOutboxStore.Job job;
            try {
                job = store.claim().orElse(null);
            } catch (RuntimeException failure) {
                slots.release();
                throw failure;
            }
            if (job == null) {
                slots.release();
                break;
            }
            var work = new Work(job);
            active.put(job.id(), work);
            work.future = new FutureTask<>(() -> {
                synchronized (work) {
                    if (work.cancelled) {
                        release(work);
                        return null;
                    }
                    work.started = true;
                }
                try {
                    deliver(job);
                } catch (RuntimeException failure) {
                    metrics.counter("app.mail.outbox.ack_uncertain").increment();
                    SafeDiagnostics.failure(log, "mail.outbox.worker_failed", failure);
                } finally {
                    release(work);
                }
                return null;
            });
            try {
                executor.execute(work.future);
            } catch (RuntimeException rejected) {
                release(work);
                store.retry(job, "DISPATCH_CAPACITY", 5);
                metrics.counter("app.mail.outbox.dispatch_rejected").increment();
            }
        }
    }

    private void deliver(MailOutboxStore.Job job) {
        try {
            if (!clock.instant().isBefore(job.expires())) {
                finish(job, MailState.EXPIRED, "EXPIRED");
                return;
            }
            MailPayload payload = crypto.open(job.keyId(), job.id(), job.owner(), job.kind(), job.expires(),
                    job.encrypted());
            boolean usable = job.kind().notice() ? policy.ownerUsable(job.owner()) :
                    policy.resolve(job.owner(), job.kind(), payload)
                            .filter(valid -> crypto.intent(job.keyId(), job.owner(), job.kind(), valid.reference(),
                                    payload.recipient()).equals(job.dedupKey())).isPresent();
            if (!usable) {
                finish(job, MailState.CANCELLED, "SUPERSEDED");
                return;
            }
            if (!clock.instant().isBefore(job.expires())) {
                finish(job, MailState.EXPIRED, "EXPIRED");
                return;
            }
            if (Thread.currentThread().isInterrupted() || !store.renew(job)) return;
            try {
                transport.send(job.id(), payload);
            } catch (Exception failure) {
                var category = transport.classify(failure);
                if (category.retryable() && job.attempts() < 6) {
                    operations.mailRetry();
                    int delay = Math.min(900, 30 * (1 << Math.min(job.attempts() - 1, 5))) +
                            Math.floorMod(job.id().hashCode(), 11);
                    store.retry(job, category.category(), delay);
                } else finish(job, MailState.FAILED, category.category());
                SafeDiagnostics.failure(log, "mail.outbox.attempt_failed", failure);
                return;
            }
            if (!store.finish(job, MailState.ACCEPTED, null))
                metrics.counter("app.mail.outbox.ack_uncertain").increment();
            else metrics.counter("app.mail.outbox.accepted").increment();
        } catch (MailOutboxCrypto.KeyUnavailable unavailable) {
            finish(job, MailState.FAILED, "KEY_UNAVAILABLE");
        } catch (MailOutboxCrypto.InvalidPayload invalid) {
            finish(job, MailState.FAILED, "INVALID_PAYLOAD");
        } catch (RuntimeException failure) {
            metrics.counter("app.mail.outbox.ack_uncertain").increment();
            SafeDiagnostics.failure(log, "mail.outbox.result_unknown",
                    failure);/* Persisted lease will recover; SMTP may already have accepted. */
        }
    }

    private void finish(MailOutboxStore.Job job, MailState state, String category) {
        if (store.finish(job, state, category) && state == MailState.FAILED)
            metrics.counter("app.mail.outbox.failures").increment();
    }

    private void release(Work work) {
        if (work.released.compareAndSet(false, true)) {
            active.remove(work.job.id(), work);
            slots.release();
        }
    }

    private void cancel(Work work) {
        synchronized (work) {
            work.cancelled = true;
            work.future.cancel(true);
            if (!work.started) release(work);
        }
    }

    @PreDestroy
    public synchronized void shutdown() {
        stopped = true;
        if (scheduler != null) scheduler.shutdownNow();
        active.values().forEach(this::cancel);
    }
}
