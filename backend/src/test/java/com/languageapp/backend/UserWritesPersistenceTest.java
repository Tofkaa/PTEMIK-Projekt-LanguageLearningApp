package com.languageapp.backend;

import com.languageapp.backend.config.DataSeeder;
import com.languageapp.backend.dto.request.*;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.enums.*;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.scheduler.*;
import com.languageapp.backend.security.*;
import com.languageapp.backend.service.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.WebApplicationContext;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import static com.languageapp.backend.enums.AccountChangeReason.ACCESS_REVIEW;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named="USER_WRITES_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_user_writes_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties = {"spring.datasource.url=${USER_WRITES_TEST_DATABASE_URL}", "spring.jpa.hibernate" +
        ".ddl-auto=validate", "spring.jpa.show-sql=false",
        "jwt.secret=U2VjdXJpdHkgZm91bmRhdGlvbnMgdGVzdCBvbmx5IHNpZ25pbmcga2V5IG5vdCBmb3IgZGVwbG95bWVudCE="})
@Import(UserWritesPersistenceTest.Probe.class)
class UserWritesPersistenceTest {
    @Autowired
    EntityManager em;
    @Autowired
    PlatformTransactionManager manager;
    @Autowired
    UserRepository users;
    @Autowired
    UserService profiles;
    @Autowired
    AdminService admins;
    @Autowired
    AuthenticationService auth;
    @Autowired
    LessonService lessons;
    @Autowired
    EvaluationService evaluation;
    @Autowired
    DynamicPracticeService practice;
    @Autowired
    DynamicPracticeAttemptRepository practiceAttempts;
    @Autowired
    ChallengeService challenges;
    @Autowired
    StreakService streaks;
    @Autowired
    RefreshTokenService sessions;
    @Autowired
    JwtService jwt;
    @Autowired
    PasswordEncoder passwords;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    WebApplicationContext context;
    @Autowired
    Probe probe;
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
    @MockitoBean
    Clock clock;
    final Instant now = Instant.parse("2026-11-02T06:00:00Z");
    final LocalDate today = LocalDate.of(2026, 11, 2);
    TransactionTemplate tx;

    record Fixture(User user, User admin, Course course, Lesson lesson, UUID challengeId) {
    }

    @BeforeEach
    void setup() {
        tx = new TransactionTemplate(manager);
        reset(sse);
        when(clock.instant()).thenReturn(now);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        when(clock.withZone(any())).thenAnswer(call -> Clock.fixed(now, call.getArgument(0)));
    }

    User account(Course c, Role role) {
        String key = UUID.randomUUID().toString();
        User u = new User();
        u.setName(key);
        u.setEmail(key + "@example.test");
        u.setRole(role);
        u.setVerified(true);
        u.setActiveCourse(c);
        u.setPreferredDifficulty(DifficultyLevel.EASY);
        u.setPasswordHash(passwords.encode("User-writes-fixture-password"));
        u.setXp(10);
        u.setStreak(5);
        u.setLastActivityDate(today.minusDays(3));
        em.persist(u);
        return u;
    }

    Fixture fixture() {
        return tx.execute(status -> {
            Course c = new Course();
            c.setLanguageCode(UUID.randomUUID().toString().substring(0, 8));
            c.setLanguageName("Writes");
            em.persist(c);
            User u = account(c, Role.STUDENT), admin = account(c, Role.ADMIN);
            LessonTopic topic = new LessonTopic();
            topic.setCourse(c);
            topic.setName("Writes");
            em.persist(topic);
            Lesson lesson = new Lesson();
            lesson.setTopic(topic);
            lesson.setTitle("Writes");
            em.persist(lesson);
            Exercise e = new Exercise();
            e.setLesson(lesson);
            e.setType("TRANSLATION");
            e.setDifficulty("EASY");
            e.setContent(Map.of("question", "Alma"));
            e.setCorrectAnswer(Map.of("answer", "apple"));
            em.persist(e);
            Challenge challenge = new Challenge();
            challenge.setChallenger(admin);
            challenge.setOpponent(u);
            challenge.setLesson(lesson);
            challenge.setTargetDifficulty("EASY");
            challenge.setStatus(ChallengeStatus.PENDING);
            challenge.setStartTime(now.minusSeconds(60));
            challenge.setEndTime(now.plusSeconds(3600));
            em.persist(challenge);
            Result result = new Result();
            result.setUser(admin);
            result.setLesson(lesson);
            result.setChallenge(challenge);
            result.setScore(0);
            result.setTimeTaken(100);
            em.persist(result);
            return new Fixture(u, admin, c, lesson, challenge.getChallengeId());
        });
    }

    LessonSubmitRequest lessonAnswers(com.languageapp.backend.dto.response.LessonStartResponse start) {
        var request = new LessonSubmitRequest();
        request.setAttemptId(start.attemptId());
        request.setAnswers(start.exercises().stream().map(e -> {
            var a = new ExerciseSubmission();
            a.setExerciseId(e.getExerciseId());
            a.setAnswer("apple");
            return a;
        }).toList());
        return request;
    }

    DynamicPracticeSubmitRequest practiceRequest(Fixture f) {
        tx.executeWithoutResult(status -> {
            StudentVocabulary word = new StudentVocabulary();
            word.setUser(em.getReference(User.class, f.user().getUserId()));
            word.setCourse(em.getReference(Course.class, f.course().getCourseId()));
            word.setWord("apple");
            word.setTranslation("alma");
            word.setNextPracticeAt(now.minusSeconds(1));
            em.persist(word);
        });
        var start = practice.start(f.user().getEmail(), f.course().getCourseId());
        var attempt = practiceAttempts.findById(start.attemptId()).orElseThrow();
        var request = new DynamicPracticeSubmitRequest();
        request.setAttemptId(start.attemptId());
        request.setResults(attempt.getQuestions().stream().map(q -> {
            var a = new DynamicPracticeSubmitRequest.AnswerResult();
            a.setExerciseId(q.exercise().getExerciseId());
            a.setAnswer(q.expectedAnswer());
            return a;
        }).toList());
        return request;
    }

    void inOtherTransaction(Runnable action) {
        var worker = Executors.newSingleThreadExecutor();
        try {
            worker.submit(action).get(15, TimeUnit.SECONDS);
        } catch (Exception failure) {
            throw new RuntimeException(failure);
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    void staleProfileSaveCannotLoseAnAcceptedLessonRewardAndFreshRetryPreservesBoth() {
        Fixture f = fixture();
        var start = lessons.startAttempt(f.lesson().getLessonId(), f.user().getEmail(), null, null);
        assertThrows(ObjectOptimisticLockingFailureException.class, () -> tx.executeWithoutResult(status -> {
            User stale = users.findById(f.user().getUserId()).orElseThrow();
            inOtherTransaction(() -> evaluation.evaluateLesson(f.user().getUserId(), f.lesson().getLessonId(), null,
                    lessonAnswers(start)));
            stale.setPreferredDifficulty(DifficultyLevel.HARD);
            users.saveAndFlush(stale);
        }));
        assertEquals(20, users.findById(f.user().getUserId()).orElseThrow().getXp());
        profiles.updateUserPreferences(f.user().getEmail(), "HARD");
        User fresh = users.findById(f.user().getUserId()).orElseThrow();
        assertEquals(20, fresh.getXp());
        assertEquals(DifficultyLevel.HARD, fresh.getPreferredDifficulty());
    }

    enum BulkWrite {PICTURE, COURSE, STATUS, STREAK, CHALLENGE}

    @ParameterizedTest
    @EnumSource(BulkWrite.class)
    void everyBulkWriterInvalidatesAnOlderOrmSnapshot(BulkWrite writer) {
        Fixture f = fixture();
        long before = f.user().getRowVersion();
        assertThrows(ObjectOptimisticLockingFailureException.class, () -> tx.executeWithoutResult(status -> {
            User stale = users.findById(f.user().getUserId()).orElseThrow();
            inOtherTransaction(() -> tx.executeWithoutResult(other -> {
                switch (writer) {
                    case PICTURE -> assertEquals(1,
                            users.updateActiveProfilePicture(f.user().getUserId(), "https://example.test/new.png"));
                    case COURSE -> assertEquals(1,
                            users.changeCourseSelection(f.user().getUserId(), f.course().getCourseId(), 0,
                                    UUID.randomUUID()));
                    case STATUS -> users.updateUserStatus(f.user().getUserId(), false);
                    case STREAK -> assertTrue(users.resetExpiredStreaks(today.minusDays(1)) > 0);
                    case CHALLENGE -> challenges.processChallengeResult(f.challengeId(), f.user().getUserId(), 100, 10);
                }
            }));
            stale.setName("Stale overwrite");
            users.saveAndFlush(stale);
        }));
        User fresh = users.findById(f.user().getUserId()).orElseThrow();
        assertTrue(fresh.getRowVersion() > before);
        assertEquals(f.user().getName(), fresh.getName());
        switch (writer) {
            case PICTURE -> assertEquals("https://example.test/new.png", fresh.getProfilePictureUrl());
            case COURSE -> assertEquals(1, fresh.getActiveCourseRevision());
            case STATUS -> assertFalse(fresh.isActive());
            case STREAK -> assertEquals(0, fresh.getStreak());
            case CHALLENGE -> assertEquals(60, fresh.getXp());
        }
    }

    @Test
    void staleXpSaveCannotRestoreAnOldAdminDecision() {
        Fixture f = fixture();
        assertThrows(ObjectOptimisticLockingFailureException.class, () -> tx.executeWithoutResult(status -> {
            User stale = users.findById(f.user().getUserId()).orElseThrow();
            inOtherTransaction(() -> admins.updateUserRole(f.user().getUserId(), Role.TEACHER, f.admin().getEmail(),
                    ACCESS_REVIEW));
            stale.setXp(1000);
            users.saveAndFlush(stale);
        }));
        User fresh = users.findById(f.user().getUserId()).orElseThrow();
        assertEquals(Role.TEACHER, fresh.getRole());
        assertEquals(10, fresh.getXp());
    }

    @RepeatedTest(3)
    void parallelLessonSrsChallengeProfileLoginRoleAndNightJobPreserveAllAcceptedWrites() throws Exception {
        Fixture f = fixture();
        var start = lessons.startAttempt(f.lesson().getLessonId(), f.user().getEmail(), null, null);
        var practiceRequest = practiceRequest(f);
        var login = new LoginRequest();
        login.setEmail(f.user().getEmail());
        login.setPassword("User-writes-fixture-password");
        List<Runnable> jobs = List.of(
                () -> evaluation.evaluateLesson(f.user().getUserId(), f.lesson().getLessonId(), null,
                        lessonAnswers(start)),
                () -> practice.submit(f.user().getEmail(), practiceRequest),
                () -> tx.executeWithoutResult(status -> {
                    users.findForLearningUpdate(f.user().getUserId()).orElseThrow();
                    challenges.processChallengeResult(f.challengeId(), f.user().getUserId(), 100, 10);
                }),
                () -> {
                    for (int attempt = 0; attempt < 8; attempt++) {
                        try {
                            profiles.updateUserName(f.user().getEmail(), "Fresh profile " + f.user().getUserId());
                            return;
                        } catch (ObjectOptimisticLockingFailureException conflict) {
                            if (attempt == 7) throw conflict;
                        }
                    }
                },
                () -> auth.authenticate(login),
                () -> admins.updateUserRole(f.user().getUserId(), Role.TEACHER, f.admin().getEmail(), ACCESS_REVIEW),
                () -> streaks.resetExpiredStreaks());
        var ready = new CountDownLatch(jobs.size());
        var go = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(jobs.size());
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (Runnable job : jobs)
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        assertTrue(go.await(10, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        throw new RuntimeException(e);
                    }
                    job.run();
                }));
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            go.countDown();
            for (var future : futures) future.get(30, TimeUnit.SECONDS);
        } finally {
            go.countDown();
            pool.shutdownNow();
        }
        User fresh = users.findById(f.user().getUserId()).orElseThrow();
        assertEquals(82, fresh.getXp());
        assertEquals(1, fresh.getStreak());
        assertEquals(today, fresh.getLastActivityDate());
        assertEquals(Role.TEACHER, fresh.getRole());
        assertEquals("Fresh profile " + f.user().getUserId(), fresh.getName());
        assertEquals(now, fresh.getLastLogin());
        assertEquals(10,
                evaluation.evaluateLesson(f.user().getUserId(), f.lesson().getLessonId(), null, lessonAnswers(start))
                        .getXpEarned());
        practice.submit(f.user().getEmail(), practiceRequest);
        assertEquals(82, users.findById(f.user().getUserId()).orElseThrow().getXp());
    }

    @Test
    void versionHasANonNullZeroDatabaseDefaultAndIsNotSerialized() {
        Fixture f = fixture();
        var column = jdbc.queryForMap(
                "select is_nullable,column_default from information_schema.columns where table_schema=current_schema" +
                        "() and table_name='users' and column_name='row_version'");
        assertEquals("NO", column.get("is_nullable"));
        assertTrue(column.get("column_default").toString().contains("0"));
        assertFalse(tools.jackson.databind.json.JsonMapper.builder().build().valueToTree(new User()).has("rowVersion"));
        assertEquals(0, f.user().getRowVersion());
    }

    @Test
    void twoActivitiesOnOneBudapestDayIncrementTheStreakOnlyOnce() throws Exception {
        Fixture f = fixture();
        tx.executeWithoutResult(status -> {
            users.findForLearningUpdate(f.user().getUserId()).orElseThrow().setLastActivityDate(today.minusDays(1));
            for (int daysAgo = 1; daysAgo <= 5; daysAgo++)
                jdbc.update("insert into daily_streak_credits (user_id, activity_day) values (?, ?)",
                        f.user().getUserId(), today.minusDays(daysAgo));
        });
        var pool = Executors.newFixedThreadPool(2);
        var go = new CountDownLatch(1);
        Callable<LocalDate> activity = () -> {
            assertTrue(go.await(10, TimeUnit.SECONDS));
            return tx.execute(status ->
                    streaks.updateActivity(users.findForLearningUpdate(f.user().getUserId()).orElseThrow()));
        };
        try {
            var one = pool.submit(activity);
            var two = pool.submit(activity);
            go.countDown();
            assertNotEquals(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS));
        } finally {
            go.countDown();
            pool.shutdownNow();
        }
        User fresh = users.findById(f.user().getUserId()).orElseThrow();
        assertEquals(6, fresh.getStreak());
        assertEquals(today, fresh.getLastActivityDate());
    }

    @Test
    void aLateDeadlineCanConnectAnAlreadyCreditedDayToAnEarlierRun() {
        Fixture f = fixture();
        tx.executeWithoutResult(status -> {
            User user = users.findForLearningUpdate(f.user().getUserId()).orElseThrow();
            jdbc.update("insert into daily_streak_credits (user_id, activity_day) values (?, ?)",
                    user.getUserId(), today.minusDays(2));
            assertEquals(today, streaks.updateActivity(user, now));
            assertEquals(1, user.getStreak());
            assertEquals(today.minusDays(1), streaks.updateActivity(user, now.minusSeconds(86400)));
            assertNull(streaks.updateActivity(user, now.minusSeconds(86400)));
        });
        User user = users.findById(f.user().getUserId()).orElseThrow();
        assertEquals(3, user.getStreak());
        assertEquals(today, user.getLastActivityDate());
    }

    @Test
    void anActivitySnapshotBeforeTheNightResetMustRetryInsteadOfRestoringTheOldUserRow() {
        Fixture f = fixture();
        assertThrows(ObjectOptimisticLockingFailureException.class, () -> tx.executeWithoutResult(status -> {
            User stale = users.findById(f.user().getUserId()).orElseThrow();
            inOtherTransaction(() -> streaks.resetExpiredStreaks());
            streaks.updateActivity(stale);
            users.flush();
        }));
        assertEquals(0, users.findById(f.user().getUserId()).orElseThrow().getStreak());
        tx.executeWithoutResult(
                status -> streaks.updateActivity(users.findForLearningUpdate(f.user().getUserId()).orElseThrow()));
        assertEquals(1, users.findById(f.user().getUserId()).orElseThrow().getStreak());
    }

    @Test
    void aNightResetWaitingOnNewActivityRechecksTheDateAfterTheUserLock() throws Exception {
        Fixture f = fixture();
        var pool = Executors.newSingleThreadExecutor();
        var reset = new java.util.concurrent.atomic.AtomicReference<Future<?>>();
        try {
            tx.executeWithoutResult(status -> {
                streaks.updateActivity(users.findForLearningUpdate(f.user().getUserId()).orElseThrow());
                users.flush();
                reset.set(pool.submit(() -> streaks.resetExpiredStreaks()));
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                boolean blocked = false;
                while (System.nanoTime() < until) {
                    jdbc.execute("select pg_stat_clear_snapshot()");
                    Integer count = jdbc.queryForObject(
                            "select count(*) from pg_stat_activity where datname=current_database() " +
                                    "and pid<>pg_backend_pid() and cardinality(pg_blocking_pids(pid))>0",
                            Integer.class);
                    if (count != null && count > 0) {
                        blocked = true;
                        break;
                    }
                    if (reset.get().isDone()) fail("Night reset completed before the expected User lock barrier");
                    try {
                        Thread.sleep(10);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(e);
                    }
                }
                assertTrue(blocked, "Expected a PostgreSQL lock waiter before committing today's activity");
            });
            reset.get().get(15, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        User fresh = users.findById(f.user().getUserId()).orElseThrow();
        assertEquals(1, fresh.getStreak());
        assertEquals(today, fresh.getLastActivityDate());
    }

    @Test
    void staleProfileMutationReturns409AndRollsBackItsOtherEffectsAndCommitCallback() throws Exception {
        Fixture f = fixture();
        probe.loaded = new CountDownLatch(1);
        probe.release = new CountDownLatch(1);
        var session = sessions.createSession(f.user().getUserId());
        String token = jwt.generateSessionToken(
                org.springframework.security.core.userdetails.User.withUsername(f.user().getEmail()).password("unused")
                        .roles("STUDENT").build(), session.id());
        jdbc.execute("create table if not exists r07_effects(id uuid primary key)");
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var pool = Executors.newSingleThreadExecutor();
        try {
            var response = pool.submit(
                    () -> mvc.perform(post("/api/users/r07-probe").header("Authorization", "Bearer " + token)));
            assertTrue(probe.loaded.await(10, TimeUnit.SECONDS));
            tx.executeWithoutResult(status -> {
                var user = users.findForLearningUpdate(f.user().getUserId()).orElseThrow();
                user.setXp(70);
            });
            probe.release.countDown();
            String body = response.get(15, TimeUnit.SECONDS).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.status").value(409))
                    .andReturn().getResponse().getContentAsString();
            assertFalse(body.contains("row_version"));
            assertFalse(body.contains("update users"));
        } finally {
            probe.release.countDown();
            pool.shutdownNow();
        }
        assertEquals(0, jdbc.queryForObject("select count(*) from r07_effects where id=?", Integer.class,
                f.user().getUserId()));
        assertEquals(70, users.findById(f.user().getUserId()).orElseThrow().getXp());
        verifyNoInteractions(sse);
    }

    /**
     * Only in test sources: exercises the real profile service and HTTP error mapping with a held stale persistence
     * context.
     */
    @RestController
    static class Probe {
        final UserRepository users;
        final UserService profiles;
        final TransactionTemplate tx;
        final JdbcTemplate jdbc;
        final SseService sse;
        volatile CountDownLatch loaded, release;

        Probe(UserRepository users, UserService profiles, PlatformTransactionManager manager, JdbcTemplate jdbc,
                SseService sse) {
            this.users = users;
            this.profiles = profiles;
            this.tx = new TransactionTemplate(manager);
            this.jdbc = jdbc;
            this.sse = sse;
        }

        @PostMapping("/api/users/r07-probe")
        void mutate(Authentication actor) {
            tx.executeWithoutResult(status -> {
                var user = users.findByEmail(actor.getName()).orElseThrow();
                loaded.countDown();
                try {
                    assertTrue(release.await(15, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException(e);
                }
                profiles.updateUserPreferences(actor.getName(), "HARD");
                jdbc.update("insert into r07_effects values (?)", user.getUserId());
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        sse.sendPing(actor.getName());
                    }
                });
            });
        }
    }
}
