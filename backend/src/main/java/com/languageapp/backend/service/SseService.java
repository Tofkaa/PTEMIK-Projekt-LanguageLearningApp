package com.languageapp.backend.service;

import com.languageapp.backend.exception.TooManyRequestsException;
import com.languageapp.backend.observability.OperationsMetrics;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import com.languageapp.backend.observability.SafeDiagnostics;
import org.springframework.beans.factory.annotation.*;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bounded, coalesced mailboxes: application and heartbeat threads never perform client I/O.
 */
@Service
@Slf4j
public class SseService {
    private static final int CONNECTED = 1, PING = 2, HEARTBEAT = 4;
    private final ConcurrentHashMap<String, CopyOnWriteArrayList<Client>> clients = new ConcurrentHashMap<>();
    private final Semaphore slots;
    private final int maximum, perUser;
    private final long sendTimeoutNanos;
    private final Object lifecycle = new Object();
    private final ThreadPoolExecutor writers;
    private final ScheduledExecutorService timer;
    private volatile boolean stopped;
    private OperationsMetrics operations;
    private PostgresSseBus bus;

    private static final class Client {
        final String topic;
        final SseEmitter emitter;
        final long expires;
        final AtomicBoolean active = new AtomicBoolean(true);
        int pending = CONNECTED;
        boolean scheduled, closing, interrupted;
        Thread writer;
        long started, nextWrite, lastHeartbeat = System.nanoTime();

        Client(String topic, SseEmitter emitter, long lifetime) {
            this.topic = topic;
            this.emitter = emitter;
            this.expires = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(lifetime);
        }
    }

    public SseService() {
        this(2048, 6, 8, 5000);
    }

    @Autowired
    public SseService(@Value("${app.sse.max-connections:2048}") int maximum,
            @Value("${app.sse.max-connections-per-user:6}") int perUser,
            @Value("${app.sse.writer-threads:8}") int workerCount,
            @Value("${app.sse.send-timeout-ms:5000}") long sendTimeoutMillis) {
        if (maximum < 1 || maximum > 20000 || perUser < 1 || perUser > 20 || workerCount < 1 || workerCount > 32 ||
                sendTimeoutMillis < 100 || sendTimeoutMillis > 30000)
            throw new IllegalArgumentException("Invalid bounded SSE configuration.");
        this.maximum = maximum;
        this.perUser = perUser;
        this.slots = new Semaphore(maximum);
        this.sendTimeoutNanos = TimeUnit.MILLISECONDS.toNanos(sendTimeoutMillis);
        writers = new ThreadPoolExecutor(workerCount, workerCount, 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(maximum), daemon("sse-write-"), new ThreadPoolExecutor.AbortPolicy());
        timer = Executors.newSingleThreadScheduledExecutor(daemon("sse-control-"));
        timer.scheduleWithFixedDelay(() -> {
            try {
                tick();
            } catch (RuntimeException failure) {
                SafeDiagnostics.failure(log, "sse.control.failed", failure);
            }
        }, 100, 100, TimeUnit.MILLISECONDS);
    }

    private static ThreadFactory daemon(String prefix) {
        var ids = new java.util.concurrent.atomic.AtomicInteger();
        return task -> {
            var t = new Thread(task, prefix + ids.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }

    @Autowired
    public void observe(OperationsMetrics metrics) {
        operations = metrics;
        metrics.gauge("app.sse.connections", this, SseService::connectionCount);
        metrics.gauge("app.sse.writer.queue", writers, value -> value.getQueue().size());
        metrics.gauge("app.sse.writer.active", writers, ThreadPoolExecutor::getActiveCount);
    }

    @Autowired(required = false)
    public void attachBus(PostgresSseBus bus) {
        this.bus = bus;
    }

    protected SseEmitter createEmitter(long lifetime) {
        return new SseEmitter(lifetime);
    }

    public int connectionCount() {
        return maximum - slots.availablePermits();
    }

    private String topic(String email) {
        return bus == null ? email : bus.topic(email);
    }

    public SseEmitter subscribe(String email) {
        return subscribe(email, 300000);
    }

    public SseEmitter subscribe(String email, long requestedLifetime) {
        long lifetime = Math.max(1, Math.min(300000, requestedLifetime));
        String topic = topic(email);
        var client = new Client(topic, createEmitter(lifetime), lifetime);
        client.emitter.onCompletion(() -> remove(client));
        client.emitter.onTimeout(() -> remove(client));
        client.emitter.onError(failure -> remove(client));
        synchronized (lifecycle) {
            if (stopped) throw new TooManyRequestsException(5);
            clients.compute(topic, (key, current) -> {
                var list = current == null ? new CopyOnWriteArrayList<Client>() : current;
                if (list.size() >= perUser || !slots.tryAcquire()) throw new TooManyRequestsException(5);
                list.add(client);
                return list;
            });
        }
        return client.emitter;
    }

    public void sendPingAfterCommit(String email) {
        if (TransactionSynchronizationManager.isSynchronizationActive())
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    sendPing(email);
                }
            });
        else sendPing(email);
    }

    public void sendPing(String email) {
        String topic = topic(email);
        localPing(topic);
        if (bus != null) bus.publish(topic);
    }

    @EventListener
    public void remotePing(PostgresSseBus.Topic event) {
        if ("*".equals(event.value())) clients.keySet().forEach(this::localPing);
        else localPing(event.value());
    }

    private void localPing(String topic) {
        var list = clients.get(topic);
        if (list != null) for (var client : list)
            synchronized (client) {
                if (client.active.get()) client.pending |= PING;
            }
    }

    private void tick() {
        long now = System.nanoTime();
        clients.forEach((topic, list) -> {
            for (var client : list) {
                synchronized (client) {
                    if (!client.active.get()) continue;
                    if (stopped || now >= client.expires) client.closing = true;
                    if (client.writer != null && now - client.started > sendTimeoutNanos && !client.interrupted) {
                        client.closing = true;
                        client.interrupted = true;
                        client.writer.interrupt();
                    }
                    if (now - client.lastHeartbeat >= TimeUnit.SECONDS.toNanos(25)) {
                        client.pending |= HEARTBEAT;
                        client.lastHeartbeat = now;
                    }
                    if (!client.scheduled && (client.closing || client.pending != 0) && now >= client.nextWrite) {
                        client.scheduled = true;
                        try {
                            writers.execute(() -> write(client));
                        } catch (RejectedExecutionException rejected) {
                            client.scheduled = false;
                        }
                    }
                }
            }
        });
    }

    private void write(Client client) {
        int pending;
        synchronized (client) {
            if (!client.active.get()) {
                client.scheduled = false;
                return;
            }
            client.writer = Thread.currentThread();
            client.started = System.nanoTime();
            pending = client.pending;
            client.pending = 0;
        }
        boolean close = false;
        try {
            synchronized (client) {
                close = client.closing;
            }
            if (!close) {
                if ((pending & CONNECTED) != 0) send(client.emitter, SseEmitter.event().name("connected").data("ok"));
                if ((pending & PING) != 0) send(client.emitter, SseEmitter.event().name("ping").data("update"));
                if ((pending & HEARTBEAT) != 0) send(client.emitter, SseEmitter.event().comment("heartbeat"));
            }
        } catch (Exception failure) {
            close = true;
        } finally {
            synchronized (client) {
                close |= client.closing;
            }
            if (close) {
                try {
                    client.emitter.complete();
                } catch (RuntimeException alreadyClosed) {/* Servlet owns error dispatch. */} finally {
                    remove(client);
                }
            }
            synchronized (client) {
                client.writer = null;
                client.scheduled = false;
                client.nextWrite = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(250);
                Thread.interrupted();
            }
        }
    }

    private void send(SseEmitter emitter, SseEmitter.SseEventBuilder event) throws IOException {
        var work = operations == null ? null : operations.begin(OperationsMetrics.Operation.SSE_SEND);
        boolean success = false;
        try {
            emitter.send(event);
            success = true;
        } finally {
            if (work != null) operations.finish(work, success);
        }
    }

    private void remove(Client client) {
        if (client.active.compareAndSet(true, false)) {
            synchronized (client) {
                client.closing = true;
                if (client.writer != null) client.writer.interrupt();
            }
            clients.computeIfPresent(client.topic, (topic, list) -> {
                list.remove(client);
                return list.isEmpty() ? null : list;
            });
            slots.release();
        }
    }

    @PreDestroy
    public void shutdown() {
        synchronized (lifecycle) {
            if (stopped) return;
            stopped = true;
        }
        clients.forEach((topic, list) -> {
            for (var client : list)
                synchronized (client) {
                    client.closing = true;
                    client.nextWrite = 0;
                    if (client.writer != null) client.writer.interrupt();
                }
        });
        tick();
        timer.shutdownNow();
        writers.shutdown();
        try {
            if (!writers.awaitTermination(6, TimeUnit.SECONDS)) writers.shutdownNow();
        } catch (InterruptedException interrupted) {
            writers.shutdownNow();
            Thread.currentThread().interrupt();
        }
        clients.forEach((topic, list) -> {
            for (var client : list) remove(client);
        });
    }
}
