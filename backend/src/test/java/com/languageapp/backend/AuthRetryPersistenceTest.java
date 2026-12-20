package com.languageapp.backend;

import com.languageapp.backend.config.DataSeeder;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.observability.*;
import com.languageapp.backend.scheduler.*;
import com.languageapp.backend.security.*;
import com.languageapp.backend.service.*;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockCookie;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named="AUTH_RETRY_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_auth_retry_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties = {"spring.datasource.url=${AUTH_RETRY_TEST_DATABASE_URL}", "spring.jpa.hibernate" +
        ".ddl-auto=validate", "spring.jpa.show-sql=false",
        "jwt.secret=U2VjdXJpdHkgZm91bmRhdGlvbnMgdGVzdCBvbmx5IHNpZ25pbmcga2V5IG5vdCBmb3IgZGVwbG95bWVudCE="})
@Import(AuthRetryPersistenceTest.Probe.class)
class AuthRetryPersistenceTest {
    @Autowired
    RequestDiagnosticsFilter diagnostics;
    @Autowired
    RefreshTokenService sessions;
    @Autowired
    JwtService jwt;
    @Autowired
    Environment environment;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    EntityManager em;
    @Autowired
    PlatformTransactionManager manager;
    @Autowired
    PasswordEncoder passwords;
    @Autowired
    WebApplicationContext context;
    @MockitoBean
    DataSeeder seeder;
    @MockitoBean
    EmailService mail;
    @MockitoBean
    SseService sse;
    @MockitoBean
    ImageStorageService images;
    @MockitoBean
    AssignmentExpiryScheduler expiry;
    @MockitoBean
    ChallengeScheduler challenges;
    MockMvc mvc;
    User user;
    RefreshTokenService.Session session;
    UUID effect;

    @BeforeEach
    void setup() {
        user = new TransactionTemplate(manager).execute(status -> {
            String key = UUID.randomUUID().toString().substring(0, 8);
            var course = new Course();
            course.setLanguageCode(key);
            course.setLanguageName("Retry fixture");
            em.persist(course);
            var account = new User();
            account.setName(key);
            account.setEmail(key + "@example.test");
            account.setRole(Role.STUDENT);
            account.setVerified(true);
            account.setActiveCourse(course);
            account.setPasswordHash(passwords.encode("Retry-fixture-password"));
            em.persist(account);
            return account;
        });
        session = sessions.createSession(user.getUserId());
        jdbc.execute("create table if not exists auth_retry_effects(id uuid primary key, executions integer not null)");
        effect = UUID.randomUUID();
        jdbc.update("insert into auth_retry_effects values (?,0)", effect);
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(diagnostics).apply(springSecurity()).build();
    }

    String token(boolean expired) {
        if (!expired) return jwt.generateSessionToken(
                org.springframework.security.core.userdetails.User.withUsername(user.getEmail()).password("unused")
                        .roles("STUDENT").build(), session.id());
        var key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(environment.getRequiredProperty("jwt.secret")));
        return Jwts.builder().subject(user.getEmail()).claim("sid", session.id().toString())
                .issuedAt(Date.from(Instant.now().minusSeconds(120)))
                .expiration(Date.from(Instant.now().minusSeconds(60))).signWith(key).compact();
    }

    int effects() {
        return jdbc.queryForObject("select executions from auth_retry_effects where id=?", Integer.class, effect);
    }

    String path() {
        return "/api/exercises/r29-probes/" + effect;
    }

    // Test-only durable side effect proves the difference between rejection before and after handler execution.
    @RestController
    static class Probe {
        private final JdbcTemplate jdbc;

        Probe(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @PostMapping("/api/exercises/r29-probes/{id}")
        int change(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean rejectAfterWrite) {
            jdbc.update("update auth_retry_effects set executions=executions+1 where id=?", id);
            if (rejectAfterWrite) throw new BadCredentialsException("Business credential rejected");
            return 1;
        }
    }

    @Test
    void expiredAccessRejectsBeforeWriteAndRefreshAllowsOneExecution() throws Exception {
        mvc.perform(
                        post(path()).header("Authorization", "Bearer " + token(true)).header("Origin", "http" +
                                "://localhost:5173"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(ApiErrors.AUTH_REJECTION_HEADER, ApiErrors.BEFORE_HANDLER))
                .andExpect(header().string("Access-Control-Expose-Headers",
                        org.hamcrest.Matchers.containsString(ApiErrors.AUTH_REJECTION_HEADER)));
        assertEquals(0, effects());
        var refreshed = mvc.perform(post("/api/auth/refresh").header("Origin", "http://localhost:5173")
                        .cookie(new MockCookie("refreshToken", session.rawToken())))
                .andExpect(status().isOk()).andReturn();
        String fresh = tools.jackson.databind.json.JsonMapper.builder().build()
                .readTree(refreshed.getResponse().getContentAsString()).get("accessToken").asText();
        mvc.perform(post(path()).header("Authorization", "Bearer " + fresh)).andExpect(status().isOk())
                .andExpect(header().doesNotExist(ApiErrors.AUTH_REJECTION_HEADER));
        assertEquals(1, effects());
    }

    @Test
    void business401AfterDurableWriteDoesNotCertifyNonExecution() throws Exception {
        mvc.perform(post(path()).param("rejectAfterWrite", "true").header("Authorization", "Bearer " + token(false)))
                .andExpect(status().isUnauthorized()).andExpect(header().doesNotExist(ApiErrors.AUTH_REJECTION_HEADER));
        assertEquals(1, effects());
        assertTrue(sessions.isSessionActive(session.id(), user.getEmail()));
    }

    @Test
    void revokedSessionIsRejectedBeforeWriteAndCannotBeRefreshed() throws Exception {
        String old = token(false);
        sessions.deleteByRawToken(session.rawToken());
        mvc.perform(post(path()).header("Authorization", "Bearer " + old)).andExpect(status().isUnauthorized())
                .andExpect(header().string(ApiErrors.AUTH_REJECTION_HEADER, ApiErrors.BEFORE_HANDLER));
        mvc.perform(post("/api/auth/refresh").header("Origin", "http://localhost:5173")
                        .cookie(new MockCookie("refreshToken", session.rawToken())))
                .andExpect(status().isBadRequest());
        assertEquals(0, effects());
    }

    @Test
    void verification403IsNotAnAuthenticationReplaySignal() throws Exception {
        String access = token(false);
        new TransactionTemplate(manager).executeWithoutResult(
                status -> em.find(User.class, user.getUserId()).setVerified(false));
        mvc.perform(post(path()).header("Authorization", "Bearer " + access)).andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(ApiErrors.AUTH_REJECTION_HEADER));
        assertEquals(0, effects());
    }

    @Test
    void unqualifiedSecurityEntryPointDoesNotPromiseThatAnyHandlerIsReplaySafe() throws Exception {
        mvc.perform(post(path())).andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist(ApiErrors.AUTH_REJECTION_HEADER));
        assertEquals(0, effects());
    }
}
