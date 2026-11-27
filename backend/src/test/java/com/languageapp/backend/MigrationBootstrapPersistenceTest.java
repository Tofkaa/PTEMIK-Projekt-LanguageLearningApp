package com.languageapp.backend;

import com.languageapp.backend.config.migration.*;
import com.languageapp.backend.dto.request.TopicImportRequest;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.service.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="MIGRATION_BOOTSTRAP_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_migrations_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties = {"spring.datasource.url=${MIGRATION_BOOTSTRAP_TEST_DATABASE_URL}", "spring.jpa.hibernate" +
        ".ddl-auto=validate", "spring.jpa.show-sql=false", "app.bootstrap.seed.enabled=false"})
class MigrationBootstrapPersistenceTest {
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper json;
    @Autowired
    Environment environment;
    @Autowired
    SeedBootstrap bootstrap;
    @Autowired
    LessonTopicRepository topics;
    @Autowired
    AchievementRepository awards;
    @Autowired
    PlatformTransactionManager manager;
    @MockitoSpyBean
    CurriculumService curriculum;
    @MockitoBean
    EmailService mail;
    @MockitoBean
    ImageStorageService images;
    @MockitoBean
    SseService sse;
    final List<String> copies = new ArrayList<>();

    @BeforeEach
    void clearSeedFixture() {
        jdbc.execute("truncate bootstrap_seed_history,users,courses,lesson_topics,achievements cascade");
    }

    @AfterEach
    void cleanup() {
        reset(curriculum);
        for (String database : copies) {
            assertTrue(database.matches("languageapp_migrations_check_[a-f0-9]{12}"));
            jdbc.execute("drop database " + database + " with (force)");
        }
        copies.clear();
    }

    DriverManagerDataSource copy() throws Exception {
        String original;
        try (var c = Objects.requireNonNull(jdbc.getDataSource()).getConnection()) {
            original = c.getMetaData().getURL();
        }
        assertTrue(original.matches("jdbc:postgresql://[^/]+/languageapp_migrations_check_[a-zA-Z0-9_]+"));
        String name = "languageapp_migrations_check_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        assertFalse(original.endsWith("/" + name));
        jdbc.execute("create database " + name);
        copies.add(name);
        return new DriverManagerDataSource(original.substring(0, original.lastIndexOf('/') + 1) + name,
                environment.getRequiredProperty("spring.datasource.username"),
                environment.getRequiredProperty("spring.datasource.password"));
    }

    Flyway flyway(DriverManagerDataSource source) {
        return Flyway.configure().dataSource(source).defaultSchema("public").schemas("public")
                .locations("classpath:db/migration").cleanDisabled(true).baselineOnMigrate(false).load();
    }

    void migrate(DriverManagerDataSource source) {
        DatabaseMigrations.migrate(source, flyway(source), new SchemaContract(json));
    }

    void legacy(DriverManagerDataSource source) {
        Flyway.configure().configuration(flyway(source).getConfiguration()).target("1").load().migrate();
        var db = new JdbcTemplate(source);
        db.execute("drop table flyway_schema_history");
        db.execute("alter table users drop constraint users_auth_provider_check");
        db.execute("alter table email_change_tokens drop constraint fk23m460o85ijr4b1scx06vp4nj");
        db.execute(
                "alter table email_change_tokens add constraint fk_email_change_user foreign key(user_id) references " +
                        "users(user_id) on delete cascade");
    }

    void together(Runnable first, Runnable second) throws Exception {
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var a = executor.submit(() -> {
                start.await();
                first.run();
                return null;
            });
            var b = executor.submit(() -> {
                start.await();
                second.run();
                return null;
            });
            start.countDown();
            a.get(90, TimeUnit.SECONDS);
            b.get(90, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
    }

    UUID sentinel(JdbcTemplate db, String provider) {
        UUID id = UUID.randomUUID();
        db.update(
                "insert into users(user_id,name,email,auth_provider,role,is_active,is_verified,preferred_difficulty," +
                        "row_version,xp,streak,created_at,active_course_revision) values(?,?,?,?,'STUDENT',true,true," +
                        "'DYNAMIC',0,123,4,current_timestamp,0)",
                id, "Preserve me", id + "@example.invalid", provider);
        return id;
    }

    String userHash(JdbcTemplate db, UUID id) {
        return db.queryForObject("select md5(to_jsonb(u)::text) from users u where user_id=?", String.class, id);
    }

    void assertUserPreservedAfterUpgrade(JdbcTemplate db, UUID id, String before) {
        assertEquals(before, db.queryForObject("""
                select md5((to_jsonb(u) - array['hide_user_tag', 'hide_friend_code'])::text)
                from users u where user_id=?
                """, String.class, id));
        assertFalse(db.queryForObject("select hide_user_tag from users where user_id=?", Boolean.class, id));
        assertFalse(db.queryForObject("select hide_friend_code from users where user_id=?", Boolean.class, id));
    }

    int count(String table) {
        assertTrue(table.matches("[a-z_]+"));
        return jdbc.queryForObject("select count(*) from " + table, Integer.class);
    }

    String seedHash() {
        return jdbc.queryForObject(
                "select md5(coalesce(jsonb_agg(to_jsonb(h) order by seed_key)::text,'[]')) from " +
                        "bootstrap_seed_history h",
                String.class);
    }

    void completeSeedCounts() throws Exception {
        int topicCount = 0, lessonCount = 0, exerciseCount = 0;
        for (String code : List.of("en", "es", "de")) {
            var data = json.readTree(
                    new ClassPathResource("data/curriculum-" + code + ".json").getContentAsByteArray());
            topicCount += data.size();
            for (var topic : data)
                for (var lesson : topic.path("lessons")) {
                    lessonCount++;
                    exerciseCount += lesson.path("exercises").size();
                }
        }
        assertEquals(3, count("courses"));
        assertEquals(topicCount, count("lesson_topics"));
        assertEquals(lessonCount, count("lessons"));
        assertEquals(exerciseCount, count("exercises"));
        assertEquals(json.readTree(new ClassPathResource("data/achievements-seed.json").getContentAsByteArray()).size(),
                count("achievements"));
    }

    private static final int CURRENT_MIGRATION_COUNT = 18;

    @Test
    void rewardMigrationRetainsPriorIndependentAndMasteryHistoryWithoutCreditingIt() throws Exception {
        var source = copy();
        Flyway.configure().configuration(flyway(source).getConfiguration()).target("14").load().migrate();
        var db = new JdbcTemplate(source);
        UUID learner = sentinel(db, "LOCAL");
        UUID course = UUID.randomUUID(), topic = UUID.randomUUID(), lesson = UUID.randomUUID();
        db.update(
                "insert into courses(course_id,language_code,language_name,title,is_active,status,is_default) values " +
                        "(?,'en','Angol','Angol',true,'PUBLISHED',false)",
                course);
        db.update("insert into lesson_topics(topic_id,name,course_id,is_active) values (?,'Alapok',?,true)", topic,
                course);
        db.update(
                "insert into lessons(lesson_id,topic_id,title,language,order_index,is_active) values (?,?,'Lecke'," +
                        "'en',0,true)",
                lesson, topic);
        for (String difficulty : List.of("EASY", "MEDIUM")) {
            db.update(
                    "insert into exercises(exercise_id,lesson_id,type,difficulty,is_active) values (gen_random_uuid()" +
                            ",?,'TRANSLATION',?,true)",
                    lesson, difficulty);
            db.update(
                    "insert into progress(progress_id,user_id,lesson_id,is_completed,completed_difficulty) values " +
                            "(gen_random_uuid(),?,?,true,?)",
                    learner, lesson, difficulty);
        }
        db.update(
                "insert into results(result_id,user_id,lesson_id,score,is_challenge_result,is_test_result) values " +
                        "(gen_random_uuid(),?,?,75,false,false)",
                learner, lesson);
        String before = userHash(db, learner);
        migrate(source);
        assertEquals(before, userHash(db, learner));
        assertEquals(1,
                db.queryForObject("select count(*) from reward_independent_lessons where user_id = ?", Integer.class,
                        learner));
        assertEquals(1,
                db.queryForObject("select count(*) from reward_previous_mastery where user_id = ?", Integer.class,
                        learner));
        assertEquals(0, db.queryForObject("select count(*) from reward_ledger", Integer.class));
        assertEquals(9, db.queryForObject("select count(*) from reward_catalog where active", Integer.class));
    }

    @Test
    void streakMigrationKeepsTheExistingRun() throws Exception {
        var source = copy();
        Flyway.configure().configuration(flyway(source).getConfiguration()).target("11").load().migrate();
        var db = new JdbcTemplate(source);
        UUID learner = sentinel(db, "LOCAL");
        db.update("update users set last_activity_date = date '2026-10-10' where user_id = ?", learner);
        String before = userHash(db, learner);

        migrate(source);

        assertUserPreservedAfterUpgrade(db, learner, before);
        assertEquals(List.of("2026-10-07", "2026-10-08", "2026-10-09", "2026-10-10"),
                db.queryForList(
                        "select activity_day::text from daily_streak_credits where user_id=? order by activity_day",
                        String.class, learner));
    }

    @Test
    void freshStartupUsesVersionedMigrationsAndValidatedSchema() {
        assertEquals(CURRENT_MIGRATION_COUNT,
                jdbc.queryForObject("select count(*) from flyway_schema_history where success and type='SQL'",
                        Integer.class));
        assertEquals(10,
                jdbc.queryForObject("select count(*) from pg_indexes where indexname like 'idx_r24_%'", Integer.class));
        assertEquals("validate", environment.getRequiredProperty("spring.jpa.hibernate.ddl-auto"));
    }

    @Test
    void auditMigrationPreservesLegacyEventsWithoutBackfillingThem() throws Exception {
        var source = copy();
        Flyway.configure().configuration(flyway(source).getConfiguration()).target("10").load().migrate();
        var db = new JdbcTemplate(source);
        UUID actorId = sentinel(db, "LOCAL");
        UUID legacyId = UUID.randomUUID();
        db.update("""
                insert into admin_logs(log_id,admin_id,action_type,details,logged_at)
                values (?,?,'ROLE_CHANGED','Legacy event',current_timestamp)
                """, legacyId, actorId);
        String legacyRow = "select md5(to_jsonb(l)::text) from admin_logs l where log_id=?";
        String before = db.queryForObject(legacyRow, String.class, legacyId);

        migrate(source);

        assertEquals(before, db.queryForObject(legacyRow, String.class, legacyId));
        assertEquals(1, db.queryForObject(
                "select count(*) from flyway_schema_history where version='11' and success", Integer.class));
        assertEquals(0, db.queryForObject("select count(*) from audit_events", Integer.class));
        assertNotNull(db.queryForObject("""
                insert into audit_events(actor_id,action,object_type,outcome)
                values (?,'ROLE_CHANGED','ACCOUNT','SUCCEEDED') returning event_number
                """, Long.class, actorId));
    }

    @Test
    void twoFreshReplicaInitializersConvergeOnOneHistory() throws Exception {
        var source = copy();
        together(() -> migrate(source), () -> migrate(source));
        var db = new JdbcTemplate(source);
        assertEquals(CURRENT_MIGRATION_COUNT,
                db.queryForObject("select count(*) from flyway_schema_history where success", Integer.class));
        assertEquals(1, db.queryForObject("select count(*) from pg_tables where tablename='bootstrap_seed_history'",
                Integer.class));
    }

    @Test
    void twoLegacyReplicasAdoptOnlyTheVerifiedSchemaWithoutChangingExistingData() throws Exception {
        var source = copy();
        legacy(source);
        var db = new JdbcTemplate(source);
        UUID id = sentinel(db, "LOCAL");
        String before = userHash(db, id);
        together(() -> migrate(source), () -> migrate(source));
        assertUserPreservedAfterUpgrade(db, id, before);
        assertEquals(1,
                db.queryForObject("select count(*) from flyway_schema_history where type='BASELINE' and version='1'",
                        Integer.class));
        assertEquals(new SchemaContract(json).baselineDescription(),
                db.queryForObject("select description from flyway_schema_history where type='BASELINE'", String.class));
        assertEquals(1, db.queryForObject("select count(*) from flyway_schema_history where type='SQL' and version='2'",
                Integer.class));
    }

    @Test
    void courseIdentityUpgradePreservesExistingUsersAndCourseReferences() throws Exception {
        var source = copy();
        Flyway.configure().configuration(flyway(source).getConfiguration()).target("2").load().migrate();
        var db = new JdbcTemplate(source);
        UUID course = UUID.randomUUID();
        db.update(
                "insert into courses(course_id,language_code,language_name,is_active) values(?,'en','Original " +
                        "course',true)",
                course);
        UUID user = sentinel(db, "LOCAL");
        db.update("update users set active_course_id=? where user_id=?", course, user);
        String before = userHash(db, user);
        migrate(source);
        assertUserPreservedAfterUpgrade(db, user, before);
        String upgraded = userHash(db, user);
        assertEquals(course, db.queryForObject("select active_course_id from users where user_id=?", UUID.class, user));
        assertEquals("Original course",
                db.queryForObject("select title from courses where course_id=?", String.class, course));
        assertEquals(course, db.queryForObject("select course_id from courses where is_default", UUID.class));
        db.update(
                "insert into courses(course_id,language_code,language_name,title,is_active) values(?,'en','English'," +
                        "'Second course',true)",
                UUID.randomUUID());
        assertEquals(2, db.queryForObject("select count(*) from courses where language_code='en'", Integer.class));
        migrate(source);
        assertEquals(upgraded, userHash(db, user));
    }

    @Test
    void unrelatedNonemptyDatabaseCannotBeAutomaticallyBaselined() throws Exception {
        var source = copy();
        var db = new JdbcTemplate(source);
        db.execute("create table unrelated(id integer primary key)");
        assertThrows(IllegalStateException.class, () -> migrate(source));
        assertNull(db.queryForObject("select to_regclass('flyway_schema_history')", String.class));
        assertNotNull(db.queryForObject("select to_regclass('unrelated')", String.class));
    }

    @Test
    void separateFlywayDatasourceCannotMigrateAnotherDatabase() throws Exception {
        var app = copy();
        var other = copy();
        assertThrows(IllegalStateException.class,
                () -> DatabaseMigrations.migrate(app, flyway(other), new SchemaContract(json)));
        for (var source : List.of(app, other))
            assertNull(new JdbcTemplate(source).queryForObject("select to_regclass('flyway_schema_history')",
                    String.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"alter table users alter column xp type bigint", "drop index idx_r24_users_name", "create" +
            " or replace function expiry_classroom_refresh_v1() returns trigger language plpgsql as $$ begin return " +
            "new; end $$", "alter table users add constraint users_auth_provider_check check(auth_provider='LOCAL')",
            "alter table users add constraint custom_role_check check(role='STUDENT')"})
    void driftedLegacyObjectsAreRefusedBeforeAnyHistoryIsWritten(String alteration) throws Exception {
        var source = copy();
        legacy(source);
        var db = new JdbcTemplate(source);
        db.execute(alteration);
        assertThrows(IllegalStateException.class, () -> migrate(source));
        assertNull(db.queryForObject("select to_regclass('flyway_schema_history')", String.class));
    }

    @Test
    void failedTransactionalUpgradeCanBeRetriedWithoutRepairOrDataLoss() throws Exception {
        var source = copy();
        legacy(source);
        var db = new JdbcTemplate(source);
        UUID id = sentinel(db, "UNKNOWN");
        String before = userHash(db, id);
        assertThrows(RuntimeException.class, () -> migrate(source));
        assertEquals(before, userHash(db, id));
        assertNull(db.queryForObject("select to_regclass('bootstrap_seed_history')", String.class));
        assertEquals(1, db.queryForObject("select count(*) from flyway_schema_history", Integer.class));
        db.update("update users set auth_provider='LOCAL' where user_id=?", id);
        migrate(source);
        assertEquals(CURRENT_MIGRATION_COUNT,
                db.queryForObject("select count(*) from flyway_schema_history where success", Integer.class));
        assertEquals(123, db.queryForObject("select xp from users where user_id=?", Integer.class, id));
    }

    @Test
    void migrationChecksumMismatchStopsStartupAndIsNeverRepairedAutomatically() throws Exception {
        var source = copy();
        migrate(source);
        var db = new JdbcTemplate(source);
        UUID id = sentinel(db, "LOCAL");
        String before = userHash(db, id);
        db.update("update flyway_schema_history set checksum=checksum+1 where version='1'");
        int damaged = db.queryForObject("select checksum from flyway_schema_history where version='1'", Integer.class);
        assertThrows(RuntimeException.class, () -> migrate(source));
        assertEquals(before, userHash(db, id));
        assertEquals(damaged,
                db.queryForObject("select checksum from flyway_schema_history where version='1'", Integer.class));
    }

    @Test
    void changedLegacyBaselineSignatureCannotBypassV1Integrity() throws Exception {
        var source = copy();
        legacy(source);
        migrate(source);
        var db = new JdbcTemplate(source);
        db.update("update flyway_schema_history set description='unreviewed baseline' where type='BASELINE'");
        assertThrows(IllegalStateException.class, () -> migrate(source));
        assertEquals("unreviewed baseline",
                db.queryForObject("select description from flyway_schema_history where type='BASELINE'", String.class));
    }

    @Test
    void unknownFutureMigrationStopsAnOlderApplication() throws Exception {
        var source = copy();
        migrate(source);
        var db = new JdbcTemplate(source);
        db.update(
                "insert into flyway_schema_history(installed_rank,version,description,type,script,checksum," +
                        "installed_by,execution_time,success) values((select coalesce(max(installed_rank),0)+1 from " +
                        "flyway_schema_history),'999','unknown future','SQL','V999__future.sql',1,current_user,0," +
                        "true)");
        assertThrows(RuntimeException.class, () -> migrate(source));
        assertEquals(1,
                db.queryForObject("select count(*) from flyway_schema_history where version='999'", Integer.class));
    }

    @Test
    void immutableBaselineFingerprintIgnoresPlatformLineEndings() {
        String expected = new SchemaContract(json).baselineDescription();
        withLineEndings(true, () -> assertEquals(expected, new SchemaContract(json).baselineDescription()));
        withLineEndings(false, () -> assertEquals(expected, new SchemaContract(json).baselineDescription()));
    }

    @Test
    void restoredSeedOutcomeCheckAcceptsOnlyTheReviewedEquivalentPredicate() throws Exception {
        var source = copy();
        migrate(source);
        var db = new JdbcTemplate(source);
        UUID id = sentinel(db, "LOCAL");
        String before = userHash(db, id);
        var contract = new SchemaContract(json);
        String fingerprint = contract.baselineDescription();
        String restored = "CHECK (((outcome)::text = ANY (ARRAY[('REGISTERED'::character varying)::text, " +
                "('CREATED'::character varying)::text, ('ADOPTED'::character varying)::text])))";
        db.execute("alter table bootstrap_seed_history drop constraint bootstrap_seed_history_outcome_check");
        db.execute(
                "alter table bootstrap_seed_history add constraint bootstrap_seed_history_outcome_check " + restored);
        assertEquals(restored, db.queryForObject(
                "select pg_get_constraintdef(oid) from pg_constraint where " +
                        "conrelid='bootstrap_seed_history'::regclass and " +
                        "conname='bootstrap_seed_history_outcome_check'",
                String.class));
        migrate(source);
        assertEquals(before, userHash(db, id));
        assertEquals(fingerprint, new SchemaContract(json).baselineDescription());
        for (String alteration : List.of(restored.replace("ADOPTED", "UNREVIEWED"), restored + " NOT VALID")) {
            db.execute("alter table bootstrap_seed_history drop constraint bootstrap_seed_history_outcome_check");
            db.execute("alter table bootstrap_seed_history add constraint bootstrap_seed_history_outcome_check " +
                    alteration);
            assertThrows(IllegalStateException.class, () -> migrate(source));
            assertEquals(before, userHash(db, id));
        }
    }

    @Test
    void restoredRewardChecksAcceptOnlyReviewedEquivalentPredicates() throws Exception {
        var source = copy();
        migrate(source);
        var db = new JdbcTemplate(source);
        var variants = json.readTree(new org.springframework.core.io.ClassPathResource(
                "db/schema/current-deparse-variants.json").getContentAsByteArray()).path("constraints");
        for (var item : java.util.List.of(
                "reward_accounts.reward_accounts_biography_visibility_check",
                "reward_catalog.reward_catalog_check",
                "reward_catalog.reward_catalog_kind_check",
                "reward_equipment.reward_equipment_kind_check")) {
            String table = item.substring(0, item.indexOf('.')), name = item.substring(item.indexOf('.') + 1);
            String restored = variants.path(item).get(0).asText();
            db.execute("alter table " + table + " drop constraint " + name);
            db.execute("alter table " + table + " add constraint " + name + " " + restored);
            assertEquals(restored, db.queryForObject(
                    "select pg_get_constraintdef(oid) from pg_constraint where conrelid='" + table +
                            "'::regclass and conname='" + name + "'", String.class));
            migrate(source);
            db.execute("alter table " + table + " drop constraint " + name);
            db.execute("alter table " + table + " add constraint " + name + " " + restored + " NOT VALID");
            assertThrows(IllegalStateException.class, () -> migrate(source));
            db.execute("alter table " + table + " validate constraint " + name);
        }
    }

    @Test
    void metadataVerificationRestoresTheCallersTimezoneAndSearchPath() throws Exception {
        try (var connection = Objects.requireNonNull(jdbc.getDataSource())
                .getConnection(); var statement = connection.createStatement()) {
            statement.execute("set time zone 'Pacific/Honolulu'");
            statement.execute("set search_path=pg_catalog,public");
            new SchemaContract(json).verify(connection, false);
            try (var row = statement.executeQuery(
                    "select current_setting('TimeZone'),current_setting('search_path')")) {
                row.next();
                assertEquals("Pacific/Honolulu", row.getString(1));
                assertEquals("pg_catalog, public", row.getString(2));
            }
            statement.execute("reset time zone");
            statement.execute("reset search_path");
        }
    }

    @Test
    void seedChecksumsStayStableAcrossWindowsAndLinuxLineEndings() throws Exception {
        withLineEndings(true, () -> bootstrap.initialize());
        String before = seedHash();
        withLineEndings(false, () -> assertEquals(0, bootstrap.initialize().created()));
        completeSeedCounts();
        assertEquals(before, seedHash());
    }

    void withLineEndings(boolean windows, Runnable action) {
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        ClassLoader loader = new ClassLoader(original) {
            @Override
            public java.io.InputStream getResourceAsStream(String name) {
                var input = super.getResourceAsStream(name);
                if (input == null || !(name.startsWith("db/") || name.startsWith("data/"))) return input;
                try (input) {
                    String text = new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).replace(
                            "\r\n", "\n");
                    return new java.io.ByteArrayInputStream((windows ? text.replace("\n", "\r\n") : text).getBytes(
                            java.nio.charset.StandardCharsets.UTF_8));
                } catch (java.io.IOException failure) {
                    throw new IllegalStateException(failure);
                }
            }
        };
        try {
            Thread.currentThread().setContextClassLoader(loader);
            action.run();
        } finally {
            Thread.currentThread().setContextClassLoader(original);
        }
    }

    @Test
    void completedSeedIsIdempotentAndDoesNotRewriteItsHistory() throws Exception {
        var first = bootstrap.initialize();
        assertTrue(first.created() > 0);
        completeSeedCounts();
        String before = seedHash();
        var repeated = bootstrap.initialize();
        assertEquals(0, repeated.created());
        assertEquals(0, repeated.adopted());
        assertTrue(repeated.skipped() > 0);
        completeSeedCounts();
        assertEquals(before, seedHash());
    }

    @Test
    void beginnerSeedHasTheFullCourseSetAndCanBeRestartedWithoutMixingVersions() {
        bootstrap.initialize(2);
        assertEquals(3, count("courses"));
        assertEquals(36, count("lesson_topics"));
        assertEquals(324, count("lessons"));
        assertEquals(9720, count("exercises"));
        assertEquals(18, count("achievements"));
        assertEquals(List.of(4, 8, 12, 16, 20), jdbc.queryForList("""
                select distinct jsonb_array_length(correct_answer->'pairs') as size
                from exercises where type='WORD_MATCHING' order by size
                """, Integer.class));
        assertEquals(132, jdbc.queryForObject("select count(*) from exercises where type='IMAGE_SELECT'", Integer.class));
        assertEquals(66, jdbc.queryForObject("select count(*) from exercises where audio_url is not null", Integer.class));
        assertEquals(0, bootstrap.initialize(2).created());
        assertThrows(IllegalStateException.class, bootstrap::initialize);
        assertEquals(9720, count("exercises"));
    }

    @Test
    void beginnerSeedDoesNotModifyAnExistingInstallation() throws Exception {
        bootstrap.initialize();
        assertThrows(IllegalStateException.class, () -> bootstrap.initialize(2));
        completeSeedCounts();
    }

    @Test
    void twoIndependentSeedersDoNotDuplicateTopicsCoursesExercisesOrAwards() throws Exception {
        var second = new SeedBootstrap(jdbc, json, curriculum, topics, awards, manager);
        together(() -> bootstrap.initialize(), () -> second.initialize());
        completeSeedCounts();
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from (select seed_key from bootstrap_seed_history group by seed_key having count(*)" +
                        ">1) x",
                Integer.class));
    }

    @Test
    void interruptionRollsBackTheWholeTopicAndResumesMissingUnits() throws Exception {
        var calls = new AtomicInteger();
        doAnswer(call -> {
            call.callRealMethod();
            if (calls.incrementAndGet() == 2) throw new IllegalStateException("Simulated interrupted topic");
            return null;
        }).when(curriculum).importTopicAndLessons(any(TopicImportRequest.class));
        assertThrows(IllegalStateException.class, () -> bootstrap.initialize());
        assertEquals(1, count("lesson_topics"));
        assertEquals(1,
                jdbc.queryForObject("select count(*) from bootstrap_seed_history where seed_key like 'v1/topic/%'",
                        Integer.class));
        UUID first = jdbc.queryForObject("select topic_id from lesson_topics", UUID.class);
        doCallRealMethod().when(curriculum).importTopicAndLessons(any(TopicImportRequest.class));
        bootstrap.initialize();
        completeSeedCounts();
        assertEquals(1,
                jdbc.queryForObject("select count(*) from lesson_topics where topic_id=?", Integer.class, first));
    }

    @Test
    void historicInactiveTopicsAndCustomizedAwardsAreAdoptedWithoutOverwritingThem() throws Exception {
        var data = json.readTree(new ClassPathResource("data/curriculum-en.json").getContentAsByteArray());
        String name = data.get(0).path("topicName").asText();
        UUID course = UUID.randomUUID(), topic = UUID.randomUUID(), award = UUID.randomUUID();
        jdbc.update(
                "insert into courses(course_id,language_code,language_name,title,is_active,status) values(?,'en'," +
                        "'Custom course','Custom course',false,'DISABLED')",
                course);
        jdbc.update(
                "insert into lesson_topics(topic_id,course_id,name,description,is_active) values(?,?,?," +
                        "'KEEP_TEACHER_EDIT',false)",
                topic, course, name);
        String awardName = json.readTree(new ClassPathResource("data/achievements-seed.json").getContentAsByteArray())
                .get(0).path("name").asText();
        jdbc.update(
                "insert into achievements(achievement_id,name,description,criteria,is_active) values(?,?," +
                        "'KEEP_AWARD_EDIT','{\"custom\":true}',false)",
                award, awardName);
        bootstrap.initialize();
        assertEquals("KEEP_TEACHER_EDIT",
                jdbc.queryForObject("select description from lesson_topics where topic_id=?", String.class, topic));
        assertFalse(jdbc.queryForObject("select is_active from lesson_topics where topic_id=?", Boolean.class, topic));
        assertEquals(0, jdbc.queryForObject("select count(*) from lessons where topic_id=?", Integer.class, topic));
        assertEquals("KEEP_AWARD_EDIT",
                jdbc.queryForObject("select description from achievements where achievement_id=?", String.class,
                        award));
        assertFalse(jdbc.queryForObject("select is_active from courses where course_id=?", Boolean.class, course));
    }

    @Test
    void historicDuplicateTopicGroupsArePreservedRatherThanMergedOrReinserted() throws Exception {
        String name = json.readTree(new ClassPathResource("data/curriculum-en.json").getContentAsByteArray()).get(0)
                .path("topicName").asText();
        UUID course = UUID.randomUUID();
        jdbc.update(
                "insert into courses(course_id,language_code,language_name,title,is_active) values(?,'en','English'," +
                        "'English',true)",
                course);
        for (int n = 0; n < 2; n++)
            jdbc.update("insert into lesson_topics(topic_id,course_id,name,is_active) values(?,?,?,true)",
                    UUID.randomUUID(), course, name);
        bootstrap.initialize();
        assertEquals(2,
                jdbc.queryForObject("select count(*) from lesson_topics where course_id=? and name=?", Integer.class,
                        course, name));
        assertNull(jdbc.queryForObject("select entity_id from bootstrap_seed_history where seed_key='v1/topic/en/0'",
                UUID.class));
    }

    @Test
    void changedAppliedSeedChecksumStopsBeforeAnyFurtherImport() {
        bootstrap.initialize();
        int before = count("exercises");
        jdbc.update("update bootstrap_seed_history set checksum=? where seed_key='v1/manifest'", "0".repeat(64));
        assertThrows(IllegalStateException.class, () -> bootstrap.initialize());
        assertEquals(before, count("exercises"));
        assertEquals("0".repeat(64),
                jdbc.queryForObject("select checksum from bootstrap_seed_history where seed_key='v1/manifest'",
                        String.class));
    }

    @Test
    void corruptPackagedResourceFailsBeforeAnySeedUnitIsRegistered() throws Exception {
        Path corrupt = Files.createTempFile("languageapp-seed-corrupt-", ".json");
        Files.writeString(corrupt, "[]");
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        ClassLoader loader = new ClassLoader(original) {
            @Override
            public java.net.URL getResource(String name) {
                try {
                    return name.equals("data/curriculum-en.json") ? corrupt.toUri().toURL() : super.getResource(name);
                } catch (java.net.MalformedURLException impossible) {
                    throw new IllegalStateException(impossible);
                }
            }
        };
        try {
            Thread.currentThread().setContextClassLoader(loader);
            assertThrows(IllegalStateException.class, () -> bootstrap.initialize());
        } finally {
            Thread.currentThread().setContextClassLoader(original);
            Files.deleteIfExists(corrupt);
        }
        assertEquals(0, count("courses"));
        assertEquals(0, count("bootstrap_seed_history"));
    }
}
