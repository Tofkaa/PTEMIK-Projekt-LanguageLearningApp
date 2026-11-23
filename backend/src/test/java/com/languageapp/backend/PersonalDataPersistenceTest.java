package com.languageapp.backend;

import com.languageapp.backend.config.DataSeeder;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.enums.*;
import com.languageapp.backend.exception.ExportTooLargeException;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.service.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

@EnabledIfEnvironmentVariable(named="PERSONAL_DATA_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_personal_data_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties = {"spring.datasource.url=${PERSONAL_DATA_TEST_DATABASE_URL}", "spring.jpa.hibernate" +
        ".ddl-auto=validate", "spring.jpa.show-sql=false"})
class PersonalDataPersistenceTest {
    @Autowired
    UserService profiles;
    @Autowired
    PersonalDataLifecycle lifecycle;
    @Autowired
    ProfileMediaCleanup cleanup;
    @Autowired
    UserRepository users;
    @Autowired
    CourseRepository courses;
    @Autowired
    ClassroomRepository classrooms;
    @Autowired
    ClassroomAssignmentRepository assignments;
    @Autowired
    AssignmentSessionRepository sessions;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    PlatformTransactionManager manager;
    @Autowired
    PasswordEncoder passwords;
    @Autowired
    ObjectMapper json;
    @Autowired
    com.languageapp.backend.security.AuthenticationService authentication;
    @Autowired
    LegacyPersonalDataCleanup legacy;
    @MockitoBean
    DataSeeder seeder;
    @MockitoBean
    EmailService mail;
    @MockitoBean
    ImageStorageService images;
    @MockitoBean
    SseService sse;
    @MockitoBean
    Clock clock;
    TransactionTemplate tx;
    static final Instant NOW = Instant.parse("2026-11-02T12:00:00Z");

    record Fixture(User student, User other, User teacher, UUID course, UUID room, UUID assignment, UUID session) {
    }

    @BeforeEach
    void setup() {
        tx = new TransactionTemplate(manager);
        when(clock.instant()).thenReturn(NOW);
        jdbc.update("delete from media_deletion_tasks");
    }

    Fixture fixture() {
        return tx.execute(status -> {
            User student = person(Role.STUDENT), other = person(Role.STUDENT), teacher = person(Role.TEACHER);
            Course c = new Course();
            c.setLanguageCode(UUID.randomUUID().toString().substring(0, 8));
            c.setLanguageName("Fixture");
            courses.saveAndFlush(c);
            Classroom room = new Classroom();
            room.setTeacher(teacher);
            room.setCourse(c);
            room.setName("Shared room");
            room.setInviteCode(UUID.randomUUID().toString().substring(0, 8));
            classrooms.saveAndFlush(room);
            ClassroomAssignment a = new ClassroomAssignment();
            a.setClassroom(room);
            a.setTitle("Strict test");
            a.setTest(true);
            a.setHasFeedback(false);
            assignments.saveAndFlush(a);
            AssignmentSession s = new AssignmentSession();
            s.setAssignment(a);
            s.setUser(student);
            s.setStartedAt(NOW);
            s.setFinishedAt(NOW);
            s.setFinalScore(91);
            s.setTeacherScore(92);
            s.setTeacherComment("PRIVATE_COMMENT");
            s.setRawAnswers(
                    "[{\"studentAnswer\":\"OWN_SUBMITTED\",\"serverCorrectAnswer\":\"SECRET_ANSWER_KEY\"," +
                            "\"correct\":true}]");
            s.setDraftState("{\"currentAnswer\":\"OWN_INPUT\"}");
            sessions.saveAndFlush(s);
            AssignmentSession foreign = new AssignmentSession();
            foreign.setAssignment(a);
            foreign.setUser(other);
            foreign.setStartedAt(NOW);
            foreign.setDraftState("OTHER_PUPIL_PRIVATE");
            sessions.saveAndFlush(foreign);
            jdbc.update(
                    "insert into student_vocabulary(vocabulary_id,user_id,course_id,word,translation,srs_level," +
                            "first_seen_at,next_practice_at) values(?,?,?,?,?,0,?,?)",
                    UUID.randomUUID(), student.getUserId(), c.getCourseId(), "ownword", "owntranslation",
                    java.sql.Timestamp.from(NOW), java.sql.Timestamp.from(NOW));
            jdbc.update(
                    "insert into friendships(friendship_id,user_id,friend_id,status,created_at) values(?,?,?," +
                            "'ACCEPTED',?)",
                    UUID.randomUUID(), student.getUserId(), other.getUserId(), java.sql.Timestamp.from(NOW));
            jdbc.update(
                    "insert into verification_tokens(token_id,user_id,token,created_at,expiry_date) values(?,?,?," +
                            "current_timestamp,current_timestamp+interval '1 hour')",
                    UUID.randomUUID(), student.getUserId(), "VERIFY_SECRET_" + UUID.randomUUID());
            jdbc.update(
                    "insert into password_reset_tokens(token_id,user_id,token,created_at,expiry_date) values(?,?,?," +
                            "current_timestamp,current_timestamp+interval '1 hour')",
                    UUID.randomUUID(), student.getUserId(), "RESET_SECRET_" + UUID.randomUUID());
            jdbc.update(
                    "insert into refresh_tokens(refresh_token_id,user_id,token_hash,created_at,expiry_date) values(?," +
                            "?,?,current_timestamp,current_timestamp+interval '1 hour')",
                    UUID.randomUUID(), student.getUserId(), "REFRESH_SECRET_" + UUID.randomUUID());
            jdbc.update(
                    "insert into email_change_tokens(id,user_id,otp_code,new_email,expiry_date,failed_attempts) " +
                            "values(?,?,'987654','new@example.invalid',current_timestamp+interval '1 hour',0)",
                    UUID.randomUUID(), student.getUserId());
            jdbc.update(
                    "insert into classroom_members(classroom_member_id,classroom_id,user_id,status,joined_at) values" +
                            "(?,?,?,'ACCEPTED',current_timestamp)",
                    UUID.randomUUID(), room.getClassroomId(), student.getUserId());
            jdbc.update(
                    "insert into assignment_accommodations(id,assignment_id,user_id,extra_minutes,unlimited) values" +
                            "(?,?,?,5,false)",
                    UUID.randomUUID(), a.getAssignmentId(), student.getUserId());
            jdbc.update(
                    "insert into oauth_identities(id,user_id,provider,subject,linked_at) values(?,?,'DISCORD',?," +
                            "current_timestamp)",
                    UUID.randomUUID(), student.getUserId(), UUID.randomUUID().toString());
            jdbc.update(
                    "insert into admin_logs(log_id,admin_id,target_user_id,action_type,details,logged_at) values(?,?," +
                            "?,'ROLE_CHANGED',?,current_timestamp)",
                    UUID.randomUUID(), teacher.getUserId(), student.getUserId(), "legacy " + student.getEmail());
            return new Fixture(student, other, teacher, c.getCourseId(), room.getClassroomId(), a.getAssignmentId(),
                    s.getSessionId());
        });
    }

    User person(Role role) {
        User u = new User();
        u.setName("Private Name");
        u.setEmail(UUID.randomUUID() + "@example.invalid");
        u.setRole(role);
        u.setPasswordHash(passwords.encode("Example-passphrase-2026!"));
        u.setVerified(true);
        return users.saveAndFlush(u);
    }

    @Test
    void exportIncludesOwnVocabularyRelationshipsAndDraftButNeverCredentialsOrUnpublishedGrades() {
        Fixture f = fixture();
        String data = json.writeValueAsString(profiles.exportUserData(f.student.getEmail()));
        assertTrue(data.contains("ownword"));
        assertTrue(data.contains("relationships"));
        assertTrue(data.contains("OWN_INPUT"));
        assertTrue(data.contains("OWN_SUBMITTED"));
        for (String secret : List.of("SECRET_ANSWER_KEY", "PRIVATE_COMMENT", "OTHER_PUPIL_PRIVATE", "VERIFY_SECRET_",
                "RESET_SECRET_", "REFRESH_SECRET_", "987654", "passwordHash", f.other.getEmail()))
            assertFalse(data.contains(secret), secret);
        var exported = (List<?>) profiles.exportUserData(f.student.getEmail()).get("assignmentSessions");
        var row = (Map<?, ?>) exported.getFirst();
        assertEquals(false, row.get("results_visible"));
        assertNull(row.get("final_score"));
        jdbc.update("update assignment_sessions set is_graded=true where session_id=?", f.session);
        data = json.writeValueAsString(profiles.exportUserData(f.student.getEmail()));
        assertTrue(data.contains("SECRET_ANSWER_KEY"));
        assertTrue(data.contains("PRIVATE_COMMENT"));
        jdbc.update("update classroom_assignments set is_active=false where assignment_id=?", f.assignment);
        assertTrue(json.writeValueAsString(profiles.exportUserData(f.student.getEmail())).contains("OWN_INPUT"));
        String teacher = json.writeValueAsString(profiles.exportUserData(f.teacher.getEmail()));
        assertTrue(teacher.contains("authoredAssignments"));
        assertFalse(teacher.contains("OWN_INPUT"));
        assertFalse(teacher.contains("OTHER_PUPIL_PRIVATE"));
    }

    @Test
    void oversizedExportsFailBeforeReturningAPartialFile() {
        Fixture f = fixture();
        jdbc.update(
                "insert into student_vocabulary(vocabulary_id,user_id,course_id,word,translation,srs_level," +
                        "first_seen_at,next_practice_at) select gen_random_uuid(),?,?,'word'||n,'meaning',0," +
                        "current_timestamp,current_timestamp from generate_series(1,10001) n",
                f.student.getUserId(), f.course);
        assertThrows(ExportTooLargeException.class, () -> profiles.exportUserData(f.student.getEmail()));
        assertEquals(10002,
                jdbc.queryForObject("select count(*) from student_vocabulary where user_id=?", Integer.class,
                        f.student.getUserId()));
    }

    @Test
    void aSingleLargeLegacyDraftAlsoHitsTheByteBudget() {
        Fixture f = fixture();
        jdbc.update("update assignment_sessions set draft_state=repeat('x',11*1024*1024) where session_id=?",
                f.session);
        assertThrows(ExportTooLargeException.class, () -> profiles.exportUserData(f.student.getEmail()));
    }

    @Test
    void deletionScrubsPrivateRowsAndLegacyAuditDetailsButRetainsPseudonymousScoresAndOtherPupils() {
        Fixture f = fixture();
        String verification = jdbc.queryForObject("select token from verification_tokens where user_id=?", String.class,
                f.student.getUserId());
        String reset = jdbc.queryForObject("select token from password_reset_tokens where user_id=?", String.class,
                f.student.getUserId());
        profiles.deleteAndAnonymizeMyAccount(f.student.getEmail(), "Example-passphrase-2026!", true);
        assertThrows(com.languageapp.backend.exception.BadRequestException.class,
                () -> authentication.verifyEmail(verification));
        assertThrows(com.languageapp.backend.exception.BadRequestException.class,
                () -> authentication.resetPassword(reset, "Another-passphrase-2026!"));
        User erased = users.findById(f.student.getUserId()).orElseThrow();
        assertFalse(erased.isActive());
        assertEquals(Role.DELETED, erased.getRole());
        for (String table : List.of("verification_tokens", "password_reset_tokens", "refresh_tokens",
                "email_change_tokens", "oauth_identities", "student_vocabulary", "friendships", "classroom_members",
                "assignment_accommodations"))
            assertEquals(0, jdbc.queryForObject("select count(*) from " + table + " where user_id=?", Integer.class,
                    f.student.getUserId()));
        var own = jdbc.queryForMap("select * from assignment_sessions where session_id=?", f.session);
        assertEquals(91, own.get("final_score"));
        assertNull(own.get("raw_answers"));
        assertNull(own.get("draft_state"));
        assertNull(own.get("teacher_comment"));
        assertEquals("OTHER_PUPIL_PRIVATE",
                jdbc.queryForObject("select draft_state from assignment_sessions where user_id=?", String.class,
                        f.other.getUserId()));
        assertFalse(jdbc.queryForObject("select details from admin_logs where target_user_id=?", String.class,
                f.student.getUserId()).contains(f.student.getEmail()));
        profiles.deleteAndAnonymizeMyAccount(f.teacher.getEmail(), "Example-passphrase-2026!", true);
        assertEquals(false,
                jdbc.queryForObject("select is_active from classrooms where classroom_id=?", Boolean.class, f.room));
        assertEquals("OTHER_PUPIL_PRIVATE",
                jdbc.queryForObject("select draft_state from assignment_sessions where user_id=?", String.class,
                        f.other.getUserId()));
    }

    @Test
    void rollbackRestoresPrivateDataAndDoesNotPublishMediaDeletion() throws Exception {
        Fixture f = fixture();
        String url = "https://res.cloudinary.com/fixture/image/upload/v1/languageapp/profiles/owned.png";
        jdbc.update("update users set profile_picture_url=? where user_id=?", url, f.student.getUserId());
        when(images.managedProfilePublicId(url)).thenReturn(Optional.of("languageapp/profiles/owned"));
        assertThrows(IllegalStateException.class, () -> tx.execute(status -> {
            profiles.deleteAndAnonymizeMyAccount(f.student.getEmail(), "Example-passphrase-2026!", true);
            throw new IllegalStateException("rollback");
        }));
        assertEquals(0, jdbc.queryForObject("select count(*) from media_deletion_tasks", Integer.class));
        assertTrue(users.findById(f.student.getUserId()).orElseThrow().isActive());
        assertEquals(1, jdbc.queryForObject("select count(*) from verification_tokens where user_id=?", Integer.class,
                f.student.getUserId()));
        assertTrue(jdbc.queryForObject("select raw_answers from assignment_sessions where session_id=?", String.class,
                f.session).contains("SECRET_ANSWER_KEY"));
        verify(images, never()).deleteProfileImage(anyString());
    }

    @Test
    void durableMediaFailureRetriesAfterDelayAndDeletionIsOutsideDatabaseTransaction() throws Exception {
        Fixture f = fixture();
        String url = "https://res.cloudinary.com/fixture/image/upload/v1/languageapp/profiles/owned.png";
        when(images.managedProfilePublicId(url)).thenReturn(Optional.of("languageapp/profiles/owned"));
        tx.executeWithoutResult(s -> cleanup.enqueue(url));
        doThrow(new IOException("fixture outage")).doAnswer(call -> {
            assertFalse(
                    org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
            return null;
        }).when(images).deleteProfileImage("languageapp/profiles/owned");
        assertEquals(0, cleanup.drain());
        assertEquals(0, cleanup.drain());
        assertEquals(1, jdbc.queryForObject("select attempts from media_deletion_tasks", Integer.class));
        when(clock.instant()).thenReturn(NOW.plusSeconds(3601));
        assertEquals(1, cleanup.drain());
        assertEquals(0, jdbc.queryForObject("select count(*) from media_deletion_tasks", Integer.class));
        verify(images, times(2)).deleteProfileImage("languageapp/profiles/owned");
    }

    @Test
    void uploadReplacementAndDeletedAccountRaceQueueTheCorrectManagedAsset() {
        Fixture f = fixture();
        when(images.managedProfilePublicId("old")).thenReturn(Optional.of("languageapp/profiles/old"));
        when(images.managedProfilePublicId("orphan")).thenReturn(Optional.of("languageapp/profiles/orphan"));
        jdbc.update("update users set profile_picture_url='old' where user_id=?", f.student.getUserId());
        assertTrue(cleanup.adoptUploaded(f.student.getUserId(), "new"));
        assertEquals("new", users.findById(f.student.getUserId()).orElseThrow().getProfilePictureUrl());
        jdbc.update("update users set is_active=false where user_id=?", f.student.getUserId());
        assertFalse(cleanup.adoptUploaded(f.student.getUserId(), "orphan"));
        assertEquals(2, jdbc.queryForObject("select count(*) from media_deletion_tasks", Integer.class));
        assertEquals("new", users.findById(f.student.getUserId()).orElseThrow().getProfilePictureUrl());
    }

    @Test
    void expiredMediaLeaseIsRecoveredAndAStaleAcknowledgementCannotRemoveNewWork() throws Exception {
        String url = "managed";
        when(images.managedProfilePublicId(url)).thenReturn(Optional.of("languageapp/profiles/leased"));
        tx.executeWithoutResult(s -> cleanup.enqueue(url));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(call -> {
            if (calls.incrementAndGet() == 1) {
                entered.countDown();
                assertTrue(release.await(10, TimeUnit.SECONDS));
            }
            return null;
        }).when(images).deleteProfileImage("languageapp/profiles/leased");
        var pool = Executors.newSingleThreadExecutor();
        try {
            var original = pool.submit(cleanup::drain);
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            assertEquals(0, cleanup.drain());
            when(clock.instant()).thenReturn(NOW.plusSeconds(61));
            assertEquals(1, cleanup.drain());
            // A later independent retirement of the same asset is new work with a fresh lease.
            tx.executeWithoutResult(s -> cleanup.enqueue(url));
            release.countDown();
            assertTrue(original.get(10, TimeUnit.SECONDS) >= 0);
            // The old worker may claim the new task in its next iteration, but its stale ACK cannot consume it.
            assertEquals(3, calls.get());
            assertEquals(0, jdbc.queryForObject("select count(*) from media_deletion_tasks", Integer.class));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void staleCleanupCandidateCannotAnonymizeAnAlreadyCleanedAccountAgain() throws Exception {
        Fixture f = fixture();
        jdbc.update("update users set is_active=false,password_hash='DELETED' where user_id=?", f.student.getUserId());
        long barrier = UUID.randomUUID().getLeastSignificantBits() & Long.MAX_VALUE;
        var delayed = new JdbcTemplate(jdbc.getDataSource()) {
            @Override
            public <T> List<T> queryForList(String sql, Class<T> type) {
                if (sql.contains("for update of u skip locked limit 1"))
                    sql = sql.replace("from users u where",
                            "from users u cross join (select pg_advisory_xact_lock(" + barrier +
                                    ")) r39_barrier where");
                return super.queryForList(sql, type);
            }
        };
        var node = new LegacyPersonalDataCleanup(delayed, users, profiles, manager);
        var pool = Executors.newSingleThreadExecutor();
        try (var guard = jdbc.getDataSource().getConnection(); var statement = guard.createStatement()) {
            statement.execute("select pg_advisory_lock(" + barrier + ")");
            try {
                var stale = pool.submit(node::cleanBatch);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                boolean waiting = false;
                while (System.nanoTime() < deadline) {
                    waiting = jdbc.queryForObject(
                            "select count(*) from pg_stat_activity where datname=current_database() and " +
                                    "wait_event='advisory' and query like ?",
                            Integer.class, "%pg_advisory_xact_lock(" + barrier + ")%") > 0;
                    if (waiting) break;
                    Thread.sleep(10);
                }
                assertTrue(waiting, "The second statement must hold its old snapshot before the first worker commits");
                assertEquals(1, legacy.cleanBatch());
                String erasedEmail = users.findById(f.student.getUserId()).orElseThrow().getEmail();
                long revision = jdbc.queryForObject("select draft_revision from assignment_sessions where session_id=?",
                        Long.class, f.session);
                statement.execute("select pg_advisory_unlock(" + barrier + ")");
                assertEquals(0, stale.get(15, TimeUnit.SECONDS));
                assertEquals(erasedEmail, users.findById(f.student.getUserId()).orElseThrow().getEmail());
                assertEquals(revision,
                        jdbc.queryForObject("select draft_revision from assignment_sessions where session_id=?",
                                Long.class, f.session));
                assertEquals(0, legacy.cleanBatch());
            } finally {
                statement.execute("select pg_advisory_unlock(" + barrier + ")");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void legacyDeletionBackfillIsIdempotentAndPreservesActiveUsersPrivateData() throws Exception {
        Fixture f = fixture();
        jdbc.update("update users set is_active=false,password_hash='DELETED' where user_id=?", f.student.getUserId());
        var node = new LegacyPersonalDataCleanup(jdbc, users, profiles, manager);
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var first = pool.submit(() -> {
                start.await();
                return legacy.cleanBatch();
            });
            var second = pool.submit(() -> {
                start.await();
                return node.cleanBatch();
            });
            start.countDown();
            assertEquals(1, first.get(15, TimeUnit.SECONDS) + second.get(15, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertEquals(0, legacy.cleanBatch());
        assertEquals(Role.DELETED, users.findById(f.student.getUserId()).orElseThrow().getRole());
        assertEquals(0, jdbc.queryForObject("select count(*) from student_vocabulary where user_id=?", Integer.class,
                f.student.getUserId()));
        assertNull(jdbc.queryForObject("select raw_answers from assignment_sessions where session_id=?", String.class,
                f.session));
        assertTrue(users.findById(f.other.getUserId()).orElseThrow().isActive());
        assertEquals("OTHER_PUPIL_PRIVATE",
                jdbc.queryForObject("select draft_state from assignment_sessions where user_id=?", String.class,
                        f.other.getUserId()));
    }
}
