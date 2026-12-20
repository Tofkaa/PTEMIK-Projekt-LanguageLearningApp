package com.languageapp.backend;

import com.languageapp.backend.config.*;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.scheduler.*;
import com.languageapp.backend.security.*;
import com.languageapp.backend.service.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.WebApplicationContext;

import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named="DOMAIN_UNIQUENESS_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_uniqueness_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties = {"spring.datasource.url=${DOMAIN_UNIQUENESS_TEST_DATABASE_URL}", "spring.jpa.hibernate" +
        ".ddl-auto=validate", "spring.jpa.show-sql=false",
        "jwt.secret=U2VjdXJpdHkgZm91bmRhdGlvbnMgdGVzdCBvbmx5IHNpZ25pbmcga2V5IG5vdCBmb3IgZGVwbG95bWVudCE="})
@Import(DomainUniquenessPersistenceTest.Probe.class)
class DomainUniquenessPersistenceTest {
    @Autowired
    EntityManager em;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    PlatformTransactionManager manager;
    @Autowired
    DomainUniquenessSchema schema;
    @Autowired
    VocabularyService vocabulary;
    @Autowired
    StudentVocabularyRepository words;
    @Autowired
    RefreshTokenService sessions;
    @Autowired
    JwtService jwt;
    @Autowired
    WebApplicationContext context;
    @MockitoBean
    DataSeeder seeder;
    @MockitoBean
    EmailService mail;
    @MockitoBean
    ImageStorageService images;
    @MockitoBean
    SseService sse;
    @MockitoBean
    SharedDictionaryService translations;
    @MockitoBean
    AssignmentExpiryScheduler expiry;
    @MockitoBean
    ChallengeScheduler scheduler;
    TransactionTemplate tx;

    record Fixture(User user, User other, Course course, Course otherCourse, Lesson lesson, Lesson otherLesson,
                   Achievement award) {
        Scope scope() {
            return new Scope(lesson.getLessonId(), award.getAchievementId(), course.getCourseId(), other.getUserId());
        }
    }

    record Scope(UUID lesson, UUID award, UUID course, UUID other) {
    }

    enum Kind {
        PROGRESS("uk_r36_progress_level", "progress"), AWARD("uk_r36_user_achievement", "user_achievements"),
        VOCAB("uk_r36_vocab_key", "student_vocabulary"), FRIEND("uk_r36_friend_pair", "friendships");
        final String index, table;

        Kind(String index, String table) {
            this.index = index;
            this.table = table;
        }
    }

    @BeforeEach
    void setup() {
        tx = new TransactionTemplate(manager);
        reset(sse, translations);
    }

    User user(Course c) {
        User u = new User();
        u.setEmail(UUID.randomUUID() + "@example.test");
        u.setName("Unique");
        u.setRole(Role.STUDENT);
        u.setVerified(true);
        u.setActiveCourse(c);
        em.persist(u);
        return u;
    }

    Fixture fixture() {
        return tx.execute(status -> {
            Course c = new Course();
            c.setLanguageCode(UUID.randomUUID().toString().substring(0, 8));
            c.setLanguageName("Unique");
            em.persist(c);
            Course other = new Course();
            other.setLanguageCode(UUID.randomUUID().toString().substring(0, 8));
            other.setLanguageName("Other");
            em.persist(other);
            LessonTopic topic = new LessonTopic();
            topic.setName("Unique");
            topic.setCourse(c);
            em.persist(topic);
            Lesson lesson = new Lesson();
            lesson.setTitle("Unique");
            lesson.setTopic(topic);
            em.persist(lesson);
            Lesson second = new Lesson();
            second.setTitle("Other");
            second.setTopic(topic);
            em.persist(second);
            Achievement award = new Achievement();
            award.setName("Unique prize");
            em.persist(award);
            return new Fixture(user(c), user(c), c, other, lesson, second, award);
        });
    }

    static void insert(JdbcTemplate jdbc, Kind kind, Scope scope, UUID actor, boolean reverse, String word,
            String level) {
        switch (kind) {
            case PROGRESS -> jdbc.update(
                    "insert into progress(progress_id,user_id,lesson_id,completed_difficulty,is_completed," +
                            "highest_score) values (?,?,?,?,true,60)",
                    UUID.randomUUID(), actor, scope.lesson(), level);
            case AWARD -> jdbc.update(
                    "insert into user_achievements(user_achievement_id,user_id,achievement_id,achieved_at," +
                            "feedback_enabled) values (?,?,?,current_timestamp,false)",
                    UUID.randomUUID(), actor, scope.award());
            case VOCAB -> jdbc.update(
                    "insert into student_vocabulary(vocabulary_id,user_id,course_id,word,translation,srs_level," +
                            "first_seen_at,next_practice_at) values (?,?,?,?,?,4,current_timestamp," +
                            "current_timestamp+interval '10 days')",
                    UUID.randomUUID(), actor, scope.course(), word, "Existing translation");
            case FRIEND -> jdbc.update(
                    "insert into friendships(friendship_id,user_id,friend_id,status,created_at) values (?,?,?," +
                            "'PENDING',current_timestamp)",
                    UUID.randomUUID(), reverse ? scope.other() : actor, reverse ? actor : scope.other());
        }
    }

    void insert(Fixture f, Kind kind, boolean reverse, String word, String level) {
        insert(jdbc, kind, f.scope(), f.user().getUserId(), reverse, word, level);
    }

    int count(Fixture f, Kind kind) {
        return jdbc.queryForObject("select count(*) from " + kind.table + " where user_id=?", Integer.class,
                f.user().getUserId());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"EASY", "MEDIUM", "HARD"})
    void progressIsUniquePerUserLessonAndLevelIncludingLegacyNull(String level) {
        Fixture f = fixture();
        tx.executeWithoutResult(status -> insert(f, Kind.PROGRESS, false, "word", level));
        assertThrows(DataIntegrityViolationException.class,
                () -> tx.executeWithoutResult(status -> insert(f, Kind.PROGRESS, false, "word", level)));
        tx.executeWithoutResult(status -> {
            insert(jdbc, Kind.PROGRESS,
                    new Scope(f.otherLesson().getLessonId(), f.award().getAchievementId(), f.course().getCourseId(),
                            f.other().getUserId()), f.user().getUserId(), false, "word", level);
            insert(jdbc, Kind.PROGRESS, f.scope(), f.other().getUserId(), false, "word", level);
            insert(f, Kind.PROGRESS, false, "word", level == null ? "EASY" : null);
        });
        assertEquals(3, count(f, Kind.PROGRESS));
    }

    @Test
    void awardsCannotDuplicateAnAlreadyPresentedOrReadTrophy() {
        Fixture f = fixture();
        tx.executeWithoutResult(status -> {
            insert(f, Kind.AWARD, false, "word", "EASY");
            jdbc.update(
                    "update user_achievements set presented_at=current_timestamp,read_at=current_timestamp where " +
                            "user_id=?",
                    f.user().getUserId());
        });
        assertThrows(DataIntegrityViolationException.class,
                () -> tx.executeWithoutResult(status -> insert(f, Kind.AWARD, false, "word", "EASY")));
        tx.executeWithoutResult(
                status -> insert(jdbc, Kind.AWARD, f.scope(), f.other().getUserId(), false, "word", "EASY"));
        assertEquals(1, count(f, Kind.AWARD));
    }

    @Test
    void wordUniquenessUsesCaseSpacesAndNfcWithoutMergingUsersOrCourses() {
        Fixture f = fixture();
        tx.executeWithoutResult(status -> insert(f, Kind.VOCAB, false, " Café ", "EASY"));
        for (String variant : List.of("café", "CAFE\u0301", " CAFÉ "))
            assertThrows(DataIntegrityViolationException.class,
                    () -> tx.executeWithoutResult(status -> insert(f, Kind.VOCAB, false, variant, "EASY")));
        tx.executeWithoutResult(status -> {
            insert(jdbc, Kind.VOCAB, f.scope(), f.other().getUserId(), false, "café", "EASY");
            insert(jdbc, Kind.VOCAB,
                    new Scope(f.lesson().getLessonId(), f.award().getAchievementId(), f.otherCourse().getCourseId(),
                            f.other().getUserId()), f.user().getUserId(), false, "café", "EASY");
        });
        assertEquals(2, count(f, Kind.VOCAB));
    }

    @Test
    void canonicalLookupsReuseLegacyDecomposedWordsAndKeepTheirSrsState() {
        Fixture f = fixture();
        tx.executeWithoutResult(status -> insert(f, Kind.VOCAB, false, " Cafe\u0301 ", "EASY"));
        var found = vocabulary.lookupAndSaveWord(f.user().getEmail(), "CAFÉ", "DICTIONARY", f.course().getCourseId());
        assertFalse(found.isNewAddition());
        assertEquals(4, found.getSrsLevel());
        verifyNoInteractions(translations);
        vocabulary.addKnownWordsBatch(f.user().getEmail(), List.of(" CAFÉ ", "cafe\u0301"), f.course().getCourseId());
        verifyNoInteractions(translations);
        assertEquals(1, count(f, Kind.VOCAB));
        assertEquals(found.getVocabularyId(),
                words.findByUser_UserIdAndCourse_CourseIdAndWordIgnoreCase(f.user().getUserId(),
                        f.course().getCourseId(), "café").orElseThrow().getVocabularyId());
        assertEquals(1, words.findLookupWords(f.user().getUserId(), f.course().getCourseId(), List.of("café")).size());
    }

    @Test
    void friendshipIsOneUnorderedPairAndCannotPointToItself() {
        Fixture f = fixture();
        tx.executeWithoutResult(status -> insert(f, Kind.FRIEND, false, "word", "EASY"));
        assertThrows(DataIntegrityViolationException.class,
                () -> tx.executeWithoutResult(status -> insert(f, Kind.FRIEND, true, "word", "EASY")));
        jdbc.update("update friendships set status='ACCEPTED' where user_id=?", f.user().getUserId());
        assertThrows(DataIntegrityViolationException.class,
                () -> tx.executeWithoutResult(status -> insert(f, Kind.FRIEND, false, "word", "EASY")));
        var self = new Scope(f.lesson().getLessonId(), f.award().getAchievementId(), f.course().getCourseId(),
                f.user().getUserId());
        assertThrows(DataIntegrityViolationException.class, () -> tx.executeWithoutResult(
                status -> insert(jdbc, Kind.FRIEND, self, f.user().getUserId(), false, "word", "EASY")));
    }

    void awaitBlocked(Future<?> waiter) {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < until) {
            jdbc.execute("select pg_stat_clear_snapshot()");
            Integer blocked = jdbc.queryForObject(
                    "select count(*) from pg_stat_activity where datname=current_database() and pid<>pg_backend_pid()" +
                            " and cardinality(pg_blocking_pids(pid))>0",
                    Integer.class);
            if (blocked != null && blocked > 0) return;
            if (waiter.isDone()) fail("Expected the second insert to wait on the uniqueness guard");
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }
        }
        fail("Expected a real PostgreSQL lock waiter");
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void concurrentRawWritersCannotBypassTheGuardEvenWithoutServiceLocks(Kind kind) throws Exception {
        Fixture f = fixture();
        var pool = Executors.newSingleThreadExecutor();
        var loser = new AtomicReference<Future<Boolean>>();
        try {
            tx.executeWithoutResult(status -> {
                insert(f, kind, false, "Café", "EASY");
                loser.set(pool.submit(() -> {
                    try {
                        tx.executeWithoutResult(other -> insert(f, kind, kind == Kind.FRIEND, " CAFE\u0301 ", "EASY"));
                        return true;
                    } catch (DataIntegrityViolationException expected) {
                        Throwable cause = expected;
                        while (cause != null && !(cause instanceof SQLException)) cause = cause.getCause();
                        assertNotNull(cause);
                        assertEquals("23505", ((SQLException) cause).getSQLState());
                        return false;
                    }
                }));
                awaitBlocked(loser.get());
            });
            assertFalse(loser.get().get(15, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, count(f, kind));
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void legacyDuplicatesBlockInstallationWithoutDeletingOrMergingThem(Kind kind) {
        Fixture f = fixture();
        tx.executeWithoutResult(status -> {
            jdbc.execute("drop index " + kind.index);
            insert(f, kind, false, "Café", "EASY");
            insert(f, kind, kind == Kind.FRIEND, " CAFE\u0301 ", "EASY");
            var error = assertThrows(IllegalStateException.class, () -> schema.install());
            assertTrue(error.getMessage().contains("preflight failed"));
            assertEquals(2, jdbc.queryForObject("select count(*) from " + kind.table + " where " +
                            (kind == Kind.FRIEND ? "(user_id=? or friend_id=?)" : "user_id=?"), Integer.class,
                    kind == Kind.FRIEND ? new Object[]{f.user().getUserId(), f.user().getUserId()} :
                            new Object[]{f.user().getUserId()}));
            status.setRollbackOnly();
        });
        assertEquals(0, count(f, kind));
    }

    enum InvalidIndex {NON_UNIQUE, PARTIAL, WRONG_COLUMNS, DISTINCT_NULLS}

    @ParameterizedTest
    @EnumSource(InvalidIndex.class)
    void existingIndexNamesDoNotCountAsProtectionWhenTheirDefinitionIsWrong(InvalidIndex kind) {
        tx.executeWithoutResult(status -> {
            jdbc.execute("drop index uk_r36_progress_level");
            jdbc.execute(switch (kind) {
                case NON_UNIQUE ->
                        "create index uk_r36_progress_level on progress(user_id,lesson_id,completed_difficulty)";
                case PARTIAL ->
                        "create unique index uk_r36_progress_level on progress(user_id,lesson_id," +
                                "completed_difficulty) nulls not distinct where is_completed=true";
                case WRONG_COLUMNS ->
                        "create unique index uk_r36_progress_level on progress(progress_id) nulls not distinct";
                case DISTINCT_NULLS ->
                        "create unique index uk_r36_progress_level on progress(user_id,lesson_id,completed_difficulty)";
            });
            assertThrows(IllegalStateException.class, () -> schema.install());
            status.setRollbackOnly();
        });
    }

    @Test
    void installationIsRepeatableAndSerializesConcurrentInstallers() throws Exception {
        Fixture f = fixture();
        tx.executeWithoutResult(status -> insert(f, Kind.PROGRESS, false, "word", "EASY"));
        Long before = jdbc.queryForObject("select 'uk_r36_progress_level'::regclass::oid::bigint", Long.class);
        var pool = Executors.newFixedThreadPool(2);
        var go = new CountDownLatch(1);
        Callable<Boolean> install = () -> {
            assertTrue(go.await(10, TimeUnit.SECONDS));
            schema.install();
            return true;
        };
        try {
            var first = pool.submit(install);
            var second = pool.submit(install);
            go.countDown();
            assertTrue(first.get(15, TimeUnit.SECONDS));
            assertTrue(second.get(15, TimeUnit.SECONDS));
        } finally {
            go.countDown();
            pool.shutdownNow();
        }
        assertEquals(before, jdbc.queryForObject("select 'uk_r36_progress_level'::regclass::oid::bigint", Long.class));
        assertEquals(1, count(f, Kind.PROGRESS));
        assertTrue(schema.inventory().values().stream().allMatch(value -> value == 0));
    }

    @Test
    void aLegacySelfFriendshipStopsPreflightWithoutRemovingTheRow() {
        Fixture f = fixture();
        tx.executeWithoutResult(status -> {
            jdbc.execute("alter table friendships drop constraint ck_r36_friend_not_self");
            var self = new Scope(f.lesson().getLessonId(), f.award().getAchievementId(), f.course().getCourseId(),
                    f.user().getUserId());
            insert(jdbc, Kind.FRIEND, self, f.user().getUserId(), false, "word", "EASY");
            assertThrows(IllegalStateException.class, () -> schema.install());
            assertEquals(1, count(f, Kind.FRIEND));
            status.setRollbackOnly();
        });
        assertEquals(0, count(f, Kind.FRIEND));
    }

    @Test
    void anUnrelatedCheckWithTheExpectedNameDoesNotPassVerification() {
        tx.executeWithoutResult(status -> {
            jdbc.execute("alter table friendships drop constraint ck_r36_friend_not_self");
            jdbc.execute("alter table friendships add constraint ck_r36_friend_not_self check(true)");
            assertThrows(IllegalStateException.class, () -> schema.install());
            status.setRollbackOnly();
        });
    }

    @Test
    void theCanonicalVocabularyPredicateUsesTheUniqueIndexWithRealisticWordCounts() {
        Fixture f = fixture();
        tx.executeWithoutResult(status -> insert(f, Kind.VOCAB, false, " Cafe\u0301 ", "EASY"));
        jdbc.update(
                "insert into student_vocabulary(vocabulary_id,user_id,course_id,word,translation,srs_level," +
                        "first_seen_at,next_practice_at) " +
                        "select gen_random_uuid(),?,?,'word-'||g,'meaning',0,current_timestamp,current_timestamp from" +
                        " generate_series(1,5000) g",
                f.user().getUserId(), f.course().getCourseId());
        jdbc.execute("analyze student_vocabulary");
        String plan = jdbc.queryForObject(
                "explain (analyze,buffers,format json) select vocabulary_id from student_vocabulary " +
                        "where user_id=? and course_id=? and cast(normalize(lower(trim(word))) as varchar)=?",
                String.class,
                f.user().getUserId(), f.course().getCourseId(), "café");
        assertTrue(plan.contains("uk_r36_vocab_key"), plan);
        assertEquals(1,
                words.findLookupWordSnapshots(f.user().getUserId(), f.course().getCourseId(), List.of("café")).size());
    }

    @Test
    void verificationAfterInstallationDoesNotWaitForApplicationWrites() throws Exception {
        Fixture f = fixture();
        var pool = Executors.newSingleThreadExecutor();
        try {
            tx.executeWithoutResult(status -> {
                insert(f, Kind.PROGRESS, false, "word", "EASY");
                try {
                    assertTrue(pool.submit(() -> {
                        schema.install();
                        return true;
                    }).get(3, TimeUnit.SECONDS));
                } catch (Exception failure) {
                    throw new RuntimeException(failure);
                }
            });
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, count(f, Kind.PROGRESS));
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void aDuplicateWriteHasTheExisting409ContractWithoutSqlOrIdentityDetails(Kind kind) throws Exception {
        Fixture f = fixture();
        tx.executeWithoutResult(status -> insert(f, kind, false, "Café", "EASY"));
        var session = sessions.createSession(f.user().getUserId());
        String token = jwt.generateSessionToken(
                org.springframework.security.core.userdetails.User.withUsername(f.user().getEmail()).password("unused")
                        .roles("STUDENT").build(), session.id());
        String payload =
                "{\"lesson\":\"" + f.lesson().getLessonId() + "\",\"award\":\"" + f.award().getAchievementId() +
                        "\",\"course\":\"" + f.course().getCourseId() + "\",\"other\":\"" + f.other().getUserId() +
                        "\"}";
        String response = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build()
                .perform(post("/api/users/r36-probes/" + kind).header("Authorization", "Bearer " + token)
                        .contentType("application/json").content(payload))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.status").value(409)).andReturn().getResponse()
                .getContentAsString();
        assertFalse(response.contains(kind.index));
        assertFalse(response.contains(f.user().getEmail()));
        assertFalse(response.contains("insert into"));
        assertEquals(1, count(f, kind));
        verifyNoInteractions(sse);
    }

    @Test
    void aJpaUniquenessFailureDeferredUntilCommitAlsoReturns409AndSendsNoNotification() throws Exception {
        Fixture f = fixture();
        tx.executeWithoutResult(status -> insert(f, Kind.AWARD, false, "word", "EASY"));
        var session = sessions.createSession(f.user().getUserId());
        String token = jwt.generateSessionToken(
                org.springframework.security.core.userdetails.User.withUsername(f.user().getEmail()).password("unused")
                        .roles("STUDENT").build(), session.id());
        String payload = "{\"award\":\"" + f.award().getAchievementId() + "\"}";
        MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build()
                .perform(post("/api/users/r36-jpa-probe").header("Authorization", "Bearer " + token)
                        .contentType("application/json").content(payload))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.status").value(409));
        assertEquals(1, count(f, Kind.AWARD));
        verifyNoInteractions(sse);
    }

    /**
     * Test-only raw writer proves the database guard and HTTP mapper independently of service prechecks.
     */
    @RestController
    static class Probe {
        final JdbcTemplate jdbc;
        final TransactionTemplate tx;
        final UserRepository users;
        final SseService sse;
        final EntityManager em;

        Probe(JdbcTemplate jdbc, PlatformTransactionManager manager, UserRepository users, SseService sse,
                EntityManager em) {
            this.jdbc = jdbc;
            this.tx = new TransactionTemplate(manager);
            this.users = users;
            this.sse = sse;
            this.em = em;
        }

        @PostMapping("/api/users/r36-probes/{kind}")
        void insert(@PathVariable Kind kind, @RequestBody Scope scope, Authentication actor) {
            tx.executeWithoutResult(status -> {
                var user = users.findByEmail(actor.getName()).orElseThrow();
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        sse.sendPing(actor.getName());
                    }
                });
                DomainUniquenessPersistenceTest.insert(jdbc, kind, scope, user.getUserId(), kind == Kind.FRIEND, "café",
                        "EASY");
            });
        }

        @PostMapping("/api/users/r36-jpa-probe")
        void insertJpa(@RequestBody Scope scope, Authentication actor) {
            tx.executeWithoutResult(status -> {
                var user = users.findByEmail(actor.getName()).orElseThrow();
                var award = new UserAchievement();
                award.setUser(user);
                award.setAchievement(em.getReference(Achievement.class, scope.award()));
                em.persist(award);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        sse.sendPing(actor.getName());
                    }
                });
                // No flush here: exercise the transaction-manager exception translation at commit.
            });
        }
    }
}
