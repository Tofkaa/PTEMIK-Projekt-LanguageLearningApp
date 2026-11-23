package com.languageapp.backend.service;

import com.languageapp.backend.observability.SafeDiagnostics;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.*;
import lombok.extern.slf4j.Slf4j;
import org.postgresql.PGConnection;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Best-effort cross-replica invalidation only. Snapshots/polling remain authoritative and durable.
 */
@Component
@Slf4j
@ConditionalOnProperty(name = "app.sse.bus.enabled", havingValue = "true", matchIfMissing = true)
public class PostgresSseBus {
    public record Topic(String value) {
    }

    private static final String CHANNEL = "languageapp_sse_v1";
    private final String url, username, password, origin = UUID.randomUUID().toString();
    private final byte[] topicKey;
    private final Consumer<String> receiver;
    private final MeterRegistry metrics;
    private final ArrayBlockingQueue<String> queue = new ArrayBlockingQueue<>(2048);
    private final Set<String> pending = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean connected = new AtomicBoolean();
    private volatile boolean running;
    private volatile Connection connection;
    private Thread worker;

    @Autowired
    public PostgresSseBus(@Value("${spring.datasource.url}") String url,
            @Value("${spring.datasource.username}") String username,
            @Value("${spring.datasource.password}") String password, @Value("${jwt.secret}") String secret,
            ApplicationEventPublisher events, MeterRegistry metrics) {
        this(url, username, password, secret, (Consumer<String>) topic -> events.publishEvent(new Topic(topic)),
                metrics);
    }

    public PostgresSseBus(String url, String username, String password, String secret, Consumer<String> receiver,
            MeterRegistry metrics) {
        this.url = url;
        this.username = username;
        this.password = password;
        this.receiver = receiver;
        this.metrics = metrics;
        this.topicKey = Base64.getDecoder().decode(secret);
        if (topicKey.length < 32) throw new IllegalArgumentException("SSE topic key must be strong.");
        metrics.gauge("app.sse.bus.connected", connected, value -> value.get() ? 1 : 0);
        metrics.gauge("app.sse.bus.queue", queue, Queue::size);
    }

    public String topic(String email) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(topicKey, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(
                    ("languageapp:sse:v1:" + email.strip().toLowerCase(Locale.ROOT)).getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException unavailable) {
            throw new IllegalStateException("SSE topic calculation unavailable.");
        }
    }

    public boolean isConnected() {
        return connected.get();
    }

    public String applicationName() {
        return "languageapp-sse-" + origin;
    }

    public void publish(String topic) {
        if (!topic.matches("[A-Za-z0-9_-]{43}")) throw new IllegalArgumentException("Invalid SSE topic.");
        if (!pending.add(topic)) {
            metrics.counter("app.sse.bus.coalesced").increment();
            return;
        }
        if (!queue.offer(topic)) {
            pending.remove(topic);
            metrics.counter("app.sse.bus.dropped").increment();
        }
    }

    @PostConstruct
    public synchronized void start() {
        if (running) return;
        running = true;
        worker = new Thread(this::listen, "sse-postgres-bus");
        worker.setDaemon(true);
        worker.start();
    }

    private void listen() {
        String held = null;
        int failures = 0;
        while (running) {
            Properties properties = new Properties();
            properties.setProperty("user", username);
            properties.setProperty("password", password);
            properties.setProperty("connectTimeout", "3");
            properties.setProperty("socketTimeout", "5");
            properties.setProperty("tcpKeepAlive", "true");
            properties.setProperty("ApplicationName", applicationName());
            try (Connection active = DriverManager.getConnection(url, properties)) {
                connection = active;
                active.setAutoCommit(true);
                try (var statement = active.createStatement()) {
                    statement.setQueryTimeout(2);
                    statement.execute("LISTEN " + CHANNEL);
                }
                var postgres = active.unwrap(PGConnection.class);
                receiver.accept("*");
                connected.set(true);
                failures = 0;
                try (var send = active.prepareStatement("select pg_notify('" + CHANNEL + "',?)")) {
                    send.setQueryTimeout(2);
                    while (running) {
                        for (int batch = 0; batch < 16; batch++) {
                            if (held == null) {
                                held = queue.poll();
                                if (held != null) pending.remove(held);
                            }
                            if (held == null) break;
                            send.setString(1, origin + ":" + held);
                            send.execute();
                            held = null;
                            metrics.counter("app.sse.bus.published").increment();
                        }
                        var notices = postgres.getNotifications(200);
                        if (notices != null) for (var notice : notices) {
                            String payload = notice.getParameter();
                            if (payload.matches("[a-f0-9-]{36}:[A-Za-z0-9_-]{43}") &&
                                    !payload.startsWith(origin + ":")) {
                                receiver.accept(payload.substring(37));
                                metrics.counter("app.sse.bus.received").increment();
                            }
                        }
                    }
                }
            } catch (Exception failure) {
                if (running) {
                    metrics.counter("app.sse.bus.failures").increment();
                    SafeDiagnostics.failure(log, "sse.bus.unavailable", failure);
                }
            } finally {
                connected.set(false);
                connection = null;
            }
            if (running) try {
                Thread.sleep(Math.min(30000, 500L * (1L << Math.min(failures++, 6))));
            } catch (InterruptedException interrupted) {
                if (!running) return;
            }
        }
    }

    @PreDestroy
    public synchronized void shutdown() {
        running = false;
        if (worker != null) worker.interrupt();
        Connection active = connection;
        if (active != null) try {
            active.close();
        } catch (SQLException ignored) {/* Dedicated connection only. */}
        if (worker != null) try {
            worker.join(3000);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        queue.clear();
        pending.clear();
    }
}
