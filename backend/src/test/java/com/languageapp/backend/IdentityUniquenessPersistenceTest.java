package com.languageapp.backend;

import com.languageapp.backend.config.*;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.enums.*;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.scheduler.*;
import com.languageapp.backend.security.*;
import com.languageapp.backend.service.*;
import com.languageapp.backend.dto.request.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="IDENTITY_UNIQUENESS_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_identity_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties = {"spring.datasource.url=${IDENTITY_UNIQUENESS_TEST_DATABASE_URL}", "spring.jpa.hibernate" +
        ".ddl-auto=validate", "spring.jpa.show-sql=false",
        "jwt.secret=U2VjdXJpdHkgZm91bmRhdGlvbnMgdGVzdCBvbmx5IHNpZ25pbmcga2V5IG5vdCBmb3IgZGVwbG95bWVudCE="})
class IdentityUniquenessPersistenceTest {
    @Autowired
    EntityManager em;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    PlatformTransactionManager manager;
    @Autowired
    IdentityUniquenessSchema schema;
    @Autowired
    UserRepository users;
    @Autowired
    CourseRepository courses;
    @Autowired
    AuthenticationService auth;
    @Autowired
    FederatedIdentityService oauth;
    @Autowired
    UserService profiles;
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
    ChallengeScheduler scheduler;
    TransactionTemplate tx;

    @BeforeEach
    void setup() {
        tx = new TransactionTemplate(manager);
    }

    String key() {
        return UUID.randomUUID().toString();
    }

    User user(String email, String name, String tag, Role role) {
        User u = new User();
        u.setEmail(email);
        u.setName(name);
        u.setUserTag(tag);
        u.setRole(role);
        return users.saveAndFlush(u);
    }

    void course() {
        tx.executeWithoutResult(s -> {
            if (courses.findByLanguageCode("en").isEmpty()) {
                Course c = new Course();
                c.setLanguageCode("en");
                c.setLanguageName("English");
                c.setDefaultCourse(true);
                em.persist(c);
            }
        });
    }

    RegisterRequest request(String email, String name) {
        RegisterRequest r = new RegisterRequest();
        r.setEmail(email);
        r.setName(name);
        r.setPassword("StrongPassword123!");
        r.setRole(Role.STUDENT);
        r.setAcceptTerms(true);
        r.setCourseCode("en");
        return r;
    }

    @Test
    void canonicalEmailRejectsRawCaseAndSpaceVariantsWithoutRewritingTheExistingRow() {
        String email = key() + "@Example.TEST";
        User u = tx.execute(s -> user(" " + email + " ", key(), "1234", Role.STUDENT));
        assertThrows(DataIntegrityViolationException.class,
                () -> tx.executeWithoutResult(s -> user(email.toLowerCase(Locale.ROOT), key(), "4321", Role.STUDENT)));
        assertEquals(" " + email + " ",
                jdbc.queryForObject("select email from users where user_id=?", String.class, u.getUserId()));
        tx.executeWithoutResult(s -> {
            assertEquals(u.getUserId(), users.findByEmail(email.toLowerCase(Locale.ROOT)).orElseThrow().getUserId());
            assertTrue(users.existsByEmail(" " + email.toUpperCase(Locale.ROOT) + " "));
            assertTrue(users.existsByEmailIgnoreCase(email));
            assertEquals(u.getUserId(), users.findByEmailForAuthentication(email).orElseThrow().getUserId());
            assertEquals(u.getUserId(), users.findAccessState(email).orElseThrow().userId());
        });
    }

    @Test
    void nameTagIsUniqueWithTrimButDifferentCaseOrTagIsAllowed() {
        String name = "Name" + key();
        tx.executeWithoutResult(s -> user(key() + "@test.dev", " " + name + " ", "1234", Role.STUDENT));
        assertThrows(DataIntegrityViolationException.class,
                () -> tx.executeWithoutResult(s -> user(key() + "@test.dev", name, "1234", Role.STUDENT)));
        tx.executeWithoutResult(s -> {
            user(key() + "@test.dev", name, "4321", Role.STUDENT);
            user(key() + "@test.dev", name.toUpperCase(Locale.ROOT), "1234", Role.STUDENT);
        });
        assertTrue(users.findByNameAndUserTag(name, "1234").isPresent());
    }

    @ParameterizedTest
    @ValueSource(strings = {"DELETED", "LEGACY_ANONYMIZED"})
    void deletedAccountsMayShareAnonymizedNamesAndCannotShadowSocialLookup(String kind) {
        String name = key();
        tx.executeWithoutResult(s -> {
            for (int i = 0; i < 2; i++) {
                User deleted = user(key() + "@test.dev", name, i == 0 ? "0000" : "0001",
                        kind.equals("DELETED") ? Role.DELETED : Role.STUDENT);
                deleted.setActive(false);
                if (kind.equals("LEGACY_ANONYMIZED")) deleted.setPasswordHash("DELETED");
                em.flush();
                deleted.setUserTag("0000");
                em.flush();
            }
        });
        assertFalse(users.existsByNameAndUserTag(name, "0000"));
        assertTrue(users.findByNameAndUserTag(name, "0000").isEmpty());
        User active = tx.execute(s -> user(key() + "@test.dev", name, "0000", Role.STUDENT));
        assertEquals(active.getUserId(), users.findByNameAndUserTag(name, "0000").orElseThrow().getUserId());
    }

    @Test
    void inactiveCredentialAndOAuthAccountsStillReserveTheirNameTag() {
        for (String password : Arrays.asList(null, "bcrypt-placeholder")) {
            String name = key();
            tx.executeWithoutResult(s -> {
                User u = user(key() + "@test.dev", name, "1234", Role.STUDENT);
                u.setPasswordHash(password);
                u.setActive(false);
            });
            assertThrows(DataIntegrityViolationException.class,
                    () -> tx.executeWithoutResult(s -> user(key() + "@test.dev", name, "1234", Role.STUDENT)));
            assertTrue(users.existsByNameAndUserTag(name, "1234"));
        }
    }

    @Test
    void registrationLoginAndResetShareCanonicalEmailAndSixCharacterFriendCode() {
        course();
        String id = key();
        var result = auth.register(request(" " + id + "@Example.TEST ", "  New name  "));
        assertEquals(id + "@example.test", result.responseDto().getEmail());
        assertEquals("New name", result.responseDto().getName());
        assertTrue(result.responseDto().getFriendCode().matches("[A-Z2-9]{3}-[A-Z2-9]{3}"));
        LoginRequest login = new LoginRequest();
        login.setEmail(" " + id.toUpperCase(Locale.ROOT) + "@EXAMPLE.TEST ");
        login.setPassword("StrongPassword123!");
        assertEquals(result.responseDto().getUserId(), auth.authenticate(login).responseDto().getUserId());
        auth.requestPasswordReset(" " + id.toUpperCase(Locale.ROOT) + "@EXAMPLE.TEST ");
        verify(mail).sendPasswordResetEmail(eq(id + "@example.test"), anyString());
    }

    @Test
    void oauthCaseVariantNeverLinksOrDuplicatesTheExistingLocalAccount() {
        course();
        String id = key();
        var created = auth.register(request(id + "@example.test", "Local"));
        var failure = assertThrows(org.springframework.security.oauth2.core.OAuth2AuthenticationException.class,
                () -> oauth.bind(new OAuthClaims(AuthProvider.GOOGLE, key(),
                        " " + id.toUpperCase(Locale.ROOT) + "@EXAMPLE.TEST ", "Provider", null)));
        assertEquals("email_in_use", failure.getError().getErrorCode());
        assertEquals(0, jdbc.queryForObject("select count(*) from oauth_identities where user_id=?", Integer.class,
                created.responseDto().getUserId()));
    }

    @Test
    void oauthEnrollmentUsesTheSameNameEmailAndCodePolicy() {
        course();
        String id = key();
        var bound = oauth.bind(
                new OAuthClaims(AuthProvider.GOOGLE, key(), " " + id + "@EXAMPLE.TEST ", " Provider ", null));
        User u = users.findById(bound.userId()).orElseThrow();
        assertEquals(id + "@example.test", u.getEmail());
        assertEquals("Provider", u.getName());
        assertTrue(u.getFriendCode().matches("[A-Z2-9]{3}-[A-Z2-9]{3}"));
    }

    @Test
    void concurrentCanonicalRegistrationsYieldOneCompleteAccount() throws Exception {
        course();
        String id = key();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Callable<Boolean> first = () -> {
                start.await();
                try {
                    auth.register(request(id + "@Example.TEST", "Race"));
                    return true;
                } catch (com.languageapp.backend.exception.BadRequestException expected) {
                    return false;
                }
            };
            Callable<Boolean> second = () -> {
                start.await();
                try {
                    auth.register(request(" " + id + "@example.test ", "Race"));
                    return true;
                } catch (com.languageapp.backend.exception.BadRequestException expected) {
                    return false;
                }
            };
            Future<Boolean> a = pool.submit(first), b = pool.submit(second);
            start.countDown();
            assertNotEquals(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
            assertEquals(1, jdbc.queryForObject("select count(*) from users where lower(btrim(email))=?", Integer.class,
                    id + "@example.test"));
            assertEquals(1, jdbc.queryForObject(
                    "select count(*) from verification_tokens t join users u on u.user_id=t.user_id where u.email=?",
                    Integer.class, id + "@example.test"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void allocatorLockWaitsForCommitAndThenSeesTheReservedCode() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        CountDownLatch entered = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger waiterPid = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicReference<Future<Boolean>> waiting =
                new java.util.concurrent.atomic.AtomicReference<>();
        String email = key() + "@test.dev", code = key().substring(0, 8);
        try {
            tx.executeWithoutResult(status -> {
                users.lockIdentityAllocation();
                User first = user(email, key(), "1234", Role.STUDENT);
                first.setFriendCode(code);
                em.flush();
                int owner = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
                waiting.set(pool.submit(() -> tx.execute(s2 -> {
                    waiterPid.set(jdbc.queryForObject("select pg_backend_pid()", Integer.class));
                    entered.countDown();
                    users.lockIdentityAllocation();
                    return users.existsByFriendCode(code);
                })));
                try {
                    assertTrue(entered.await(2, TimeUnit.SECONDS));
                    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                    boolean blocked = false;
                    while (System.nanoTime() < until) {
                        blocked = Boolean.TRUE.equals(
                                jdbc.queryForObject("select ?=any(pg_blocking_pids(?))", Boolean.class, owner,
                                        waiterPid.get()));
                        if (blocked) break;
                        Thread.sleep(10);
                    }
                    assertTrue(blocked, "allocator must wait on the other database transaction");
                    assertFalse(waiting.get().isDone());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(interrupted);
                }
            });
            assertTrue(waiting.get().get(10, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"email", "name_tag"})
    void conflictingLegacyDataStopsUpgradeWithoutChangingRows(String kind) throws Exception {
        String index = kind.equals("email") ? "uk_r16_email_key" : "uk_r16_name_tag";
        String id = key();
        jdbc.execute("drop index " + index);
        List<UUID> ids = new ArrayList<>();
        try {
            tx.executeWithoutResult(s -> {
                ids.add(user(id + "@Example.TEST", id, "1234", Role.STUDENT).getUserId());
                ids.add(user(kind.equals("email") ? " " + id + "@example.test " : key() + "@test.dev",
                        kind.equals("email") ? key() : " " + id + " ", "1234", Role.STUDENT).getUserId());
            });
            var before = jdbc.queryForList(
                    "select user_id,email,name,user_tag from users where user_id in (?,?) order by user_id", ids.get(0),
                    ids.get(1));
            assertThrows(IllegalStateException.class, schema::install);
            assertEquals(1L, schema.inventory().get(kind));
            assertEquals(before, jdbc.queryForList(
                    "select user_id,email,name,user_tag from users where user_id in (?,?) order by user_id", ids.get(0),
                    ids.get(1)));
        } finally {
            for (UUID idToDelete : ids) jdbc.update("delete from users where user_id=?", idToDelete);
            schema.install();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"nonunique_email", "wrong_email", "wrong_name", "wrong_predicate"})
    void namedButIncorrectIndexesFailClosed(String kind) throws Exception {
        String index = kind.endsWith("email") ? "uk_r16_email_key" : "uk_r16_name_tag";
        jdbc.execute("drop index " + index);
        try {
            jdbc.execute(switch (kind) {
                case "nonunique_email" -> "create index uk_r16_email_key on users(lower(btrim(email)))";
                case "wrong_email" -> "create unique index uk_r16_email_key on users(email)";
                case "wrong_name" ->
                        "create unique index uk_r16_name_tag on users(user_id,user_tag) where role<>'DELETED'";
                default -> "create unique index uk_r16_name_tag on users(btrim(name),user_tag) where role='ADMIN'";
            });
            assertThrows(IllegalStateException.class, schema::install);
        } finally {
            jdbc.execute("drop index " + index);
            schema.install();
        }
    }

    @Test
    void repeatedInstallIsIdempotentAndPreservesIdentitySpelling() throws Exception {
        User u = tx.execute(s -> user(" " + key() + "@Example.TEST ", " Kept ", "1234", Role.STUDENT));
        schema.install();
        schema.install();
        assertEquals(u.getEmail(),
                jdbc.queryForObject("select email from users where user_id=?", String.class, u.getUserId()));
    }
}
