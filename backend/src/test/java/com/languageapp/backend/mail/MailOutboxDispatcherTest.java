package com.languageapp.backend.mail;

import com.languageapp.backend.observability.OperationsMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MailOutboxDispatcherTest {
    @Test
    void shutdownBeforeExecutionReleasesBothSlotsAndNeverStartsSmtp() {
        var store = mock(MailOutboxStore.class);
        var crypto = mock(MailOutboxCrypto.class);
        var policy = mock(MailDeliveryPolicy.class);
        var smtp = mock(SmtpMailTransport.class);
        var queued = new ArrayList<Runnable>();
        var registry = new SimpleMeterRegistry();
        var clock = Clock.systemUTC();
        when(store.stats()).thenReturn(new MailOutboxStore.Stats(3, 1));
        when(store.claim()).thenReturn(Optional.of(job()), Optional.of(job()), Optional.of(job()));
        var dispatcher = new MailOutboxDispatcher(store, crypto, policy, smtp, queued::add, clock, registry,
                new OperationsMetrics(registry, clock));
        try {
            dispatcher.tick();
            assertEquals(2, queued.size());
            assertEquals(2, registry.get("app.mail.outbox.active").gauge().value());
            dispatcher.shutdown();
            assertEquals(0, registry.get("app.mail.outbox.active").gauge().value());
            queued.forEach(Runnable::run);
            dispatcher.tick();
            assertEquals(2, queued.size());
            verifyNoInteractions(crypto, policy, smtp);
        } finally {
            dispatcher.shutdown();
            registry.close();
        }
    }

    @Test
    void executorRejectionPersistsRetryWithoutLeakingCapacity() {
        var store = mock(MailOutboxStore.class);
        when(store.stats()).thenReturn(new MailOutboxStore.Stats(1, 1));
        var job = job();
        when(store.claim()).thenReturn(Optional.of(job), Optional.empty());
        var registry = new SimpleMeterRegistry();
        var clock = Clock.systemUTC();
        var smtp = mock(SmtpMailTransport.class);
        var dispatcher = new MailOutboxDispatcher(store, mock(MailOutboxCrypto.class), mock(MailDeliveryPolicy.class),
                smtp, task -> {
            throw new RejectedExecutionException();
        }, clock, registry, new OperationsMetrics(registry, clock));
        try {
            dispatcher.tick();
            assertEquals(0, registry.get("app.mail.outbox.active").gauge().value());
            verify(store).retry(job, "DISPATCH_CAPACITY", 5);
            assertEquals(1, registry.get("app.mail.outbox.dispatch_rejected").counter().count());
            assertEquals(0, registry.get("app.mail.events").tag("outcome", "rejected").counter().count());
            verifyNoInteractions(smtp);
        } finally {
            dispatcher.shutdown();
            registry.close();
        }
    }

    private static MailOutboxStore.Job job() {
        return new MailOutboxStore.Job(UUID.randomUUID(), UUID.randomUUID(), MailKind.VERIFICATION, "intent", "key",
                new byte[32], Instant.now().plusSeconds(600), 1, UUID.randomUUID());
    }

    @Test
    void cancellationKeepsARunningSendAccountedUntilItActuallyFinishes() throws Exception {
        var store = mock(MailOutboxStore.class);
        var crypto = mock(MailOutboxCrypto.class);
        var policy = mock(MailDeliveryPolicy.class);
        var smtp = mock(SmtpMailTransport.class);
        var job = job();
        var payload = new MailPayload("test@example.test", "test", "html", "secret");
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(store.stats()).thenReturn(new MailOutboxStore.Stats(1, 1));
        when(store.claim()).thenReturn(Optional.of(job), Optional.empty());
        when(store.renew(job)).thenReturn(true);
        when(crypto.open(anyString(), any(), any(), any(), any(), any())).thenReturn(payload);
        when(policy.resolve(job.owner(), job.kind(), payload)).thenReturn(
                Optional.of(new MailDeliveryPolicy.Validity(job.expires(), "reference")));
        when(crypto.intent(anyString(), any(), any(), anyString(), anyString())).thenReturn("intent");
        doAnswer(call -> {
            started.countDown();
            while (release.getCount() > 0) {
                try {
                    release.await();
                } catch (
                        InterruptedException ignored) {/* Simulate an SMTP library ignoring cancellation until its
                        own timeout. */}
            }
            return null;
        }).when(smtp).send(job.id(), payload);
        var executor = Executors.newFixedThreadPool(2);
        var registry = new SimpleMeterRegistry();
        var clock = Clock.systemUTC();
        var dispatcher = new MailOutboxDispatcher(store, crypto, policy, smtp, executor, clock, registry,
                new OperationsMetrics(registry, clock));
        try {
            dispatcher.tick();
            assertTrue(started.await(5, TimeUnit.SECONDS));
            dispatcher.shutdown();
            assertEquals(1, registry.get("app.mail.outbox.active").gauge().value());
            release.countDown();
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (registry.get("app.mail.outbox.active").gauge().value() != 0 && System.nanoTime() < end)
                Thread.sleep(10);
            assertEquals(0, registry.get("app.mail.outbox.active").gauge().value());
            verify(smtp).send(job.id(), payload);
        } finally {
            release.countDown();
            dispatcher.shutdown();
            executor.shutdownNow();
            registry.close();
        }
    }

}
