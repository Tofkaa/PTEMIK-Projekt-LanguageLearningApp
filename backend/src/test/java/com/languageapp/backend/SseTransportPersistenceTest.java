package com.languageapp.backend;

import com.languageapp.backend.config.DataSeeder;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.scheduler.*;
import com.languageapp.backend.security.JwtService;
import com.languageapp.backend.service.*;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.*;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="SSE_TRANSPORT_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_sse_transport_check_[a-zA-Z0-9_]+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"spring.datasource" +
        ".url=${SSE_TRANSPORT_TEST_DATABASE_URL}", "spring.jpa.hibernate.ddl-auto=validate", "server.address=127.0.0" +
        ".1", "app.sse.bus.enabled=true",
        "jwt.secret=U2VjdXJpdHkgZm91bmRhdGlvbnMgdGVzdCBvbmx5IHNpZ25pbmcga2V5IG5vdCBmb3IgZGVwbG95bWVudCE="})
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@org.springframework.test.context.TestPropertySource(locations = "classpath:capacity.properties")
class SseTransportPersistenceTest {
    @Value("${local.server.port}")
    int port;
    @Autowired
    SseService node;
    @Autowired
    PostgresSseBus bus;
    @Autowired
    Environment environment;
    @Autowired
    EntityManager em;
    @Autowired
    PlatformTransactionManager manager;
    @Autowired
    JwtService jwt;
    @Autowired
    JdbcTemplate jdbc;
    @MockitoBean
    DataSeeder seeder;
    @MockitoBean
    EmailService mail;
    @MockitoBean
    ImageStorageService images;
    @MockitoBean
    AssignmentExpiryScheduler expiry;
    @MockitoBean
    ChallengeScheduler challenges;

    record Access(String email, String token) {
    }

    List<Access> users(int count) {
        return new TransactionTemplate(manager).execute(status -> {
            String key = UUID.randomUUID().toString().substring(0, 8);
            var course = new Course();
            course.setLanguageCode(key);
            course.setLanguageName("SSE fixture");
            em.persist(course);
            var result = new ArrayList<Access>();
            for (int i = 0; i < count; i++) {
                var user = new User();
                user.setName(key + "-" + i);
                user.setEmail(key + "-" + i + "@example.test");
                user.setRole(Role.STUDENT);
                user.setActiveCourse(course);
                user.setVerified(true);
                user.setPasswordHash("unused-test-fixture-hash");
                em.persist(user);
                var session = new RefreshToken();
                session.setUser(user);
                session.setTokenHash(UUID.randomUUID().toString());
                session.setExpiryDate(Instant.now().plusSeconds(3600));
                em.persist(session);
                var details = org.springframework.security.core.userdetails.User.withUsername(user.getEmail())
                        .password("unused").roles("STUDENT").build();
                result.add(new Access(user.getEmail(), jwt.generateSessionToken(details, session.getRefreshTokenId())));
            }
            em.flush();
            return result;
        });
    }

    static void await(BooleanSupplier condition) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        while (!condition.getAsBoolean() && System.nanoTime() < until) Thread.sleep(20);
        assertTrue(condition.getAsBoolean());
    }

    static class CounterEmitter extends SseEmitter {
        final AtomicInteger pings = new AtomicInteger();

        @Override
        public void send(SseEventBuilder event) {
            if (event.build().stream().anyMatch(value -> String.valueOf(value.getData()).contains("event:ping")))
                pings.incrementAndGet();
        }
    }

    @Test
    @Order(1)
    void independentNodesExchangePrivateTopicsAndReconnectAfterTheirDatabaseConnectionDrops() throws Exception {
        var account = users(1).getFirst();
        var metric = new SimpleMeterRegistry();
        var remoteEmitter = new CounterEmitter();
        var remote = new SseService(10, 2, 2, 1000) {
            @Override
            protected SseEmitter createEmitter(long lifetime) {
                return remoteEmitter;
            }
        };
        var second = new PostgresSseBus(environment.getRequiredProperty("spring.datasource.url"),
                environment.getRequiredProperty("spring.datasource.username"),
                environment.getRequiredProperty("spring.datasource.password"),
                environment.getRequiredProperty("jwt.secret"),
                (Consumer<String>) topic -> remote.remotePing(new PostgresSseBus.Topic(topic)), metric);
        remote.attachBus(second);
        second.start();
        try {
            await(() -> bus.isConnected() && second.isConnected());
            assertEquals(bus.topic(account.email()), second.topic(account.email().toUpperCase(Locale.ROOT)));
            assertFalse(bus.topic(account.email()).contains(account.email()));
            remote.subscribe(account.email());
            new TransactionTemplate(manager).executeWithoutResult(status -> {
                node.sendPingAfterCommit(account.email());
                status.setRollbackOnly();
            });
            Thread.sleep(350);
            assertEquals(0, remoteEmitter.pings.get());
            new TransactionTemplate(manager).executeWithoutResult(status -> node.sendPingAfterCommit(account.email()));
            await(() -> remoteEmitter.pings.get() == 1);
            int oldPid = jdbc.queryForObject(
                    "select pid from pg_stat_activity where datname=current_database() and application_name=?",
                    Integer.class, second.applicationName());
            assertTrue(jdbc.queryForObject("select pg_terminate_backend(?)", Boolean.class, oldPid));
            await(() -> metric.find("app.sse.bus.failures").counter() != null &&
                    metric.find("app.sse.bus.failures").counter().count() > 0);
            await(() -> second.isConnected() && Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists (select 1 from pg_stat_activity
                        where datname = current_database() and application_name = ? and pid <> ?)
                    """, Boolean.class, second.applicationName(), oldPid)));
            await(() -> remoteEmitter.pings.get() >= 2);
            int recovered = remoteEmitter.pings.get();
            node.sendPing(account.email());
            await(() -> remoteEmitter.pings.get() > recovered);
            var http = HttpClient.newHttpClient();
            var readerExecutor = Executors.newSingleThreadExecutor();
            var response = http.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/notifications/stream"))
                            .header("Authorization", "Bearer " + account.token()).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            assertEquals(200, response.statusCode());
            try (var input = response.body()) {
                second.publish(second.topic(account.email()));
                readerExecutor.submit(() -> {
                    try {
                        var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
                        String line;
                        while ((line = reader.readLine()) != null) if (line.equals("event:ping")) return;
                        throw new IOException("Missing remote invalidation");
                    } catch (IOException failure) {
                        throw new UncheckedIOException(failure);
                    }
                }).get(10, TimeUnit.SECONDS);
            } finally {
                http.shutdownNow();
                readerExecutor.shutdownNow();
            }
            for (int attempt = 0; attempt < 10 && node.connectionCount() != 0; attempt++) {
                node.remotePing(new PostgresSseBus.Topic(bus.topic(account.email())));
                Thread.sleep(350);
            }
            await(() -> node.connectionCount() == 0);
        } finally {
            remote.shutdown();
            second.shutdown();
            metric.close();
        }
    }

    @Test
    @Order(2)
    @Timeout(120)
    void elevenHundredAuthenticatedHttpStreamsReceivePingsAndReleaseTheirRegistrations() throws Exception {
        var accounts = users(1100);
        var executor = Executors.newFixedThreadPool(32);
        var client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5))
                .executor(executor).build();
        var streams = new ArrayList<InputStream>();
        long start = System.nanoTime();
        int baseline = node.connectionCount();
        try {
            for (int offset = 0; offset < accounts.size(); offset += 50) {
                var requests = new ArrayList<CompletableFuture<HttpResponse<InputStream>>>();
                for (var account : accounts.subList(offset, Math.min(accounts.size(), offset + 50))) {
                    var request = HttpRequest.newBuilder(
                                    URI.create("http://127.0.0.1:" + port + "/api/notifications/stream"))
                            .header("Authorization", "Bearer " + account.token()).GET().build();
                    requests.add(client.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream()));
                }
                for (var future : requests) {
                    var response = future.get(15, TimeUnit.SECONDS);
                    assertEquals(200, response.statusCode());
                    streams.add(response.body());
                }
            }
            await(() -> node.connectionCount() >= baseline + 1100);
            long opened = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            long pingStart = System.nanoTime();
            for (var account : accounts) node.remotePing(new PostgresSseBus.Topic(bus.topic(account.email())));
            var read = executor.submit(() -> {
                try {
                    for (var stream : streams) {
                        var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
                        String line;
                        boolean found = false;
                        while ((line = reader.readLine()) != null) {
                            if (line.equals("event:ping")) {
                                found = true;
                                break;
                            }
                        }
                        if (!found) throw new IOException("Missing invalidation");
                    }
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            });
            read.get(15, TimeUnit.SECONDS);
            long pingMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - pingStart);
            for (var stream : streams) stream.close();
            for (int attempt = 0; attempt < 15 && node.connectionCount() > baseline; attempt++) {
                for (var account : accounts) node.remotePing(new PostgresSseBus.Topic(bus.topic(account.email())));
                Thread.sleep(350);
            }
            await(() -> node.connectionCount() <= baseline);
            Path report = Path.of("..", ".quality-reports", "r21-http-load.json");
            Files.createDirectories(report.getParent());
            Files.writeString(report,
                    "{\"connections\":1100,\"openMillis\":" + opened + ",\"pingMillis\":" + pingMillis +
                            ",\"orphanConnections\":0,\"writerThreads\":8}\n");
        } finally {
            for (var stream : streams)
                try {
                    stream.close();
                } catch (IOException ignored) {
                }
            client.shutdownNow();
            executor.shutdownNow();
        }
    }
}
