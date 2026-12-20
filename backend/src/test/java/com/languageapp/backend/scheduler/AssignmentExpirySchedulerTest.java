package com.languageapp.backend.scheduler;

import com.languageapp.backend.observability.OperationsMetrics;
import org.junit.jupiter.api.*;

import java.time.*;
import java.util.*;
import java.util.function.Consumer;

import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class AssignmentExpirySchedulerTest {
    final Instant now = Instant.parse("2026-10-31T12:00:00Z");
    ExpiryWorkStore store;
    OperationsMetrics metrics;
    ExpiryRunner runner;
    Consumer<ExpiryWorkStore.Claim> consumer;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setup() {
        store = mock(ExpiryWorkStore.class);
        metrics = mock(OperationsMetrics.class);
        consumer = mock(Consumer.class);
        runner = new ExpiryRunner(store, metrics, Clock.fixed(now, ZoneOffset.UTC));
    }

    void run() {
        runner.run(ExpiryWorkStore.Kind.ASSIGNMENT, OperationsMetrics.Operation.ASSIGNMENT_EXPIRY, consumer);
    }

    @Test
    void noDueWorkDoesNotCallConsumer() {
        run();
        verifyNoInteractions(consumer);
        verify(store).claim(ExpiryWorkStore.Kind.ASSIGNMENT, now, now);
        verify(metrics).jobLag(OperationsMetrics.Operation.ASSIGNMENT_EXPIRY, 0);
    }

    @Test
    void failureIsReleasedAndLaterWorkStillRuns() {
        var bad = new ExpiryWorkStore.Claim(UUID.randomUUID(), UUID.randomUUID());
        var good = new ExpiryWorkStore.Claim(UUID.randomUUID(), UUID.randomUUID());
        when(store.claim(any(), eq(now), eq(now))).thenReturn(Optional.of(bad), Optional.of(good), Optional.empty());
        doThrow(new IllegalStateException("private content")).when(consumer).accept(bad);
        run();
        verify(consumer).accept(good);
        verify(store).release(ExpiryWorkStore.Kind.ASSIGNMENT, bad, now);
        verify(store).release(ExpiryWorkStore.Kind.ASSIGNMENT, good, now);
        verify(metrics).jobItemFailed();
        verify(metrics).finishJob(null, false);
    }

    @Test
    void boundedScanSignalsBacklog() {
        when(store.claim(any(), any(), any())).thenReturn(
                Optional.of(new ExpiryWorkStore.Claim(UUID.randomUUID(), UUID.randomUUID())));
        run();
        verify(consumer, times(1000)).accept(any());
        verify(metrics).scanSaturated();
    }

    @Test
    void claimFailureMarksScanUnsuccessful() {
        when(store.claim(any(), any(), any())).thenThrow(new IllegalStateException());
        assertThrows(IllegalStateException.class, this::run);
        verify(metrics).finishJob(null, false);
    }
}
