package com.languageapp.backend;

import com.languageapp.backend.config.*;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.enums.*;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.scheduler.*;
import com.languageapp.backend.service.*;
import com.languageapp.backend.dto.request.*;
import com.languageapp.backend.dto.response.*;
import com.languageapp.backend.exception.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="CHALLENGE_LIFECYCLE_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_challenge_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties = {"spring.datasource.url=${CHALLENGE_LIFECYCLE_TEST_DATABASE_URL}", "spring.jpa.hibernate" +
        ".ddl-auto=validate", "spring.jpa.show-sql=false",
        "jwt.secret=U2VjdXJpdHkgZm91bmRhdGlvbnMgdGVzdCBvbmx5IHNpZ25pbmcga2V5IG5vdCBmb3IgZGVwbG95bWVudCE="})
class ChallengeLifecyclePersistenceTest {
    @Autowired
    EntityManager em;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    PlatformTransactionManager manager;
    @Autowired
    LessonService lessons;
    @Autowired
    EvaluationService evaluation;
    @Autowired
    ChallengeService challenges;
    @Autowired
    ChallengeAttemptSchema schema;
    @Autowired
    LessonAttemptRepository attempts;
    @Autowired
    ResultRepository results;
    @Autowired
    ChallengeRepository challengeRepo;
    @Autowired
    UserRepository users;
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
    final Instant now = Instant.parse("2026-11-02T12:00:00Z");
    AtomicReference<Instant> time = new AtomicReference<>();
    TransactionTemplate tx;

    record Fixture(User challenger, User opponent, User outsider, Lesson lesson, UUID challenge) {
    }

    @BeforeEach
    void setup() {
        tx = new TransactionTemplate(manager);
        time.set(now);
        when(clock.instant()).thenAnswer(call -> time.get());
        when(clock.withZone(any(ZoneId.class))).thenAnswer(call -> Clock.fixed(time.get(), call.getArgument(0)));
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
    }

    User user(Course c) {
        User u = new User();
        u.setName(UUID.randomUUID().toString());
        u.setEmail(u.getName() + "@example.test");
        u.setVerified(true);
        u.setActiveCourse(c);
        em.persist(u);
        return u;
    }

    Fixture fixture() {
        return tx.execute(s -> {
            Course c = new Course();
            c.setLanguageCode(UUID.randomUUID().toString().substring(0, 8));
            c.setLanguageName("Challenge");
            em.persist(c);
            User a = user(c), b = user(c), other = user(c);
            LessonTopic t = new LessonTopic();
            t.setCourse(c);
            t.setName("Challenge");
            em.persist(t);
            Lesson l = new Lesson();
            l.setTitle("Challenge");
            l.setTopic(t);
            em.persist(l);
            for (int i = 0; i < 2; i++) {
                Exercise e = new Exercise();
                e.setLesson(l);
                e.setDifficulty("EASY");
                e.setType("TRANSLATION");
                e.setContent(Map.of("question", "Alma"));
                e.setCorrectAnswer(Map.of("answer", "apple"));
                e.setAudioUrl("https://example.test/original.mp3");
                em.persist(e);
            }
            Friendship f = new Friendship();
            f.setUser(a);
            f.setFriend(b);
            f.setStatus(FriendshipStatus.ACCEPTED);
            em.persist(f);
            Challenge ch = new Challenge();
            ch.setChallenger(a);
            ch.setOpponent(b);
            ch.setLesson(l);
            ch.setTargetDifficulty("EASY");
            ch.setStatus(ChallengeStatus.DRAFT);
            ch.setStartTime(now);
            ch.setEndTime(now.plusSeconds(3600));
            em.persist(ch);
            em.flush();
            return new Fixture(a, b, other, l, ch.getChallengeId());
        });
    }

    LessonStartResponse start(Fixture f, User u) {
        return lessons.startAttempt(f.lesson().getLessonId(), u.getEmail(), f.challenge(), null);
    }

    LessonSubmitRequest answers(LessonStartResponse a, int fakeSeconds) {
        var r = new LessonSubmitRequest();
        r.setAttemptId(a.attemptId());
        r.setTimeTakenSeconds(fakeSeconds);
        r.setAnswers(a.exercises().stream().map(e -> {
            var answer = new ExerciseSubmission();
            answer.setExerciseId(e.getExerciseId());
            answer.setAnswer("apple");
            return answer;
        }).toList());
        return r;
    }

    LessonSubmitResponse submit(Fixture f, User u, LessonStartResponse a, int fakeSeconds) {
        return evaluation.evaluateLesson(u.getUserId(), f.lesson().getLessonId(), f.challenge(),
                answers(a, fakeSeconds));
    }

    int count(String table, UUID id) {
        return jdbc.queryForObject("select count(*) from " + table + " where challenge_id=?", Integer.class, id);
    }

    @Test
    void restartAndConcurrentStartsReuseOneAllocationAndOriginalClock() throws Exception {
        Fixture f = fixture();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch gate = new CountDownLatch(1);
        try {
            Callable<LessonStartResponse> open = () -> {
                gate.await();
                return start(f, f.challenger());
            };
            var a = pool.submit(open);
            var b = pool.submit(open);
            gate.countDown();
            var first = a.get(10, TimeUnit.SECONDS);
            assertEquals(first.attemptId(), b.get(10, TimeUnit.SECONDS).attemptId());
            time.set(now.plusSeconds(120));
            var resumed = start(f, f.challenger());
            assertEquals(first.attemptId(), resumed.attemptId());
            assertEquals(first.startedAt(), resumed.startedAt());
            assertEquals(now.plusSeconds(120), resumed.serverNow());
            assertEquals(1, count("lesson_attempts", f.challenge()));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void bothParticipantsReceiveTheFrozenExercisesEvenAfterCurriculumAndProfileChanges() {
        Fixture f = fixture();
        var a = start(f, f.challenger());
        time.set(now.plusSeconds(60));
        submit(f, f.challenger(), a, 0);
        tx.executeWithoutResult(s -> {
            users.findById(f.opponent().getUserId()).orElseThrow().setPreferredDifficulty(DifficultyLevel.HARD);
            for (var e : a.exercises()) {
                Exercise live = em.find(Exercise.class, e.getExerciseId());
                live.setContent(Map.of("question", "Changed"));
                live.setCorrectAnswer(Map.of("answer", "changed"));
                live.setActive(false);
                live.setAudioUrl("https://example.test/changed.mp3");
            }
        });
        var b = start(f, f.opponent());
        assertEquals(a.exercises(), b.exercises());
        assertEquals(a.difficulty(), b.difficulty());
        time.set(now.plusSeconds(100));
        assertEquals(100, submit(f, f.opponent(), b, 999999).getScore());
    }

    @Test
    void clientTimeCannotWinATieAndTheReturnedAndStoredDurationAreServerOwned() {
        Fixture f = fixture();
        var a = start(f, f.challenger());
        time.set(now.plusSeconds(60));
        assertEquals(60, submit(f, f.challenger(), a, 999999).getTimeTakenSeconds());
        var b = start(f, f.opponent());
        time.set(now.plusSeconds(150));
        var accepted = submit(f, f.opponent(), b, 0);
        assertEquals(90, accepted.getTimeTakenSeconds());
        tx.executeWithoutResult(s -> assertEquals(f.challenger().getUserId(),
                challengeRepo.findById(f.challenge()).orElseThrow().getWinner().getUserId()));
        assertEquals(90,
                results.findByChallengeChallengeIdAndUserUserId(f.challenge(), f.opponent().getUserId()).orElseThrow()
                        .getTimeTaken());
    }

    @Test
    void equalServerDurationsProduceATieWithoutWinnerBonusAndRepeatingAfterExpiryIsStable() {
        Fixture f = fixture();
        var a = start(f, f.challenger());
        time.set(now.plusSeconds(20));
        submit(f, f.challenger(), a, 0);
        var b = start(f, f.opponent());
        time.set(now.plusSeconds(40));
        var first = submit(f, f.opponent(), b, 999999);
        int xp = users.findById(f.opponent().getUserId()).orElseThrow().getXp();
        time.set(now.plusSeconds(7200));
        assertEquals(first, submit(f, f.opponent(), b, 0));
        assertEquals(xp, users.findById(f.opponent().getUserId()).orElseThrow().getXp());
        assertEquals(2, count("results", f.challenge()));
        tx.executeWithoutResult(s -> {
            var c = challengeRepo.findById(f.challenge()).orElseThrow();
            assertNull(c.getWinner());
            assertEquals(ChallengeStatus.COMPLETED, c.getStatus());
        });
    }

    @Test
    void completedChallengerCannotStartAgainWhileOpponentGetsOneTurn() {
        Fixture f = fixture();
        var a = start(f, f.challenger());
        time.set(now.plusSeconds(1));
        submit(f, f.challenger(), a, 0);
        assertThrows(ConflictException.class, () -> start(f, f.challenger()));
        assertNotNull(start(f, f.opponent()));
        assertEquals(2, count("lesson_attempts", f.challenge()));
    }

    @ParameterizedTest
    @EnumSource(value = ChallengeStatus.class, names = {"PENDING", "COMPLETED", "DECLINED", "EXPIRED"})
    void wrongPhaseRejectsStartAndSubmitWithoutAnyUserProgressOrResultWrites(ChallengeStatus status) {
        Fixture f = fixture();
        var a = start(f, f.challenger());
        tx.executeWithoutResult(s -> challengeRepo.findById(f.challenge()).orElseThrow().setStatus(status));
        assertThrows(ConflictException.class, () -> start(f, f.challenger()));
        assertThrows(ConflictException.class, () -> submit(f, f.challenger(), a, 0));
        assertEquals(0, count("results", f.challenge()));
        assertEquals(0, users.findById(f.challenger().getUserId()).orElseThrow().getXp());
        assertEquals(0, jdbc.queryForObject("select count(*) from progress where user_id=?", Integer.class,
                f.challenger().getUserId()));
    }

    @Test
    void opponentAndOutsiderCannotStartDuringTheChallengerPhaseAndDifficultyCannotBeOverridden() {
        Fixture f = fixture();
        assertThrows(ConflictException.class, () -> start(f, f.opponent()));
        assertThrows(ForbiddenException.class, () -> start(f, f.outsider()));
        assertThrows(ForbiddenException.class,
                () -> lessons.startAttempt(f.lesson().getLessonId(), f.challenger().getEmail(), f.challenge(), "HARD"));
        assertEquals(0, count("lesson_attempts", f.challenge()));
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, 3601})
    void exactAndPastDeadlineRejectStartCheckAndSubmitBeforeTheExpiryJob(long seconds) {
        Fixture f = fixture();
        var a = start(f, f.challenger());
        time.set(now.plusSeconds(seconds));
        assertThrows(ConflictException.class, () -> start(f, f.challenger()));
        assertThrows(ConflictException.class,
                () -> evaluation.checkAttemptExercise(f.lesson().getLessonId(), a.attemptId(),
                        a.exercises().getFirst().getExerciseId(), f.challenger().getEmail(), "apple"));
        assertThrows(ConflictException.class, () -> submit(f, f.challenger(), a, 0));
        assertEquals(0, count("results", f.challenge()));
        assertTrue(challenges.getActiveChallenges(f.challenger().getUserId()).isEmpty());
    }

    @Test
    void deadlineIsRecheckedAfterWaitingForTheChallengeLock() throws Exception {
        Fixture f = fixture();
        var a = start(f, f.challenger());
        ExecutorService pool = Executors.newSingleThreadExecutor();
        AtomicReference<Future<?>> waiting = new AtomicReference<>();
        try {
            tx.executeWithoutResult(s -> {
                challengeRepo.findLockedById(f.challenge()).orElseThrow();
                waiting.set(pool.submit(
                        () -> assertThrows(ConflictException.class, () -> submit(f, f.challenger(), a, 0))));
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                boolean blocked = false;
                while (System.nanoTime() < until) {
                    Integer n = jdbc.queryForObject(
                            "select count(*) from pg_stat_activity where datname=current_database() and cardinality" +
                                    "(pg_blocking_pids(pid))>0",
                            Integer.class);
                    if (n != null && n > 0) {
                        blocked = true;
                        break;
                    }
                    try {
                        Thread.sleep(10);
                    } catch (InterruptedException e) {
                        throw new RuntimeException(e);
                    }
                }
                assertTrue(blocked);
                time.set(now.plusSeconds(3600));
            });
            waiting.get().get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(0, count("results", f.challenge()));
        assertEquals(0, users.findById(f.challenger().getUserId()).orElseThrow().getXp());
    }

    @Test
    void concurrentDuplicateSubmitHasOneResultAndOneReward() throws Exception {
        Fixture f = fixture();
        var a = start(f, f.challenger());
        time.set(now.plusSeconds(30));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch gate = new CountDownLatch(1);
        try {
            Callable<LessonSubmitResponse> send = () -> {
                gate.await();
                return submit(f, f.challenger(), a, 0);
            };
            var x = pool.submit(send);
            var y = pool.submit(send);
            gate.countDown();
            assertEquals(x.get(10, TimeUnit.SECONDS), y.get(10, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, count("results", f.challenge()));
        assertEquals(20, users.findById(f.challenger().getUserId()).orElseThrow().getXp());
    }

    @Test
    void rawChallengePreviewAndAnotherUsersAttemptCannotBypassTheRecordedStart() {
        Fixture f = fixture();
        assertThrows(ConflictException.class,
                () -> lessons.getExercisesByLessonId(f.lesson().getLessonId(), f.challenger().getEmail(),
                        f.challenge()));
        var a = start(f, f.challenger());
        assertThrows(ForbiddenException.class, () -> submit(f, f.opponent(), a, 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"attempts", "results"})
    void databaseGuardRejectsDuplicateParticipantAndLegacyPreflightNeverDeletesData(String domain) throws Exception {
        Fixture f = fixture();
        var a = start(f, f.challenger());
        time.set(now.plusSeconds(1));
        submit(f, f.challenger(), a, 0);
        String index = domain.equals("attempts") ? "uk_r09_attempt_participant" : "uk_r09_result_participant";
        String table = domain.equals("attempts") ? "lesson_attempts" : "results";
        String duplicate = domain.equals("attempts") ?
                "insert into lesson_attempts select gen_random_uuid(),challenge_id,difficulty,exercise_ids," +
                        "exercise_snapshot,manual_practice,started_at,submission_result,lesson_lesson_id,user_user_id" +
                        " from lesson_attempts where attempt_id=?" :
                "insert into results(result_id,user_id,lesson_id,challenge_id,score,time_taken,manual_practice) " +
                        "select gen_random_uuid(),user_id,lesson_id,challenge_id,score,time_taken,false from results " +
                        "where result_id=?";
        UUID original = domain.equals("attempts") ? a.attemptId() :
                results.findByChallengeChallengeIdAndUserUserId(f.challenge(), f.challenger().getUserId()).orElseThrow()
                        .getResultId();
        // Name every allocation column; do not depend on physical table column order.
        if (domain.equals("attempts"))
            duplicate = "insert into lesson_attempts(attempt_id,challenge_id,difficulty,exercise_ids," +
                    "exercise_snapshot,manual_practice,started_at,submission_result,lesson_lesson_id,user_user_id) " +
                    "select gen_random_uuid(),challenge_id,difficulty,exercise_ids,exercise_snapshot,manual_practice," +
                    "started_at,submission_result,lesson_lesson_id,user_user_id from lesson_attempts where " +
                    "attempt_id=?";
        final String sql = duplicate;
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(sql, original));
        jdbc.execute("drop index " + index);
        try {
            jdbc.update(sql, original);
            assertThrows(IllegalStateException.class, schema::install);
            assertEquals(1L, schema.inventory().get(domain));
            assertEquals(2, count(table, f.challenge()));
        } finally {
            String primary = domain.equals("attempts") ? "attempt_id" : "result_id";
            jdbc.update("delete from " + table + " where challenge_id=? and " + primary + "<>?", f.challenge(),
                    original);
            schema.install();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"uk_r09_attempt_participant", "uk_r09_result_participant"})
    void incorrectNamedIndexPredicateStopsStartup(String index) throws Exception {
        jdbc.execute("drop index " + index);
        try {
            String key = index.contains("attempt") ? "lesson_attempts(challenge_id,user_user_id)" :
                    "results(challenge_id,user_id)";
            jdbc.execute("create unique index " + index + " on " + key + " where challenge_id is null");
            assertThrows(IllegalStateException.class, schema::install);
        } finally {
            jdbc.execute("drop index " + index);
            schema.install();
        }
    }

    @Test
    void legacySnapshotsWithoutMediaFieldsStillResumeWithoutResettingTime() {
        Fixture f = fixture();
        var a = start(f, f.challenger());
        jdbc.update(
                "update lesson_attempts set exercise_snapshot=(select jsonb_agg(e-'audioUrl'-'imageUrl') from " +
                        "jsonb_array_elements(exercise_snapshot) e) where attempt_id=?",
                a.attemptId());
        time.set(now.plusSeconds(30));
        var resumed = start(f, f.challenger());
        assertEquals(a.attemptId(), resumed.attemptId());
        assertEquals(a.startedAt(), resumed.startedAt());
        assertNull(resumed.exercises().getFirst().getAudioUrl());
        assertEquals(a.exercises().getFirst().getContent(), resumed.exercises().getFirst().getContent());
    }

    @Test
    void historicalDuplicateAttemptsAndResultsArePreservedButCannotCreateNewCompetitiveWork() throws Exception {
        Fixture f = fixture();
        var a = start(f, f.challenger());
        jdbc.update("update lesson_attempts set challenge_guarded=false where attempt_id=?", a.attemptId());
        jdbc.update(
                "insert into lesson_attempts(attempt_id,challenge_id,difficulty,exercise_ids,exercise_snapshot," +
                        "manual_practice,started_at,lesson_lesson_id,user_user_id,challenge_guarded) select " +
                        "gen_random_uuid(),challenge_id,difficulty,exercise_ids,exercise_snapshot,false,started_at," +
                        "lesson_lesson_id,user_user_id,false from lesson_attempts where attempt_id=?",
                a.attemptId());
        assertThrows(ConflictException.class, () -> start(f, f.challenger()));
        assertThrows(ConflictException.class, () -> submit(f, f.challenger(), a, 0));
        for (int i = 0; i < 2; i++)
            jdbc.update(
                    "insert into results(result_id,user_id,lesson_id,challenge_id,score,time_taken,manual_practice," +
                            "challenge_guarded) values (?,?,?,?,80,10,false,false)",
                    UUID.randomUUID(), f.challenger().getUserId(), f.lesson().getLessonId(), f.challenge());
        var before = jdbc.queryForList("select * from results where challenge_id=? order by result_id", f.challenge());
        schema.install();
        assertEquals(before,
                jdbc.queryForList("select * from results where challenge_id=? order by result_id", f.challenge()));
        assertEquals(2, count("lesson_attempts", f.challenge()));
        assertEquals(2, count("results", f.challenge()));
        assertThrows(ConflictException.class, () -> start(f, f.challenger()));
    }

    @Test
    void audioPracticeHidesTranscriptAndUsesTheAllocatedServerFeedback() {
        Fixture f = fixture();
        tx.executeWithoutResult(
                status -> em.createQuery("select e from Exercise e where e.lesson.lessonId=:id", Exercise.class)
                        .setParameter("id", f.lesson().getLessonId()).getResultList().forEach(e -> {
                            e.setType("MULTIPLE_CHOICE");
                            e.setContent(
                                    Map.of("question", "Listen", "options", List.of("apple", "pear"), "audioTranscript",
                                            "apple"));
                        }));
        var practice = lessons.startAttempt(f.lesson().getLessonId(), f.challenger().getEmail(), null, null);
        for (var e : practice.exercises()) {
            assertNull(e.getAnswerHash());
            assertFalse(e.getContent().containsKey("audioTranscript"));
        }
        var first = practice.exercises().getFirst();
        var checked = evaluation.checkAttemptExercise(f.lesson().getLessonId(), practice.attemptId(),
                first.getExerciseId(), f.challenger().getEmail(), "apple");
        assertTrue(checked.isCorrect());
        assertEquals("apple", checked.getAudioTranscript());
    }

    @Test
    void publicPracticeHashIsOnlyFeedbackAndChallengeChoicesUseTheServerSnapshot() throws Exception {
        Fixture f = fixture();
        tx.executeWithoutResult(
                status -> em.createQuery("select e from Exercise e where e.lesson.lessonId=:id", Exercise.class)
                        .setParameter("id", f.lesson().getLessonId()).getResultList().forEach(e -> {
                            e.setAudioUrl(null);
                            e.setType("MULTIPLE_CHOICE");
                            e.setContent(Map.of("question", "Choose", "options", List.of("apple", "pear"), "answerHash",
                                    "embedded-legacy-hash"));
                        }));
        var practice = lessons.startAttempt(f.lesson().getLessonId(), f.challenger().getEmail(), null, null);
        for (var e : practice.exercises()) assertNotNull(e.getAnswerHash());
        String candidate = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(("apple" + "L4ngu4ge4ppS3cr3tS4lt2026!").getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertEquals(candidate, practice.exercises().getFirst().getAnswerHash());
        var wrong = answers(practice, 0);
        wrong.getAnswers().forEach(a -> a.setAnswer("pear"));
        assertEquals(0, evaluation.evaluateLesson(f.challenger().getUserId(), f.lesson().getLessonId(), null, wrong)
                .getXpEarned());
        assertEquals(0, users.findById(f.challenger().getUserId()).orElseThrow().getXp());
        var duel = start(f, f.challenger());
        assertTrue(duel.exercises().stream()
                .allMatch(e -> e.getAnswerHash() == null && !e.getContent().containsKey("answerHash")));
        assertTrue(evaluation.checkAttemptExercise(f.lesson().getLessonId(), duel.attemptId(),
                duel.exercises().getFirst().getExerciseId(), f.challenger().getEmail(), "apple").isCorrect());
        assertEquals(0, count("results", f.challenge()));
        time.set(now.plusSeconds(5));
        assertEquals(100, submit(f, f.challenger(), duel, 0).getScore());
        var opponent = start(f, f.opponent());
        assertTrue(opponent.exercises().stream().allMatch(e -> e.getAnswerHash() == null));
    }

    @Test
    void invalidCreationDifficultyAndInactiveLessonNeverCreateDrafts() {
        Fixture f = fixture();
        var r = new ChallengeCreateRequest();
        r.setOpponentId(f.opponent().getUserId());
        r.setLessonId(f.lesson().getLessonId());
        r.setExpiresInDays(1);
        r.setDifficulty("IMPOSSIBLE");
        assertThrows(BadRequestException.class, () -> challenges.createDraftChallenge(f.challenger().getUserId(), r));
        r.setDifficulty("HARD");
        assertThrows(BadRequestException.class, () -> challenges.createDraftChallenge(f.challenger().getUserId(), r));
        tx.executeWithoutResult(s -> em.find(Lesson.class, f.lesson().getLessonId()).setActive(false));
        r.setDifficulty("EASY");
        assertThrows(BadRequestException.class, () -> challenges.createDraftChallenge(f.challenger().getUserId(), r));
    }
}
