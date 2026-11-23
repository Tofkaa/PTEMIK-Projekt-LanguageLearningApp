package com.languageapp.backend;

import com.languageapp.backend.config.DataSeeder;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.enums.*;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.scheduler.*;
import com.languageapp.backend.service.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="EXPIRY_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_expiry_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties = {"spring.datasource.url=${EXPIRY_TEST_DATABASE_URL}", "spring.jpa.hibernate" +
        ".ddl-auto=validate", "spring.jpa.show-sql=false",
        "spring.jpa.properties.hibernate.generate_statistics=true", "logging.level.org.hibernate.stat=OFF",
        "logging.level.org.hibernate.engine.internal.StatisticalLoggingSessionEventListener=OFF",
        "jwt.secret=U2VjdXJpdHkgZm91bmRhdGlvbnMgdGVzdCBvbmx5IHNpZ25pbmcga2V5IG5vdCBmb3IgZGVwbG95bWVudCE="})
class AssignmentExpirySelectionPersistenceTest {
    @Autowired
    EntityManager em;
    @Autowired
    EntityManagerFactory factory;
    @Autowired
    PlatformTransactionManager manager;
    @Autowired
    AssignmentSessionRepository sessions;
    @Autowired
    AssignmentService assignments;
    @Autowired
    ExpiryWorkStore store;
    @Autowired
    ChallengeExpiryWorker challengeWorker;
    @Autowired
    ChallengeService challengeService;
    @Autowired
    ChallengeRepository challengeRepository;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    SocialAchievementListener socialListener;
    @Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired
    com.languageapp.backend.observability.OperationsMetrics metrics;

    ExpiryRunner runner() {
        return new ExpiryRunner(store, metrics, clock);
    }

    @MockitoBean
    DataSeeder seeder;
    @MockitoBean
    EmailService mail;
    @MockitoBean
    ImageStorageService images;
    @MockitoBean
    StreakService streak;
    @MockitoBean
    SseService sse;
    @MockitoBean
    AssignmentExpiryScheduler expiry;
    @MockitoBean
    ChallengeScheduler challenges;
    @MockitoBean
    Clock clock;
    final Instant now = Instant.parse("2026-10-27T12:00:00Z");
    TransactionTemplate tx;

    record Fixture(User teacher, User student, Course course, Classroom room, Exercise exercise) {
    }

    @BeforeEach
    void setup() {
        tx = new TransactionTemplate(manager);
        when(clock.instant()).thenReturn(now);
        reset(streak, sse);
        clearInvocations(socialListener);
        tx.executeWithoutResult(status -> {
            em.createQuery("delete from Result r where r.challenge is not null").executeUpdate();
            em.createQuery("delete from Challenge").executeUpdate();
            em.createQuery("delete from AssignmentSession").executeUpdate();
        });
    }

    Fixture fixture() {
        return tx.execute(status -> {
            String key = UUID.randomUUID().toString().substring(0, 8);
            Course c = new Course();
            c.setLanguageCode(key);
            c.setLanguageName("Expiry");
            em.persist(c);
            User t = new User();
            t.setName("Teacher");
            t.setEmail("t" + key + "@example.test");
            t.setRole(Role.TEACHER);
            t.setActiveCourse(c);
            t.setVerified(true);
            em.persist(t);
            User u = new User();
            u.setName("Student");
            u.setEmail("s" + key + "@example.test");
            u.setActiveCourse(c);
            u.setVerified(true);
            em.persist(u);
            Classroom room = new Classroom();
            room.setName("Expiry");
            room.setTeacher(t);
            room.setCourse(c);
            room.setInviteCode(key);
            em.persist(room);
            ClassroomMember m = new ClassroomMember();
            m.setClassroom(room);
            m.setUser(u);
            m.setStatus(MembershipStatus.ACCEPTED);
            em.persist(m);
            LessonTopic topic = new LessonTopic();
            topic.setCourse(c);
            topic.setName("Expiry");
            em.persist(topic);
            Lesson lesson = new Lesson();
            lesson.setTopic(topic);
            lesson.setTitle("Expiry");
            em.persist(lesson);
            Exercise e = new Exercise();
            e.setLesson(lesson);
            e.setDifficulty("EASY");
            e.setType("TRANSLATION");
            e.setContent(Map.of("question", "Alma"));
            e.setCorrectAnswer(Map.of("answer", "apple"));
            em.persist(e);
            return new Fixture(t, u, c, room, e);
        });
    }

    AssignmentSession candidate(Fixture f, Consumer<AssignmentSession> edit) {
        ClassroomAssignment a = new ClassroomAssignment();
        a.setClassroom(em.getReference(Classroom.class, f.room().getClassroomId()));
        a.setTitle("Expiry");
        a.setTimeLimitMinutes(1);
        a.setAllowLateSubmission(false);
        em.persist(a);
        AssignmentSession s = new AssignmentSession();
        s.setAssignment(a);
        s.setUser(em.getReference(User.class, f.student().getUserId()));
        s.setStartedAt(now.minusSeconds(120));
        s.setTimingInitialized(true);
        s.setEffectiveTimeLimitMinutes(10);
        s.setAllocatedExerciseIds("[]");
        edit.accept(s);
        em.persist(s);
        return s;
    }

    @Test
    void selectionMatchesEffectiveTimingIncludingLegacyUnlimitedAndBoundaryCases() {
        Fixture f = fixture();
        List<UUID> expected = new ArrayList<>();
        List<UUID> all = new ArrayList<>();
        tx.executeWithoutResult(status -> {
            List<Consumer<AssignmentSession>> cases = List.of(
                    s -> s.setEffectiveTimeLimitMinutes(2),
                    s -> s.setEffectiveAvailableUntil(now),
                    s -> s.setEffectiveAvailableUntil(now.plusMillis(1)),
                    s -> s.setEffectiveTimeLimitMinutes(null),
                    s -> {
                        s.setEffectiveTimeLimitMinutes(null);
                        s.setEffectiveAvailableUntil(now.minusSeconds(1));
                    },
                    s -> {
                        s.setTimingInitialized(false);
                        s.setEffectiveTimeLimitMinutes(100);
                    },
                    s -> {
                        s.setTimingInitialized(false);
                        s.getAssignment().setTimeLimitMinutes(0);
                    },
                    s -> {
                        s.setTimingInitialized(false);
                        s.getAssignment().setTimeLimitMinutes(0);
                        s.getAssignment().setAvailableUntil(now);
                    },
                    s -> {
                        s.setEffectiveTimeLimitMinutes(0);
                    },
                    s -> {
                        s.setEffectiveTimeLimitMinutes(1);
                        s.getAssignment().setAllowLateSubmission(true);
                    },
                    s -> {
                        s.setEffectiveTimeLimitMinutes(1);
                        s.setFinishedAt(now.minusSeconds(1));
                    },
                    s -> {
                        s.setEffectiveTimeLimitMinutes(1);
                        s.setAllocatedExerciseIds(null);
                    },
                    s -> {
                        s.setEffectiveTimeLimitMinutes(1);
                        s.getAssignment().setActive(false);
                    },
                    s -> {
                        s.setEffectiveTimeLimitMinutes(null);
                        s.getAssignment().setAvailableUntil(now.minusSeconds(1));
                    },
                    s -> {
                        Classroom inactive = new Classroom();
                        inactive.setName("Inactive");
                        inactive.setTeacher(em.getReference(User.class, f.teacher().getUserId()));
                        inactive.setCourse(em.getReference(Course.class, f.course().getCourseId()));
                        inactive.setInviteCode(UUID.randomUUID().toString().substring(0, 8));
                        inactive.setActive(false);
                        em.persist(inactive);
                        s.getAssignment().setClassroom(inactive);
                        s.setEffectiveTimeLimitMinutes(1);
                    }
            );
            Set<Integer> due = Set.of(0, 1, 4, 5, 7, 8);
            for (int i = 0; i < cases.size(); i++) {
                var s = candidate(f, cases.get(i));
                all.add(s.getSessionId());
                if (due.contains(i)) expected.add(s.getSessionId());
            }
        });
        var selected = sessions.findExpiredCandidateIds(now, null, 100);
        assertEquals(new HashSet<>(expected), new HashSet<>(selected));
        for (int i = 0; i < all.size(); i++) {
            if (i == 12 || i == 14) continue;
            var timing = assignments.getSessionTiming(all.get(i), f.student().getEmail());
            boolean eligible =
                    i != 11 && !timing.finished() && !timing.allowLateSubmission() && timing.deadline() != null &&
                            !now.isBefore(timing.deadline());
            assertEquals(eligible, selected.contains(all.get(i)), "Timing mismatch at case " + i);
        }
    }

    @Test
    void keysetPagesNeitherRepeatNorSkipDueIds() {
        Fixture f = fixture();
        Set<UUID> expected = tx.execute(status -> {
            Set<UUID> ids = new HashSet<>();
            for (int i = 0; i < 251; i++) ids.add(candidate(f, s -> s.setEffectiveTimeLimitMinutes(1)).getSessionId());
            return ids;
        });
        Set<UUID> seen = new HashSet<>();
        UUID after = null;
        int pages = 0;
        while (true) {
            var batch = sessions.findExpiredCandidateIds(now, after, 100);
            if (batch.isEmpty()) break;
            assertTrue(batch.size() <= 100);
            for (UUID id : batch) assertTrue(seen.add(id));
            after = batch.getLast();
            pages++;
        }
        assertEquals(expected, seen);
        assertEquals(3, pages);
    }

    @Test
    void thousandFutureAttemptsCauseOneScalarQueryAndNoFinalizerCalls() {
        Fixture f = fixture();
        tx.executeWithoutResult(status -> {
            for (int i = 0; i < 1000; i++)
                candidate(f, s -> {
                });
        });
        var statistics = factory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        var consumer = mock(AssignmentService.class);
        new AssignmentExpiryScheduler(runner(), consumer).closeExpired();
        verifyNoInteractions(consumer);
        assertEquals(0, statistics.getPrepareStatementCount());
        assertEquals(0, statistics.getEntityLoadCount());
    }

    UUID startedAndDue(Fixture f) {
        UUID assignment = tx.execute(status -> {
            ClassroomAssignment a = new ClassroomAssignment();
            a.setClassroom(em.getReference(Classroom.class, f.room().getClassroomId()));
            a.setTitle("Real expiry");
            a.setTimeLimitMinutes(1);
            a.setAllowLateSubmission(false);
            a.setExercises(List.of(em.getReference(Exercise.class, f.exercise().getExerciseId())));
            em.persist(a);
            return a.getAssignmentId();
        });
        UUID id = assignments.startAssignment(assignment, f.student().getEmail()).getSessionId();
        tx.executeWithoutResult(status -> em.find(AssignmentSession.class, id).setStartedAt(now.minusSeconds(120)));
        return id;
    }

    @Test
    void selectedCandidateIsRecheckedAfterTeacherExtendsTheAttempt() {
        Fixture f = fixture();
        UUID id = startedAndDue(f);
        assertEquals(List.of(id), sessions.findExpiredCandidateIds(now, null, 100));
        tx.executeWithoutResult(status -> em.find(AssignmentSession.class, id).setEffectiveTimeLimitMinutes(10));
        assignments.closeExpiredSession(id);
        assertNull(sessions.findById(id).orElseThrow().getFinishedAt());
        assertTrue(sessions.findExpiredCandidateIds(now, null, 100).isEmpty());
        verifyNoInteractions(sse);
    }

    @Test
    void independentSchedulersStillFinalizeTheSameAttemptOnlyOnce() throws Exception {
        Fixture f = fixture();
        UUID id = startedAndDue(f);
        reset(sse, streak);
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        Callable<Boolean> close = () -> {
            assertTrue(start.await(5, TimeUnit.SECONDS));
            new AssignmentExpiryScheduler(runner(), assignments).closeExpired();
            return true;
        };
        try {
            var one = pool.submit(close);
            var two = pool.submit(close);
            start.countDown();
            assertTrue(one.get(20, TimeUnit.SECONDS));
            assertTrue(two.get(20, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
        var saved = sessions.findById(id).orElseThrow();
        assertEquals(now.minusSeconds(60), saved.getFinishedAt());
        assertEquals(0, saved.getFinalScore());
        verifyNoInteractions(streak);
        verify(sse).sendPing(f.teacher().getEmail());
    }

    @Test
    void leasesDistributeAcrossConnectionsAndRecoverWithFencing() throws Exception {
        Fixture f = fixture();
        UUID first = startedAndDue(f);
        UUID second = startedAndDue(f);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var one = pool.submit(() -> store.claim(ExpiryWorkStore.Kind.ASSIGNMENT, now, now).orElseThrow());
            var two = pool.submit(() -> store.claim(ExpiryWorkStore.Kind.ASSIGNMENT, now, now).orElseThrow());
            var a = one.get(10, TimeUnit.SECONDS);
            var b = two.get(10, TimeUnit.SECONDS);
            assertNotEquals(a.id(), b.id());
            assertEquals(Set.of(first, second), Set.of(a.id(), b.id()));
            assertTrue(store.claim(ExpiryWorkStore.Kind.ASSIGNMENT, now, now).isEmpty());
            var reclaimed = store.claim(ExpiryWorkStore.Kind.ASSIGNMENT, now.plusSeconds(121), now.plusSeconds(121))
                    .orElseThrow();
            var old = reclaimed.id().equals(a.id()) ? a : b;
            store.release(ExpiryWorkStore.Kind.ASSIGNMENT, old, now);
            assignments.closeClaimedExpiredSession(old.id(), old.token());
            assertNull(sessions.findById(old.id()).orElseThrow().getFinishedAt());
            assignments.closeClaimedExpiredSession(reclaimed.id(), reclaimed.token());
            assertNotNull(sessions.findById(reclaimed.id()).orElseThrow().getFinishedAt());
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void lockedCandidateDoesNotBlockAnotherReplica() throws Exception {
        Fixture f = fixture();
        UUID first = startedAndDue(f);
        UUID second = startedAndDue(f);
        var pool = Executors.newSingleThreadExecutor();
        try {
            tx.executeWithoutResult(status -> {
                em.find(AssignmentSession.class, first, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
                try {
                    var claim = pool.submit(() -> store.claim(ExpiryWorkStore.Kind.ASSIGNMENT, now, now).orElseThrow())
                            .get(5, TimeUnit.SECONDS);
                    assertEquals(second, claim.id());
                } catch (Exception failure) {
                    throw new RuntimeException(failure);
                }
            });
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void storedDueTracksParentEditsAndFrozenUnlimitedTiming() {
        Fixture f = fixture();
        UUID id = startedAndDue(f);
        tx.executeWithoutResult(
                status -> em.find(AssignmentSession.class, id).getAssignment().setAllowLateSubmission(true));
        assertTrue(store.claim(ExpiryWorkStore.Kind.ASSIGNMENT, now, now).isEmpty());
        tx.executeWithoutResult(status -> {
            var s = em.find(AssignmentSession.class, id);
            s.getAssignment().setAllowLateSubmission(false);
            s.setEffectiveTimeLimitMinutes(null);
            s.setEffectiveAvailableUntil(null);
            s.getAssignment().setAvailableUntil(now.minusSeconds(1));
        });
        assertTrue(store.claim(ExpiryWorkStore.Kind.ASSIGNMENT, now, now).isEmpty());
        tx.executeWithoutResult(status -> em.find(AssignmentSession.class, id).setTimingInitialized(false));
        assertEquals(List.of(id), sessions.findExpiredCandidateIds(now, null, 100));
        tx.executeWithoutResult(status -> em.find(Classroom.class, f.room().getClassroomId()).setActive(false));
        assertTrue(sessions.findExpiredCandidateIds(now, null, 100).isEmpty());
        jdbc.update("update classrooms set is_active=true where classroom_id=?", f.room().getClassroomId());
        assertEquals(List.of(id), sessions.findExpiredCandidateIds(now, null, 100));
        var claim = store.claim(ExpiryWorkStore.Kind.ASSIGNMENT, now, now).orElseThrow();
        tx.executeWithoutResult(status -> {
            var s = em.find(AssignmentSession.class, id);
            s.setTimingInitialized(true);
            s.setEffectiveTimeLimitMinutes(100);
        });
        assignments.closeClaimedExpiredSession(claim.id(), claim.token());
        assertNull(sessions.findById(id).orElseThrow().getFinishedAt());
    }

    @Test
    void retryCooldownAndLagIncludeFailedAndLeasedWork() {
        Fixture f = fixture();
        UUID id = startedAndDue(f);
        assertEquals(60, store.lagSeconds(ExpiryWorkStore.Kind.ASSIGNMENT, now));
        var claim = store.claim(ExpiryWorkStore.Kind.ASSIGNMENT, now, now).orElseThrow();
        store.release(ExpiryWorkStore.Kind.ASSIGNMENT, claim, now);
        assertTrue(store.claim(ExpiryWorkStore.Kind.ASSIGNMENT, now.plusSeconds(59), now.plusSeconds(59)).isEmpty());
        assertEquals(60, store.lagSeconds(ExpiryWorkStore.Kind.ASSIGNMENT, now));
        assertEquals(id,
                store.claim(ExpiryWorkStore.Kind.ASSIGNMENT, now.plusSeconds(60), now.plusSeconds(60)).orElseThrow()
                        .id());
    }

    UUID challenge(Fixture f, ChallengeStatus state, Instant end) {
        return tx.execute(status -> {
            Challenge c = new Challenge();
            c.setChallenger(em.getReference(User.class, f.teacher().getUserId()));
            c.setOpponent(em.getReference(User.class, f.student().getUserId()));
            c.setLesson(em.find(Exercise.class, f.exercise().getExerciseId()).getLesson());
            c.setTargetDifficulty("EASY");
            c.setStartTime(now.minusSeconds(3600));
            c.setEndTime(end);
            c.setStatus(state);
            em.persist(c);
            return c.getChallengeId();
        });
    }

    @Test
    void challengeExpiryIsFencedAndAwardsPendingOnlyOnce() {
        Fixture f = fixture();
        UUID pending = challenge(f, ChallengeStatus.PENDING, now);
        UUID draft = challenge(f, ChallengeStatus.DRAFT, now.minusSeconds(1));
        UUID future = challenge(f, ChallengeStatus.PENDING, now.plusMillis(1));
        runner().run(ExpiryWorkStore.Kind.CHALLENGE,
                com.languageapp.backend.observability.OperationsMetrics.Operation.CHALLENGE_EXPIRY,
                challengeWorker::close);
        runner().run(ExpiryWorkStore.Kind.CHALLENGE,
                com.languageapp.backend.observability.OperationsMetrics.Operation.CHALLENGE_EXPIRY,
                challengeWorker::close);
        tx.executeWithoutResult(status -> {
            assertEquals(ChallengeStatus.EXPIRED, em.find(Challenge.class, pending).getStatus());
            assertEquals(f.teacher().getUserId(), em.find(Challenge.class, pending).getWinner().getUserId());
            assertEquals(ChallengeStatus.EXPIRED, em.find(Challenge.class, draft).getStatus());
            assertNull(em.find(Challenge.class, draft).getWinner());
            assertEquals(ChallengeStatus.PENDING, em.find(Challenge.class, future).getStatus());
            assertEquals(50, em.find(User.class, f.teacher().getUserId()).getXp());
        });
    }

    int xp(UUID userId) {
        return tx.execute(status -> em.find(User.class, userId).getXp());
    }

    void challengerResult(UUID id, int score, int seconds) {
        tx.executeWithoutResult(status -> {
            Challenge c = em.find(Challenge.class, id);
            Result r = new Result();
            r.setChallenge(c);
            r.setUser(c.getChallenger());
            r.setLesson(c.getLesson());
            r.setScore(score);
            r.setTimeTaken(seconds);
            r.setSubmittedAt(now.minusSeconds(1));
            em.persist(r);
        });
    }

    void opponentSubmit(Fixture f, UUID id, int score, int seconds) {
        try {
            tx.executeWithoutResult(status -> {
                // Match EvaluationService's user -> challenge lock order.
                em.find(User.class, f.student().getUserId(), jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
                challengeService.processChallengeResult(id, f.student().getUserId(), score, seconds);
            });
        } catch (com.languageapp.backend.exception.ConflictException rejected) {
            boolean terminalOrExpired = tx.execute(s -> {
                Challenge c = em.find(Challenge.class, id);
                return
                        c.getStatus() == ChallengeStatus.COMPLETED || c.getStatus() == ChallengeStatus.EXPIRED ||
                                !clock.instant().isBefore(c.getEndTime());
            });
            if (!terminalOrExpired) throw rejected; // A busy winner remains a retryable conflict.
        }
    }

    void awaitBlockedChallengeOperation(Future<?> waiting) {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < until) {
            // pg_stat_activity is snapshotted inside this still-open transaction; refresh each observation.
            jdbc.execute("select pg_stat_clear_snapshot()");
            Integer blocked = jdbc.queryForObject(
                    "select count(*) from pg_stat_activity where datname=current_database() " +
                            "and pid<>pg_backend_pid() and cardinality(pg_blocking_pids(pid))>0", Integer.class);
            if (blocked != null && blocked > 0) return;
            if (waiting.isDone()) {
                try {
                    waiting.get();
                } catch (Exception failure) {
                    throw new RuntimeException(failure);
                }
                fail("The competing operation finished before reaching the PostgreSQL lock barrier");
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(interrupted);
            }
        }
        fail("The competing challenge transaction did not reach the PostgreSQL lock barrier");
    }

    @Test
    void committedSubmissionWinsBeforeAnExpiryWorkerBlockedOnTheSameChallengeRow() throws Exception {
        Fixture f = fixture();
        UUID id = challenge(f, ChallengeStatus.PENDING, now.plusMillis(1));
        challengerResult(id, 80, 100);
        var claim = store.claim(ExpiryWorkStore.Kind.CHALLENGE, now.plusMillis(1), now.plusMillis(1)).orElseThrow();
        var pool = Executors.newSingleThreadExecutor();
        var waiting = new java.util.concurrent.atomic.AtomicReference<Future<?>>();
        try {
            tx.executeWithoutResult(status -> {
                em.find(User.class, f.student().getUserId(), jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
                challengeRepository.findLockedById(id).orElseThrow();
                waiting.set(pool.submit(() -> challengeWorker.close(claim)));
                awaitBlockedChallengeOperation(waiting.get());
                assertFalse(waiting.get().isDone());
                challengeService.processChallengeResult(id, f.student().getUserId(), 90, 90);
                when(clock.instant()).thenReturn(now.plusMillis(1));
            });
            waiting.get().get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        tx.executeWithoutResult(
                status -> assertEquals(ChallengeStatus.COMPLETED, em.find(Challenge.class, id).getStatus()));
        assertEquals(50, xp(f.student().getUserId()));
        assertEquals(0, xp(f.teacher().getUserId()));
        verify(sse, times(1)).sendPing(f.student().getEmail());
    }

    @Test
    void committedExpiryWinsBeforeASubmissionBlockedOnTheSameChallengeRow() throws Exception {
        Fixture f = fixture();
        UUID id = challenge(f, ChallengeStatus.PENDING, now);
        challengerResult(id, 80, 100);
        var claim = store.claim(ExpiryWorkStore.Kind.CHALLENGE, now, now).orElseThrow();
        var pool = Executors.newSingleThreadExecutor();
        var waiting = new java.util.concurrent.atomic.AtomicReference<Future<?>>();
        try {
            tx.executeWithoutResult(status -> {
                challengeRepository.findLockedById(id).orElseThrow();
                waiting.set(pool.submit(() -> opponentSubmit(f, id, 90, 90)));
                awaitBlockedChallengeOperation(waiting.get());
                assertFalse(waiting.get().isDone());
                challengeWorker.close(claim);
            });
            waiting.get().get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        tx.executeWithoutResult(
                status -> assertEquals(ChallengeStatus.EXPIRED, em.find(Challenge.class, id).getStatus()));
        assertEquals(50, xp(f.teacher().getUserId()));
        assertEquals(0, xp(f.student().getUserId()));
        verify(sse, times(1)).sendPing(f.teacher().getEmail());
    }

    @Test
    void submissionAndExpiryRaceHasOneOutcomeOneBonusAndOneSetOfCommitSignals() throws Exception {
        Fixture f = fixture();
        UUID id = challenge(f, ChallengeStatus.PENDING, now);
        challengerResult(id, 80, 100);
        var claim = store.claim(ExpiryWorkStore.Kind.CHALLENGE, now, now).orElseThrow();
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var submit = pool.submit(() -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                opponentSubmit(f, id, 90, 90);
                return true;
            });
            var expire = pool.submit(() -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                challengeWorker.close(claim);
                return true;
            });
            start.countDown();
            submit.get(10, TimeUnit.SECONDS);
            expire.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        tx.executeWithoutResult(status -> {
            Challenge c = em.find(Challenge.class, id);
            assertTrue(Set.of(ChallengeStatus.COMPLETED, ChallengeStatus.EXPIRED).contains(c.getStatus()));
            assertEquals(c.getStatus() == ChallengeStatus.COMPLETED ? f.student().getUserId() : f.teacher().getUserId(),
                    c.getWinner().getUserId());
            assertEquals(50, em.find(User.class, f.teacher().getUserId()).getXp() +
                    em.find(User.class, f.student().getUserId()).getXp());
            assertEquals(now, c.getCompletedAt());
        });
        opponentSubmit(f, id, 90, 90);
        challengeWorker.close(claim);
        verify(sse, times(1)).sendPing(f.teacher().getEmail());
        verify(sse, times(1)).sendPing(f.student().getEmail());
        verify(socialListener, times(1)).onSocialActivity(
                new SocialAchievementEvent(List.of(f.teacher().getUserId(), f.student().getUserId())));
    }

    @Test
    void twoSubmissionsCannotAwardTheSameChallengeTwice() throws Exception {
        Fixture f = fixture();
        UUID id = challenge(f, ChallengeStatus.PENDING, now.plusSeconds(60));
        challengerResult(id, 80, 100);
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        Callable<Boolean> submit = () -> {
            assertTrue(start.await(5, TimeUnit.SECONDS));
            opponentSubmit(f, id, 90, 90);
            return true;
        };
        try {
            var one = pool.submit(submit);
            var two = pool.submit(submit);
            start.countDown();
            one.get(10, TimeUnit.SECONDS);
            two.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(50, xp(f.student().getUserId()));
        verify(sse, times(1)).sendPing(f.student().getEmail());
    }

    @Test
    void completionFlushesLessonXpAndRefreshesTheManagedWinnerBeforeLaterOrmWrites() {
        Fixture f = fixture();
        UUID id = challenge(f, ChallengeStatus.PENDING, now.plusSeconds(60));
        challengerResult(id, 80, 100);
        tx.executeWithoutResult(status -> {
            User submitter = em.find(User.class, f.student().getUserId(),
                    jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
            submitter.setXp(25);
            challengeService.processChallengeResult(id, submitter.getUserId(), 90, 90);
            assertEquals(75, submitter.getXp());
            submitter.setLastLogin(now); // A later full-row ORM update must retain the bonus.
        });
        assertEquals(75, xp(f.student().getUserId()));
    }

    @Test
    void staleChallengerSnapshotDoesNotLoseConcurrentXpOrProfileChanges() throws Exception {
        Fixture f = fixture();
        UUID id = challenge(f, ChallengeStatus.PENDING, now.plusSeconds(60));
        challengerResult(id, 100, 60);
        var pool = Executors.newSingleThreadExecutor();
        try {
            tx.executeWithoutResult(status -> {
                User stale = em.find(User.class, f.teacher().getUserId());
                assertEquals(0, stale.getXp());
                try {
                    pool.submit(() -> tx.executeWithoutResult(other -> {
                        User fresh = em.find(User.class, f.teacher().getUserId(),
                                jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
                        fresh.setXp(70);
                        fresh.setPreferredDifficulty(DifficultyLevel.HARD);
                    })).get(10, TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new RuntimeException(failure);
                }
                challengeService.processChallengeResult(id, f.student().getUserId(), 50, 90);
                assertEquals(120, stale.getXp());
                assertEquals(DifficultyLevel.HARD, stale.getPreferredDifficulty());
                stale.setLastLogin(now);
            });
        } finally {
            pool.shutdownNow();
        }
        assertEquals(120, xp(f.teacher().getUserId()));
    }

    @Test
    void completionDefersABusyWinnerWith409AndRetriesWithoutPartialReward() throws Exception {
        Fixture f = fixture();
        UUID id = challenge(f, ChallengeStatus.PENDING, now.plusSeconds(60));
        challengerResult(id, 100, 60);
        var pool = Executors.newSingleThreadExecutor();
        try {
            tx.executeWithoutResult(status -> {
                em.find(User.class, f.teacher().getUserId(), jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
                try {
                    pool.submit(() -> assertThrows(com.languageapp.backend.exception.ConflictException.class,
                            () -> opponentSubmit(f, id, 50, 90))).get(5, TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new RuntimeException(failure);
                }
            });
        } finally {
            pool.shutdownNow();
        }
        tx.executeWithoutResult(status -> {
            assertEquals(ChallengeStatus.PENDING, em.find(Challenge.class, id).getStatus());
            assertEquals(0, em.find(User.class, f.teacher().getUserId()).getXp());
        });
        verifyNoInteractions(sse);
        verify(socialListener, never()).onSocialActivity(any());
        opponentSubmit(f, id, 50, 90);
        assertEquals(50, xp(f.teacher().getUserId()));
    }

    @Test
    void rollbackEmitsNoSignalsAndRetriedExpiryAwardsExactlyOnce() {
        Fixture f = fixture();
        UUID id = challenge(f, ChallengeStatus.PENDING, now);
        var claim = store.claim(ExpiryWorkStore.Kind.CHALLENGE, now, now).orElseThrow();
        tx.executeWithoutResult(status -> {
            challengeWorker.close(claim);
            verifyNoInteractions(sse);
            verify(socialListener, never()).onSocialActivity(any());
            status.setRollbackOnly();
        });
        assertEquals(0, xp(f.teacher().getUserId()));
        verifyNoInteractions(sse);
        verify(socialListener, never()).onSocialActivity(any());
        challengeWorker.close(claim);
        challengeWorker.close(claim);
        assertEquals(50, xp(f.teacher().getUserId()));
        verify(sse, times(1)).sendPing(f.teacher().getEmail());
        verify(sse, times(1)).sendPing(f.student().getEmail());
    }

    @Test
    void draftExpirySignalsBothParticipantsAndNotificationFailureCannotUndoCommit() {
        Fixture f = fixture();
        UUID id = challenge(f, ChallengeStatus.DRAFT, now);
        doThrow(new IllegalStateException("test-only transport failure")).when(sse).sendPing(f.teacher().getEmail());
        var claim = store.claim(ExpiryWorkStore.Kind.CHALLENGE, now, now).orElseThrow();
        assertDoesNotThrow(() -> challengeWorker.close(claim));
        tx.executeWithoutResult(status -> {
            Challenge c = em.find(Challenge.class, id);
            assertEquals(ChallengeStatus.EXPIRED, c.getStatus());
            assertNull(c.getWinner());
            assertEquals(now, c.getCompletedAt());
            assertEquals(0, em.find(User.class, f.teacher().getUserId()).getXp());
        });
        verify(sse, times(1)).sendPing(f.student().getEmail());
        verify(socialListener, times(1)).onSocialActivity(
                new SocialAchievementEvent(List.of(f.teacher().getUserId(), f.student().getUserId())));
    }

    @Test
    void parallelChallengeWorkersAccumulateRewardsWithoutDuplicates() throws Exception {
        Fixture f = fixture();
        challenge(f, ChallengeStatus.PENDING, now);
        challenge(f, ChallengeStatus.PENDING, now);
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        Callable<Boolean> run = () -> {
            assertTrue(start.await(5, TimeUnit.SECONDS));
            runner().run(ExpiryWorkStore.Kind.CHALLENGE,
                    com.languageapp.backend.observability.OperationsMetrics.Operation.CHALLENGE_EXPIRY,
                    challengeWorker::close);
            return true;
        };
        try {
            var one = pool.submit(run);
            var two = pool.submit(run);
            start.countDown();
            assertTrue(one.get(20, TimeUnit.SECONDS));
            assertTrue(two.get(20, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
        when(clock.instant()).thenReturn(now.plusSeconds(61));
        runner().run(ExpiryWorkStore.Kind.CHALLENGE,
                com.languageapp.backend.observability.OperationsMetrics.Operation.CHALLENGE_EXPIRY,
                challengeWorker::close);
        tx.executeWithoutResult(status -> assertEquals(100, em.find(User.class, f.teacher().getUserId()).getXp()));
    }

    @Test
    void challengeExpiryDefersBusyWinnerInsteadOfDeadlockingSubmission() throws Exception {
        Fixture f = fixture();
        UUID id = challenge(f, ChallengeStatus.PENDING, now);
        var claim = store.claim(ExpiryWorkStore.Kind.CHALLENGE, now, now).orElseThrow();
        var pool = Executors.newSingleThreadExecutor();
        try {
            tx.executeWithoutResult(status -> {
                em.find(User.class, f.teacher().getUserId(), jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
                try {
                    pool.submit(() -> challengeWorker.close(claim)).get(5, TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new RuntimeException(failure);
                }
            });
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
        tx.executeWithoutResult(
                status -> assertEquals(ChallengeStatus.PENDING, em.find(Challenge.class, id).getStatus()));
        challengeWorker.close(claim);
        tx.executeWithoutResult(status -> {
            assertEquals(ChallengeStatus.EXPIRED, em.find(Challenge.class, id).getStatus());
            assertEquals(50, em.find(User.class, f.teacher().getUserId()).getXp());
        });
    }

    @Test
    void staleChallengeWorkerAndConcurrentStateChangeCannotAwardAgain() {
        Fixture f = fixture();
        UUID id = challenge(f, ChallengeStatus.PENDING, now);
        var old = store.claim(ExpiryWorkStore.Kind.CHALLENGE, now, now).orElseThrow();
        var current = store.claim(ExpiryWorkStore.Kind.CHALLENGE, now.plusSeconds(121), now.plusSeconds(121))
                .orElseThrow();
        challengeWorker.close(old);
        tx.executeWithoutResult(status -> {
            assertEquals(ChallengeStatus.PENDING, em.find(Challenge.class, id).getStatus());
            assertEquals(0, em.find(User.class, f.teacher().getUserId()).getXp());
            em.find(Challenge.class, id).setStatus(ChallengeStatus.COMPLETED);
        });
        challengeWorker.close(current);
        tx.executeWithoutResult(status -> assertEquals(0, em.find(User.class, f.teacher().getUserId()).getXp()));
    }

    @Test
    void challengeFailureRollsBackOnlyItsOwnItemAndRetriesLater() {
        Fixture bad = fixture(), good = fixture();
        tx.executeWithoutResult(status -> em.find(User.class, bad.teacher().getUserId()).setXp(Integer.MAX_VALUE - 1));
        UUID failed = challenge(bad, ChallengeStatus.PENDING, now.minusSeconds(2));
        UUID passed = challenge(good, ChallengeStatus.PENDING, now.minusSeconds(1));
        runner().run(ExpiryWorkStore.Kind.CHALLENGE,
                com.languageapp.backend.observability.OperationsMetrics.Operation.CHALLENGE_EXPIRY,
                challengeWorker::close);
        tx.executeWithoutResult(status -> {
            assertEquals(ChallengeStatus.PENDING, em.find(Challenge.class, failed).getStatus());
            assertNull(em.find(Challenge.class, failed).getWinner());
            assertEquals(ChallengeStatus.EXPIRED, em.find(Challenge.class, passed).getStatus());
            assertEquals(50, em.find(User.class, good.teacher().getUserId()).getXp());
        });
        assertTrue(store.claim(ExpiryWorkStore.Kind.CHALLENGE, now, now).isEmpty());
    }

    @Test
    void migrationBackfillsExistingAttemptsAndIsRestartSafe() {
        Fixture f = fixture();
        UUID id = startedAndDue(f);
        jdbc.execute("drop trigger expiry_session_v1 on assignment_sessions");
        jdbc.update("update assignment_sessions set expiry_due_at=null where session_id=?", id);
        var migration = new ExpirySchema(jdbc, manager);
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(migration, "migrate");
        org.springframework.test.util.ReflectionTestUtils.invokeMethod(migration, "migrate");
        assertEquals(List.of(id), sessions.findExpiredCandidateIds(now, null, 100));
    }

    @Test
    void futureWorkUsesReadyIndexWithoutLinearRowLocks() {
        Fixture f = fixture();
        UUID seed = tx.execute(status -> candidate(f, s -> {
        }).getSessionId());
        jdbc.update("""
                insert into assignment_sessions(session_id,assignment_id,user_id,started_at,timing_initialized,
                  effective_time_limit_minutes,allocated_exercise_ids,is_graded,draft_revision)
                select gen_random_uuid(),assignment_id,user_id,started_at,true,10,'[]',false,0
                from assignment_sessions cross join generate_series(1,10000) where session_id=?
                """, seed);
        jdbc.execute("analyze assignment_sessions");
        String plan = jdbc.queryForObject("""
                explain (analyze, buffers, format json) select session_id from assignment_sessions
                where expiry_due_at is not null and greatest(expiry_due_at,expiry_retry_at)<=?
                order by greatest(expiry_due_at,expiry_retry_at),session_id for update skip locked limit 1
                """, String.class, java.sql.Timestamp.from(now));
        assertTrue(plan.contains("idx_sessions_expiry_ready"), plan);
        assertTrue(store.claim(ExpiryWorkStore.Kind.ASSIGNMENT, now, now).isEmpty());
        UUID challengeSeed = challenge(f, ChallengeStatus.PENDING, now.plusSeconds(3600));
        jdbc.update("""
                insert into challenges(challenge_id,challenger_id,opponent_id,lesson_id,start_time,end_time,status)
                select gen_random_uuid(),challenger_id,opponent_id,lesson_id,start_time,end_time,status
                from challenges cross join generate_series(1,10000) where challenge_id=?
                """, challengeSeed);
        jdbc.execute("analyze challenges");
        String challengePlan = jdbc.queryForObject("""
                explain (analyze, buffers, format json) select challenge_id from challenges
                where status in ('DRAFT','PENDING') and end_time is not null and greatest(end_time,expiry_retry_at)<=?
                order by greatest(end_time,expiry_retry_at),challenge_id for update skip locked limit 1
                """, String.class, java.sql.Timestamp.from(now));
        assertTrue(challengePlan.contains("idx_challenges_expiry_ready"), challengePlan);
        assertTrue(store.claim(ExpiryWorkStore.Kind.CHALLENGE, now, now).isEmpty());
        System.out.println("R22 assignment future-work plan: " + plan);
        System.out.println("R22 challenge future-work plan: " + challengePlan);
    }
}
