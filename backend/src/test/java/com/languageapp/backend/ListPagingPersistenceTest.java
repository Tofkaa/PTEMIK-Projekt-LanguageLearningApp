package com.languageapp.backend;

import com.languageapp.backend.config.*;
import com.languageapp.backend.dto.request.ListQuery;
import com.languageapp.backend.dto.response.CursorPage;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.exception.*;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.service.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="LIST_PAGING_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_paging_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties = {"spring.datasource.url=${LIST_PAGING_TEST_DATABASE_URL}", "spring.jpa.hibernate" +
        ".ddl-auto=validate", "spring.jpa.show-sql=false"})
class ListPagingPersistenceTest {
    @Autowired
    ListReadService lists;
    @Autowired
    AssignmentService work;
    @Autowired
    AdminService admin;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper json;
    @Autowired
    UserRepository users;
    @Autowired
    CourseRepository courses;
    @Autowired
    ClassroomRepository rooms;
    @Autowired
    ClassroomAssignmentRepository assignments;
    @Autowired
    AssignmentSessionRepository sessions;
    @Autowired
    PlatformTransactionManager manager;
    @Autowired
    ListPagingSchema schema;
    @MockitoBean
    DataSeeder seeder;
    @MockitoBean
    EmailService mail;
    @MockitoBean
    SseService sse;
    static final Instant NOW = Instant.parse("2026-11-03T12:00:00Z");
    String prefix;

    @BeforeEach
    void setup() {
        prefix = "paging" + UUID.randomUUID().toString().substring(0, 8);
    }

    ListQuery q(String cursor, int size, String text, String state, String direction) {
        return new ListQuery(cursor, size, text, state, direction);
    }

    ListQuery q(String cursor) {
        return q(cursor, 2, prefix, "ALL", "ASC");
    }

    String field(Object item, String name) {
        return json.valueToTree(item).path(name).asText();
    }

    User person(String name, Role role) {
        User u = new User();
        u.setName(name);
        u.setEmail(UUID.randomUUID() + "@example.invalid");
        u.setRole(role);
        u.setVerified(true);
        return users.saveAndFlush(u);
    }

    record Fixture(User teacher, User student, User other, UUID course, UUID room, UUID assignment, UUID session) {
    }

    Fixture fixture() {
        return new TransactionTemplate(manager).execute(status -> {
            var t = person(prefix + " teacher", Role.TEACHER);
            var u = person(prefix + " student", Role.STUDENT);
            var other = person(prefix + " other", Role.STUDENT);
            Course c = new Course();
            c.setLanguageCode(UUID.randomUUID().toString().substring(0, 8));
            c.setLanguageName("Paging");
            courses.saveAndFlush(c);
            Classroom r = new Classroom();
            r.setName(prefix + " room");
            r.setTeacher(t);
            r.setCourse(c);
            r.setInviteCode(UUID.randomUUID().toString().substring(0, 8));
            rooms.saveAndFlush(r);
            ClassroomAssignment a = new ClassroomAssignment();
            a.setClassroom(r);
            a.setTitle(prefix + " assignment");
            a.setTest(true);
            a.setHasFeedback(false);
            a.setTimeLimitMinutes(2);
            a.setAvailableUntil(NOW.plusSeconds(90));
            assignments.saveAndFlush(a);
            AssignmentSession s = new AssignmentSession();
            s.setAssignment(a);
            s.setUser(u);
            s.setStartedAt(NOW);
            s.setFinishedAt(NOW.plusSeconds(60));
            s.setFinalScore(81);
            s.setTeacherComment("PRIVATE_COMMENT");
            s.setRawAnswers(
                    "[{\"question\":\"HARD_QUESTION\",\"studentAnswer\":\"OWN_INPUT\",\"correct\":false," +
                            "\"serverCorrectAnswer\":\"SECRET_KEY\"}]");
            sessions.saveAndFlush(s);
            jdbc.update(
                    "insert into classroom_members(classroom_member_id,classroom_id,user_id,status,joined_at) values" +
                            "(?,?,?,'ACCEPTED',current_timestamp)",
                    UUID.randomUUID(), r.getClassroomId(), u.getUserId());
            return new Fixture(t, u, other, c.getCourseId(), r.getClassroomId(), a.getAssignmentId(), s.getSessionId());
        });
    }

    @Test
    void languageFilterIsExactAcrossPagesAndDoesNotExposeDraftLanguages() {
        for (String[] row : List.of(new String[]{"en", "English", " A", "PUBLISHED"},
                new String[]{"en", "English", " B", "PUBLISHED"},
                new String[]{"en-US", "US English", " C", "PUBLISHED"},
                new String[]{"fr-CA", "Canadian French", " D", "DRAFT"})) {
            jdbc.update("insert into courses(course_id,language_code,language_name,title,is_active,status) values(?,?,?,?,?,?)",
                    UUID.randomUUID(), row[0], row[1], prefix + row[2], row[3].equals("PUBLISHED"), row[3]);
        }
        var firstPage = lists.courses(q(null, 1, prefix, "ALL", "ASC"), null, "EN");
        assertTrue(firstPage.hasMore());
        assertEquals("en", firstPage.items().getFirst().languageCode());
        var lastPage = lists.courses(q(firstPage.nextCursor(), 1, prefix, "ALL", "ASC"), null, "en");
        assertFalse(lastPage.hasMore());
        assertEquals(prefix + " B", lastPage.items().getFirst().title());
        assertThrows(com.languageapp.backend.exception.BadRequestException.class,
                () -> lists.courses(q(firstPage.nextCursor(), 1, prefix, "ALL", "ASC"), null, "en-US"));
        assertEquals(2, lists.adminCourses(q(null, 25, prefix, "PUBLISHED", "ASC"), "en").items().size());
        assertFalse(lists.courseLanguages(false, null).stream().anyMatch(item -> item.code().equals("fr-ca")));
        assertTrue(lists.courseLanguages(true, null).stream().anyMatch(item -> item.code().equals("fr-ca")));
    }

    @Test
    void stableTiesAndInsertBeforeBoundaryNeverDuplicateOrSkipExistingUsers() {
        List<UUID> expected = new ArrayList<>();
        for (int i = 0; i < 7; i++) expected.add(person(prefix + " same", Role.STUDENT).getUserId());
        var first = lists.users(q(null));
        assertEquals(2, first.items().size());
        assertTrue(first.hasMore());
        person(prefix + " aaa", Role.STUDENT);
        List<String> seen = new ArrayList<>();
        first.items().forEach(x -> seen.add(field(x, "userId")));
        String cursor = first.nextCursor();
        while (cursor != null) {
            var page = lists.users(q(cursor));
            page.items().forEach(x -> seen.add(field(x, "userId")));
            cursor = page.nextCursor();
        }
        assertEquals(expected.size(), seen.size());
        assertEquals(new HashSet<>(expected.stream().map(UUID::toString).toList()), new HashSet<>(seen));
        assertEquals(prefix + " aaa", field(lists.users(q(null)).items().getFirst(), "name"));
    }

    @Test
    void searchTreatsSqlWildcardsLiterallyAndListsDeletedAndInactiveAccounts() {
        var u = person(prefix + " %_!", Role.DELETED);
        jdbc.update("update users set is_active=false where user_id=?", u.getUserId());
        person(prefix + " aaa", Role.STUDENT);
        var page = lists.users(q(null, 25, "%_!", "INACTIVE", "DESC"));
        assertEquals(1, page.items().size());
        assertEquals(u.getUserId().toString(), field(page.items().getFirst(), "userId"));
    }

    @Test
    void adminListsFindFullUuidsBeyondTextSearchWithoutChangingParentScope() {
        var f = fixture();
        UUID topic = UUID.randomUUID(), lesson = UUID.randomUUID(), exercise = UUID.randomUUID();
        UUID logId = UUID.randomUUID();
        jdbc.update(
                "insert into admin_logs(log_id,admin_id,target_user_id,action_type,details,logged_at) values(?,?,?," +
                        "'UUID_SEARCH','{}',current_timestamp)",
                logId, f.teacher.getUserId(), f.student.getUserId());
        jdbc.update("insert into lesson_topics(topic_id,course_id,name,is_active) values(?,?,?,true)", topic, f.course,
                "UUID topic");
        jdbc.update("insert into lessons(lesson_id,topic_id,title,order_index,is_active) values(?,?,?,1,true)", lesson,
                topic, "UUID lesson");
        jdbc.update(
                "insert into exercises(exercise_id,lesson_id,difficulty,type,content,correct_answer,is_active) values" +
                        "(?,?,'EASY','MULTIPLE_CHOICE','{\"question\":\"UUID question\"}','{\"answer\":\"a\"}',true)",
                exercise, lesson);
        assertEquals(f.student.getUserId().toString(),
                field(lists.users(q(null, 25, f.student.getUserId().toString(), "ALL", "ASC")).items().getFirst(),
                        "userId"));
        assertEquals(f.room.toString(),
                field(lists.classrooms(q(null, 25, f.room.toString(), "ALL", "ASC")).items().getFirst(),
                        "classroomId"));
        assertEquals(f.room.toString(),
                field(lists.classrooms(q(null, 25, f.teacher.getUserId().toString(), "ALL", "ASC")).items().getFirst(),
                        "classroomId"));
        assertEquals(f.course.toString(),
                field(lists.adminCourses(q(null, 25, f.course.toString(), "ALL", "ASC")).items().getFirst(),
                        "courseId"));
        assertEquals(topic.toString(),
                field(lists.topics(q(null, 25, topic.toString(), "ALL", "ASC")).items().getFirst(), "topicId"));
        assertEquals(topic.toString(),
                field(lists.topics(q(null, 25, f.course.toString(), "ALL", "ASC")).items().getFirst(), "topicId"));
        assertEquals(lesson.toString(),
                field(lists.lessons(topic, q(null, 25, lesson.toString(), "ALL", "ASC")).items().getFirst(),
                        "lessonId"));
        assertEquals(exercise.toString(),
                field(lists.exercises(lesson, q(null, 25, exercise.toString(), "ALL", "ASC")).items().getFirst(),
                        "exerciseId"));
        assertEquals(logId.toString(),
                field(lists.logs(q(null, 25, logId.toString(), "ALL", "DESC")).items().getFirst(), "logId"));
        assertEquals(logId.toString(),
                field(lists.logs(q(null, 25, f.student.getUserId().toString(), "ALL", "DESC")).items().getFirst(),
                        "logId"));
        assertTrue(lists.lessons(UUID.randomUUID(), q(null, 25, lesson.toString(), "ALL", "ASC")).items().isEmpty());
        assertTrue(lists.users(q(null, 25, f.student.getUserId().toString().substring(0, 8), "ALL", "ASC")).items()
                .isEmpty());
    }

    @Test
    void cursorsAreQueryBoundAndValidateTheirShapeAndTypedPositions() {
        for (int i = 0; i < 3; i++) person(prefix + i, Role.STUDENT);
        String cursor = lists.users(q(null)).nextCursor();
        assertThrows(BadRequestException.class, () -> lists.users(q(cursor, 2, "other", "ALL", "ASC")));
        assertThrows(BadRequestException.class, () -> lists.users(q(cursor, 2, prefix, "ALL", "DESC")));
        for (String bad : List.of("not-base64!", "abcd", Base64.getUrlEncoder().encodeToString("x\ny\nz".getBytes())))
            assertThrows(BadRequestException.class, () -> lists.users(q(bad)));
        assertThrows(BadRequestException.class, () -> q(null, 101, "", "ALL", "ASC"));
        assertThrows(BadRequestException.class, () -> q(null, 0, "", "ALL", "ASC"));
        assertThrows(BadRequestException.class, () -> q(null, 1, "x".repeat(101), "ALL", "ASC"));
        assertThrows(BadRequestException.class, () -> q(null, 1, "", "ALL", "DROP TABLE"));
        assertThrows(BadRequestException.class, () -> lists.users(q(null, 1, "", "UNKNOWN", "ASC")));
    }

    void word(Fixture f, UUID owner, String word, int level, int seconds) {
        jdbc.update(
                "insert into student_vocabulary(vocabulary_id,user_id,course_id,word,translation,srs_level," +
                        "first_seen_at,next_practice_at) values(?,?,?,?,?,?,?,?)",
                UUID.randomUUID(), owner, f.course, word, "meaning", level, java.sql.Timestamp.from(NOW),
                java.sql.Timestamp.from(NOW.plusSeconds(seconds)));
    }

    @Test
    void vocabularyUsesRealInstantsBothDirectionsAndIsolatesOwnerCourseAndLearningState() {
        var f = fixture();
        word(f, f.student.getUserId(), "earlier", 1, 0);
        word(f, f.student.getUserId(), "same", 2, 0);
        word(f, f.student.getUserId(), "later", 4, 60);
        word(f, f.other.getUserId(), "FOREIGN_WORD", 6, 0);
        var first = lists.vocabulary(f.student.getEmail(), f.course, q(null, 2, "", "ALL", "ASC"));
        assertEquals(2, first.items().size());
        assertEquals("later",
                field(lists.vocabulary(f.student.getEmail(), f.course, q(first.nextCursor(), 2, "", "ALL", "ASC"))
                        .items().getFirst(), "word"));
        assertEquals("later",
                field(lists.vocabulary(f.student.getEmail(), f.course, q(null, 2, "", "ALL", "DESC")).items()
                        .getFirst(), "word"));
        assertEquals(1,
                lists.vocabulary(f.student.getEmail(), f.course, q(null, 25, "", "MASTERED", "ASC")).items().size());
        assertEquals(2,
                lists.vocabulary(f.student.getEmail(), f.course, q(null, 25, "", "LEARNING", "ASC")).items().size());
        assertTrue(lists.vocabulary(f.student.getEmail(), UUID.randomUUID(), q(null, 25, "", "ALL", "ASC")).items()
                .isEmpty());
        assertThrows(BadRequestException.class,
                () -> lists.vocabulary(f.other.getEmail(), f.course, q(first.nextCursor(), 2, "", "ALL", "ASC")));
    }

    @Test
    void roleAndSrsFiltersApplyBeforeCursorPaging() {
        var f = fixture();
        person(prefix + " extra student", Role.STUDENT);
        assertEquals(3, lists.users(q(null, 25, prefix, "ALL", "ASC"), "STUDENT").items().size());
        assertEquals(1, lists.users(q(null, 25, prefix, "ALL", "ASC"), "TEACHER").items().size());
        assertThrows(BadRequestException.class, () -> lists.users(q(null, 25, prefix, "ALL", "ASC"), "OWNER"));
        word(f, f.student.getUserId(), "zero", 0, 60);
        word(f, f.student.getUserId(), "one", 1, 0);
        word(f, f.student.getUserId(), "six", 6, -60);
        var ascending = lists.vocabulary(f.student.getEmail(), f.course, q(null, 2, "", "ALL", "ASC"), "ALL", false,
                "ALL", "SRS_LEVEL");
        assertEquals(List.of("zero", "one"), ascending.items().stream().map(row -> field(row, "word")).toList());
        assertEquals("six",
                field(lists.vocabulary(f.student.getEmail(), f.course, q(ascending.nextCursor(), 2, "", "ALL", "ASC"),
                        "ALL", false, "ALL", "SRS_LEVEL").items().getFirst(), "word"));
        assertEquals("six",
                field(lists.vocabulary(f.student.getEmail(), f.course, q(null, 25, "", "ALL", "DESC"), "ALL", false,
                        "ALL", "SRS_LEVEL").items().getFirst(), "word"));
        assertEquals("one",
                field(lists.vocabulary(f.student.getEmail(), f.course, q(null, 25, "", "ALL", "ASC"), "ALL", false, "1",
                        "NEXT_PRACTICE").items().getFirst(), "word"));
        assertThrows(BadRequestException.class,
                () -> lists.vocabulary(f.student.getEmail(), f.course, q(null, 25, "", "ALL", "ASC"), "ALL", false, "7",
                        "SRS_LEVEL"));
    }

    @Test
    void curriculumReturnsBoundedSummariesAndFetchesFullPreviewSeparately() {
        var f = fixture();
        UUID topic = UUID.randomUUID(), lesson = UUID.randomUUID(), exercise = UUID.randomUUID();
        jdbc.update("insert into lesson_topics(topic_id,course_id,name,is_active) values(?,?,?,true)", topic, f.course,
                prefix + " topic");
        jdbc.update("insert into lessons(lesson_id,topic_id,title,order_index,is_active) values(?,?,?,1,true)", lesson,
                topic, "Lesson");
        jdbc.update(
                "insert into exercises(exercise_id,lesson_id,difficulty,type,content,correct_answer,is_active) values" +
                        "(?,?,'EASY','MULTIPLE_CHOICE','{\"question\":\"Question\"," +
                        "\"questionParts\":[{\"text\":\"Question\",\"lang\":\"en\"}]}','{\"answer\":\"SECRET_KEY\"}'," +
                        "false)",
                exercise, lesson);
        String topics = json.writeValueAsString(lists.topics(q(null)));
        assertFalse(topics.contains("lessons"));
        assertFalse(topics.contains("SECRET_KEY"));
        assertEquals(1, lists.lessons(topic, q(null, 1, "", "ALL", "ASC")).items().size());
        String ex = json.writeValueAsString(lists.exercises(lesson, q(null, 1, "", "INACTIVE", "ASC")));
        assertFalse(ex.contains("SECRET_KEY"));
        assertFalse(ex.contains("correctAnswer"));
        assertTrue(ex.contains("questionParts"));
        assertTrue(ex.contains("Question"));
        assertTrue(json.writeValueAsString(admin.getExercisePreview(exercise)).contains("SECRET_KEY"));
        assertTrue(lists.exercises(UUID.randomUUID(), q(null, 1, "", "ALL", "ASC")).items().isEmpty());
    }

    @Test
    void classroomRestorationUsesDirectLookupAndInactiveRoomsRemainSearchable() {
        var f = fixture();
        jdbc.update("update classrooms set is_active=false where classroom_id=?", f.room);
        var page = lists.classrooms(q(null, 25, prefix, "INACTIVE", "ASC"));
        assertEquals(1, page.items().size());
        assertEquals(f.room.toString(), field(page.items().getFirst(), "classroomId"));
        admin.toggleClassroomStatus(f.room, true, f.teacher.getEmail());
        assertEquals(1, lists.classrooms(q(null, 25, prefix, "ACTIVE", "ASC")).items().size());
    }

    @Test
    void logOrderAndPagingStayStableWhenNewEventsArrive() {
        var f = fixture();
        for (int i = 0; i < 4; i++)
            jdbc.update(
                    "insert into admin_logs(log_id,admin_id,action_type,details,logged_at) values(?,?,'PAGING',?,?)",
                    UUID.randomUUID(), f.teacher.getUserId(), prefix, java.sql.Timestamp.from(NOW));
        var first = lists.logs(q(null, 2, prefix, "ALL", "DESC"));
        jdbc.update("insert into admin_logs(log_id,admin_id,action_type,details,logged_at) values(?,?,'PAGING',?,?)",
                UUID.randomUUID(), f.teacher.getUserId(), prefix, java.sql.Timestamp.from(NOW.plusSeconds(1)));
        var next = lists.logs(q(first.nextCursor(), 2, prefix, "ALL", "DESC"));
        assertEquals(2, next.items().size());
        assertFalse(next.hasMore());
        Set<String> ids = new HashSet<>();
        first.items().forEach(x -> ids.add(field(x, "logId")));
        next.items().forEach(x -> ids.add(field(x, "logId")));
        assertEquals(4, ids.size());
    }

    @Test
    void sessionPagesNeverLoadOrPublishAnswerPayloadAndDetailRetainsPublicationPolicy() {
        var f = fixture();
        var student = work.sessionPage(f.assignment, f.student.getEmail(), false, q(null, 25, "", "ALL", "DESC"));
        var s = student.items().getFirst();
        assertFalse(s.isResultsAvailable());
        assertNull(s.getFinalScore());
        assertNull(s.getTeacherComment());
        assertTrue(s.getAnswers().isEmpty());
        assertTrue(work.publishedSession(f.session, f.student.getEmail()).getAnswers().isEmpty());
        var teacher = work.sessionPage(f.assignment, f.teacher.getEmail(), true, q(null, 25, "", "ALL", "DESC"));
        assertEquals(81, teacher.items().getFirst().getFinalScore());
        assertTrue(teacher.items().getFirst().getAnswers().isEmpty());
        assertEquals("OWN_INPUT",
                work.publishedSession(f.session, f.teacher.getEmail()).getAnswers().getFirst().getStudentAnswer());
        jdbc.update("update assignment_sessions set is_graded=true where session_id=?", f.session);
        assertTrue(work.publishedSession(f.session, f.student.getEmail()).isResultsAvailable());
        assertEquals(1, work.submissionSummary(f.assignment, f.teacher.getEmail()).total());
        assertTrue(json.writeValueAsString(work.submissionSummary(f.assignment, f.teacher.getEmail()))
                .contains("HARD_QUESTION"));
    }

    @Test
    void sessionScopeIsRecheckedForEveryPageAndDetail() {
        var f = fixture();
        assertThrows(ForbiddenException.class, () -> work.sessionPage(f.assignment, f.other.getEmail(), true, q(null)));
        assertThrows(RuntimeException.class, () -> work.sessionPage(f.assignment, f.other.getEmail(), false, q(null)));
        assertThrows(ForbiddenException.class, () -> work.publishedSession(f.session, f.other.getEmail()));
        assertThrows(ForbiddenException.class, () -> work.submissionSummary(f.assignment, f.other.getEmail()));
        jdbc.update("update classrooms set is_active=false where classroom_id=?", f.room);
        assertThrows(RuntimeException.class, () -> work.publishedSession(f.session, f.student.getEmail()));
    }

    @Test
    void pageSizeIsBoundedWithLargeHistoryAndIndexesAreIdempotent() {
        var f = fixture();
        jdbc.update(
                "insert into admin_logs(log_id,admin_id,action_type,details,logged_at) select gen_random_uuid(),?," +
                        "'PAGING',?,?::timestamptz from generate_series(1,10000)",
                f.teacher.getUserId(), prefix, NOW.toString());
        var page = lists.logs(q(null, 25, prefix, "ALL", "DESC"));
        assertEquals(25, page.items().size());
        assertTrue(page.hasMore());
        jdbc.execute("analyze admin_logs");
        String plan = String.join("\n", jdbc.queryForList(
                "explain (analyze,buffers) select log_id from admin_logs order by logged_at desc,log_id desc limit 26",
                String.class));
        assertTrue(plan.contains("idx_r24_logs_time"), plan);
        assertFalse(plan.contains("Sort  ("), plan);
        int before = jdbc.queryForObject("select count(*) from pg_indexes where indexname like 'idx_r24_%'",
                Integer.class);
        schema.run(null);
        assertEquals(before,
                jdbc.queryForObject("select count(*) from pg_indexes where indexname like 'idx_r24_%'", Integer.class));
    }

    @Test
    void challengePagesFilterMembershipPhaseAndExpiryBeforePagination() {
        var f = fixture();
        UUID topic = UUID.randomUUID(), lesson = UUID.randomUUID();
        jdbc.update("insert into lesson_topics(topic_id,course_id,name,is_active) values(?,?,?,true)", topic, f.course,
                prefix);
        jdbc.update("insert into lessons(lesson_id,topic_id,title,order_index,is_active) values(?,?,?,1,true)", lesson,
                topic, prefix);
        for (String state : List.of("COMPLETED", "DECLINED", "EXPIRED", "DRAFT", "PENDING"))
            jdbc.update(
                    "insert into challenges(challenge_id,challenger_id,opponent_id,lesson_id,status,start_time," +
                            "end_time,target_difficulty) values(?,?,?,?,?,current_timestamp," +
                            "current_timestamp+interval '1 day','EASY')",
                    UUID.randomUUID(), f.student.getUserId(), f.teacher.getUserId(), lesson, state);
        jdbc.update(
                "insert into challenges(challenge_id,challenger_id,opponent_id,lesson_id,status,start_time,end_time," +
                        "target_difficulty) values(?,?,?,?,'PENDING',current_timestamp-interval '2 days'," +
                        "current_timestamp-interval '1 day','EASY')",
                UUID.randomUUID(), f.student.getUserId(), f.teacher.getUserId(), lesson);
        var first = lists.challenges(f.student.getEmail(), true, q(null, 2, "", "ALL", "DESC"));
        assertEquals(2, first.items().size());
        assertTrue(first.hasMore());
        assertEquals(1,
                lists.challenges(f.student.getEmail(), true, q(first.nextCursor(), 2, "", "ALL", "DESC")).items()
                        .size());
        assertEquals(2, lists.challenges(f.student.getEmail(), false, q(null, 25, "", "ALL", "ASC")).items().size());
        assertTrue(lists.challenges(f.other.getEmail(), true, q(null, 25, "", "ALL", "DESC")).items().isEmpty());
        assertThrows(BadRequestException.class,
                () -> lists.challenges(f.student.getEmail(), false, q(first.nextCursor(), 2, "", "ALL", "DESC")));
    }

    @Test
    void sessionsPageAcrossTimestampTiesWithoutShiftingWhenAnotherSubmissionArrives() {
        var f = fixture();
        for (int i = 0; i < 5; i++)
            jdbc.update(
                    "insert into assignment_sessions(session_id,assignment_id,user_id,started_at,finished_at," +
                            "is_graded,draft_revision,timing_initialized) values(?,?,?,?,?,false,0,false)",
                    UUID.randomUUID(), f.assignment, f.student.getUserId(), java.sql.Timestamp.from(NOW),
                    java.sql.Timestamp.from(NOW.plusSeconds(30)));
        var first = work.sessionPage(f.assignment, f.teacher.getEmail(), true, q(null, 2, "", "ALL", "DESC"));
        jdbc.update(
                "insert into assignment_sessions(session_id,assignment_id,user_id,started_at,finished_at,is_graded," +
                        "draft_revision,timing_initialized) values(?,?,?,?,?,false,0,false)",
                UUID.randomUUID(), f.assignment, f.student.getUserId(), java.sql.Timestamp.from(NOW.plusSeconds(30)),
                java.sql.Timestamp.from(NOW.plusSeconds(50)));
        Set<UUID> seen = new HashSet<>();
        first.items().forEach(s -> seen.add(s.getSessionId()));
        String cursor = first.nextCursor();
        while (cursor != null) {
            var page = work.sessionPage(f.assignment, f.teacher.getEmail(), true, q(cursor, 2, "", "ALL", "DESC"));
            page.items().forEach(s -> assertTrue(seen.add(s.getSessionId())));
            cursor = page.nextCursor();
        }
        assertEquals(6, seen.size());
        assertTrue(seen.contains(f.session));
    }
}
