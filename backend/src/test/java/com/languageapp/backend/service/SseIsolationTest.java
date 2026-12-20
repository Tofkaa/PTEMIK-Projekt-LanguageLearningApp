package com.languageapp.backend.service;

import com.languageapp.backend.exception.TooManyRequestsException;
import org.junit.jupiter.api.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

class SseIsolationTest {
    final List<Node> nodes = new ArrayList<>();

    static class Emitter extends SseEmitter {
        final AtomicInteger connected = new AtomicInteger(), pings = new AtomicInteger();
        final List<Runnable> completions = new CopyOnWriteArrayList<>();
        volatile boolean fail, slow;
        final CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);

        Emitter(long lifetime) {
            super(lifetime);
        }

        @Override
        public void onCompletion(Runnable callback) {
            completions.add(callback);
        }

        @Override
        public void complete() {
            completions.forEach(Runnable::run);
        }

        void disconnected() {
            complete();
        }

        @Override
        public void send(SseEventBuilder event) throws IOException {
            String text = event.build().stream().map(value -> String.valueOf(value.getData()))
                    .collect(java.util.stream.Collectors.joining());
            if (text.contains("event:connected")) connected.incrementAndGet();
            if (text.contains("event:ping")) {
                entered.countDown();
                if (slow) try {
                    release.await();
                } catch (InterruptedException interrupted) {
                    throw new IOException("Synthetic slow client disconnected");
                }
                if (fail) throw new IOException("Synthetic dropped client");
                pings.incrementAndGet();
            }
        }
    }

    static class Node extends SseService {
        final List<Emitter> created = new CopyOnWriteArrayList<>();

        Node(int global, int perUser, int workers, long timeout) {
            super(global, perUser, workers, timeout);
        }

        @Override
        protected SseEmitter createEmitter(long lifetime) {
            var emitter = new Emitter(lifetime);
            created.add(emitter);
            return emitter;
        }

        Emitter connect(String email) {
            return (Emitter) subscribe(email);
        }
    }

    Node node(int global, int perUser, int workers, long timeout) {
        var node = new Node(global, perUser, workers, timeout);
        nodes.add(node);
        return node;
    }

    static void await(BooleanSupplier condition) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (!condition.getAsBoolean() && System.nanoTime() < until) Thread.sleep(10);
        assertTrue(condition.getAsBoolean(), "Bounded SSE operation did not finish");
    }

    @AfterEach
    void stop() {
        nodes.forEach(Node::shutdown);
    }

    @Test
    void perUserAndGlobalQuotasReleaseOnlyOnceAfterDisconnect() {
        var node = node(3, 2, 2, 1000);
        var first = node.connect("a");
        var second = node.connect("a");
        assertThrows(TooManyRequestsException.class, () -> node.connect("a"));
        node.connect("b");
        assertThrows(TooManyRequestsException.class, () -> node.connect("c"));
        first.disconnected();
        first.disconnected();
        assertEquals(2, node.connectionCount());
        node.connect("a");
        assertEquals(3, node.connectionCount());
        second.disconnected();
        assertEquals(2, node.connectionCount());
    }

    @Test
    void veryShortLifetimeClosesAndCannotLeaveAnOrphan() throws Exception {
        var node = node(10, 2, 2, 1000);
        var emitter = (Emitter) node.subscribe("a", 1);
        assertEquals(1, emitter.getTimeout());
        await(() -> node.connectionCount() == 0);
        assertEquals(300000L, node.subscribe("a", Long.MAX_VALUE).getTimeout());
    }

    @Test
    void slowClientNeverBlocksTheCallerOrHealthyPeerAndIsEvicted() throws Exception {
        var node = node(10, 2, 2, 200);
        var slow = node.connect("slow");
        var healthy = node.connect("healthy");
        await(() -> slow.connected.get() == 1 && healthy.connected.get() == 1);
        slow.slow = true;
        long before = System.nanoTime();
        node.sendPing("slow");
        node.sendPing("healthy");
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - before) < 100);
        assertTrue(slow.entered.await(2, TimeUnit.SECONDS));
        await(() -> healthy.pings.get() == 1);
        await(() -> node.connectionCount() == 1);
        assertEquals(0, slow.pings.get());
        node.sendPing("healthy");
        await(() -> healthy.pings.get() == 2);
    }

    @Test
    void disconnectInterruptsItsInflightWriteBeforeTheWatchdogAndFreesTheOnlyWriter() throws Exception {
        var node = node(2, 1, 1, 30000);
        var slow = node.connect("slow");
        await(() -> slow.connected.get() == 1);
        slow.slow = true;
        node.sendPing("slow");
        assertTrue(slow.entered.await(2, TimeUnit.SECONDS));
        slow.disconnected();
        var fresh = node.connect("fresh");
        node.sendPing("fresh");
        await(() -> fresh.pings.get() == 1);
        assertEquals(1, node.connectionCount());
    }

    @Test
    void burstPingsCoalesceInsteadOfGrowingAnEventQueue() throws Exception {
        var node = node(10, 2, 2, 1000);
        var emitter = node.connect("a");
        await(() -> emitter.connected.get() == 1);
        for (int i = 0; i < 10000; i++) node.sendPing("a");
        await(() -> emitter.pings.get() > 0);
        Thread.sleep(600);
        assertTrue(emitter.pings.get() <= 3);
    }

    @Test
    void failedWritesRemoveTheConnectionAndReturnCapacity() throws Exception {
        var node = node(1, 1, 1, 1000);
        var emitter = node.connect("a");
        await(() -> emitter.connected.get() == 1);
        emitter.fail = true;
        node.sendPing("a");
        await(() -> node.connectionCount() == 0);
        assertNotNull(node.connect("a"));
    }

    @Test
    void twelveHundredConnectionsSurviveConcurrentPingsAndDisconnectsWithoutLeaks() throws Exception {
        var node = node(1400, 2, 8, 1000);
        var emitters = new ArrayList<Emitter>();
        for (int i = 0; i < 1200; i++) emitters.add(node.connect("user-" + i));
        await(() -> emitters.stream().allMatch(value -> value.connected.get() == 1));
        assertEquals(1200, node.connectionCount());
        var pool = Executors.newFixedThreadPool(16);
        try {
            var tasks = new ArrayList<Callable<Void>>();
            for (int i = 0; i < 1200; i++) {
                final int id = i;
                tasks.add(() -> {
                    for (int repeat = 0; repeat < 10; repeat++) node.sendPing("user-" + id);
                    if (id % 3 == 0) emitters.get(id).disconnected();
                    return null;
                });
            }
            for (var result : pool.invokeAll(tasks)) result.get();
            await(() -> {
                for (int i = 0; i < 1200; i++) if (i % 3 != 0 && emitters.get(i).pings.get() == 0) return false;
                return true;
            });
            assertEquals(800, node.connectionCount());
            emitters.forEach(Emitter::disconnected);
            await(() -> node.connectionCount() == 0);
            for (int i = 0; i < 1200; i++) node.connect("replacement-" + i);
            assertEquals(1200, node.connectionCount());
            node.shutdown();
            assertEquals(0, node.connectionCount());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentReconnectAndOldCompletionCannotRemoveTheNewRegistration() throws Exception {
        var node = node(100, 20, 4, 1000);
        var pool = Executors.newFixedThreadPool(8);
        try {
            for (int round = 0; round < 100; round++) {
                var old = node.connect("same");
                var go = new CountDownLatch(1);
                var removed = pool.submit(() -> {
                    try {
                        go.await();
                        old.disconnected();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
                var added = pool.submit(() -> {
                    go.await();
                    return node.connect("same");
                });
                go.countDown();
                removed.get();
                var fresh = added.get();
                old.disconnected();
                assertEquals(1, node.connectionCount());
                fresh.disconnected();
                assertEquals(0, node.connectionCount());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void shutdownRejectsFurtherSubscriptions() {
        var node = node(2, 2, 1, 1000);
        node.connect("a");
        node.shutdown();
        assertEquals(0, node.connectionCount());
        assertThrows(TooManyRequestsException.class, () -> node.connect("a"));
    }
}
