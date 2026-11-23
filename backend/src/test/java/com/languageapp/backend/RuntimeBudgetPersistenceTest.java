package com.languageapp.backend;

import com.languageapp.backend.config.*;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.scheduler.*;
import com.languageapp.backend.security.*;
import com.languageapp.backend.service.*;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.sql.Connection;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="RUNTIME_BUDGET_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_runtime_check_[a-zA-Z0-9_]+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"spring.datasource" +
        ".url=${RUNTIME_BUDGET_TEST_DATABASE_URL}", "spring.jpa.hibernate.ddl-auto=validate", "spring.jpa" +
        ".show-sql=false",
        "jwt.secret=U2VjdXJpdHkgZm91bmRhdGlvbnMgdGVzdCBvbmx5IHNpZ25pbmcga2V5IG5vdCBmb3IgZGVwbG95bWVudCE="})
@TestPropertySource(locations = "classpath:capacity.properties")
@Import(RuntimeBudgetPersistenceTest.Probe.class)
class RuntimeBudgetPersistenceTest {
    @Autowired
    HikariDataSource pool;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    PlatformTransactionManager manager;
    @Autowired
    com.languageapp.backend.repository.UserRepository users;
    @Autowired
    RefreshTokenService sessions;
    @Autowired
    JwtService jwt;
    @LocalServerPort
    int port;
    @MockitoBean
    DataSeeder seeder;
    @MockitoBean
    EmailService mail;
    @MockitoBean
    ImageStorageService images;
    @MockitoBean
    SseService sse;
    @MockitoBean
    AssignmentExpiryScheduler expiry;
    @MockitoBean
    ChallengeScheduler challenges;

    @AfterEach
    void closeClient() {
        client.close();
    }

    HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    HttpResponse<String> get(String path) throws Exception {
        return client.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(7))
                        .GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    @RestController
    static class Probe {
        private final JdbcTemplate jdbc;

        Probe(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @GetMapping("/api/runtime-probe/work")
        String work() {
            jdbc.execute("select pg_sleep(0.01)");
            return "done";
        }
    }

    @Test
    void configuredPoolSessionTimeoutsAndProbePrivacyMatchTheBudget() throws Exception {
        assertEquals(12, pool.getMaximumPoolSize());
        assertEquals(2000, pool.getConnectionTimeout());
        assertEquals("10s", jdbc.queryForObject("show statement_timeout", String.class));
        assertEquals("3s", jdbc.queryForObject("show lock_timeout", String.class));
        assertEquals("15s", jdbc.queryForObject("show idle_in_transaction_session_timeout", String.class));
        for (String probe : List.of("liveness", "readiness")) {
            var r = get("/actuator/health/" + probe);
            assertEquals(200, r.statusCode());
            assertTrue(r.body().contains("UP"));
            assertFalse(r.body().contains("components"));
            assertFalse(r.body().contains("details"));
        }
        assertEquals(401, get("/actuator/health").statusCode());
        assertEquals(401, get("/actuator/metrics").statusCode());
    }

    @Test
    void exhaustedPoolFailsBoundedlyWhileLivenessRemainsUpAndReadinessRecovers() throws Exception {
        var held = new ArrayList<Connection>();
        try {
            for (int i = 0; i < 12; i++) held.add(pool.getConnection());
            long started = System.nanoTime();
            assertThrows(java.sql.SQLTransientConnectionException.class, pool::getConnection);
            long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            assertTrue(waited >= 1500 && waited < 5000, "bounded connection wait: " + waited);
            assertEquals(200, get("/actuator/health/liveness").statusCode());
            assertEquals(503, get("/actuator/health/readiness").statusCode());
            assertEquals(12, pool.getHikariPoolMXBean().getTotalConnections());
        } finally {
            for (var c : held) c.close();
        }
        assertEquals(200, get("/actuator/health/readiness").statusCode());
        assertEquals(1, jdbc.queryForObject("select 1", Integer.class));
    }

    @Test
    void longStatementsAreCancelledAndTheConnectionRemainsUsable() {
        long started = System.nanoTime();
        assertThrows(org.springframework.dao.QueryTimeoutException.class, () -> jdbc.execute("select pg_sleep(11)"));
        assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started) < 15);
        assertEquals(1, jdbc.queryForObject("select 1", Integer.class));
    }

    @Test
    @Timeout(90)
    void oneThousandAuthenticatedAccountsCompleteABoundedHttpWave() throws Exception {
        var tx = new TransactionTemplate(manager);
        var tokens = new ArrayList<String>();
        for (int i = 0; i < 1000; i++) {
            User u = tx.execute(status -> {
                User x = new User();
                x.setName(UUID.randomUUID().toString());
                x.setEmail(x.getName() + "@example.test");
                x.setVerified(true);
                return users.saveAndFlush(x);
            });
            var session = sessions.createSession(u.getUserId());
            tokens.add(jwt.generateSessionToken(
                    org.springframework.security.core.userdetails.User.withUsername(u.getEmail()).password("")
                            .authorities("ROLE_STUDENT").build(), session.id()));
        }
        var executor = Executors.newFixedThreadPool(32);
        long start = System.nanoTime();
        int peak = 0;
        try {
            for (int offset = 0; offset < tokens.size(); offset += 32) {
                var wave = new ArrayList<Future<Integer>>();
                for (String token : tokens.subList(offset, Math.min(tokens.size(), offset + 32)))
                    wave.add(executor.submit(() -> client.send(
                            HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/runtime-probe/work"))
                                    .header("Authorization", "Bearer " + token).timeout(Duration.ofSeconds(10)).GET()
                                    .build(), HttpResponse.BodyHandlers.discarding()).statusCode()));
                for (var response : wave) {
                    assertEquals(200, response.get(15, TimeUnit.SECONDS));
                    peak = Math.max(peak, pool.getHikariPoolMXBean().getTotalConnections());
                }
            }
        } finally {
            executor.shutdownNow();
        }
        assertTrue(peak <= 12);
        assertTrue(pool.getHikariPoolMXBean().getThreadsAwaitingConnection() == 0);
        Path report = Path.of("..", ".quality-reports", "r27-http-load.json");
        Files.createDirectories(report.getParent());
        Files.writeString(report,
                "{\"accounts\":1000,\"requests\":1000,\"concurrency\":32,\"ok\":1000,\"elapsedMillis\":" +
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) + ",\"poolPeak\":" + peak +
                        ",\"poolLimit\":12,\"tomcatThreadLimit\":64}\n");
    }
}
