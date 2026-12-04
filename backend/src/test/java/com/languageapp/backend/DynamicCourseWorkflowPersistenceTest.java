package com.languageapp.backend;

import com.languageapp.backend.config.DataSeeder;
import com.languageapp.backend.dto.request.CourseSettingsRequest;
import com.languageapp.backend.dto.request.ListQuery;
import com.languageapp.backend.dto.request.ExerciseSubmission;
import com.languageapp.backend.dto.request.LessonSubmitRequest;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.exception.*;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.scheduler.*;
import com.languageapp.backend.security.RequestBudgetStore;
import com.languageapp.backend.service.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named="DYNAMIC_COURSE_WORKFLOW_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_dynamic_courses_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties = {"spring.datasource.url=${DYNAMIC_COURSE_WORKFLOW_TEST_DATABASE_URL}", "spring.jpa" +
        ".hibernate.ddl-auto=validate", "spring.jpa.show-sql=false", "spring.datasource.hikari.maximum-pool-size=2",
        "spring.datasource.hikari.connection-timeout=1000", "app.support.contact-email=help@example.test", "jwt" +
        ".secret=U2VjdXJpdHkgZm91bmRhdGlvbnMgdGVzdCBvbmx5IHNpZ25pbmcga2V5IG5vdCBmb3IgZGVwbG95bWVudCE="})
class DynamicCourseWorkflowPersistenceTest {
    @Autowired
    org.springframework.web.context.WebApplicationContext context;
    @Autowired
    com.languageapp.backend.security.RefreshTokenService sessions;
    @Autowired
    com.languageapp.backend.security.JwtService jwt;
    @Autowired
    CurriculumImportService imports;
    @Autowired
    CurriculumEditorService cmsEditor;
    @Autowired
    CourseAdminService courseAdmin;
    @Autowired
    LessonService lessonService;
    @Autowired
    EvaluationService evaluationService;
    @Autowired
    AdminImportService adminImports;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    AdminService audit;
    @Autowired
    SharedDictionaryService dictionary;
    @Autowired
    TranslationAudit translationAudit;
    @Autowired
    RequestBudgetStore requestBudgets;
    @Autowired
    AdminDictionaryStore dictionaryAdmin;
    @Autowired
    AdminDictionaryService dictionaryAdminService;
    @Autowired
    DynamicPracticeService dynamicPractice;
    @Autowired
    UserReportService userReports;
    @Autowired
    PersonalVocabularyService personalCards;
    @Autowired
    ListReadService lists;
    @Autowired
    SharedDictionaryStore dictionaryStore;
    @Autowired
    VocabularyLookupStore lookupStore;
    @Autowired
    VocabularyService vocabulary;
    @Autowired
    UserRepository users;
    @Autowired
    StudentVocabularyRepository words;
    @Autowired
    EntityManager em;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate namedJdbc;
    @Autowired
    CursorLists cursorLists;
    @Autowired
    AuditTrail auditTrail;
    @Autowired
    ObjectMapper json;
    @Autowired
    PlatformTransactionManager manager;
    @Autowired
    com.zaxxer.hikari.HikariDataSource pool;
    @MockitoBean
    TranslationClient provider;
    @MockitoBean
    DataSeeder seeder;
    @MockitoBean
    EmailService mail;
    @MockitoBean
    SseService sse;
    @MockitoBean
    ImageStorageService images;
    @MockitoBean
    AchievementService achievements;
    @MockitoBean
    AssignmentExpiryScheduler expiry;
    @MockitoBean
    ChallengeScheduler challenges;
    TransactionTemplate tx;

    @BeforeEach
    void setup() {
        tx = new TransactionTemplate(manager);
        when(provider.translateAll(anyString(), anyList())).thenAnswer(c -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            Map<String, String> result = new HashMap<>();
            for (String word : c.<List<String>>getArgument(1)) result.put(word, "jelentés: " + word);
            return result;
        });
    }

    UUID course(String language) {
        return tx.execute(s -> {
            var c = new Course();
            c.setLanguageCode(language);
            c.setLanguageName("Test");
            em.persist(c);
            em.flush();
            return c.getCourseId();
        });
    }

    User account(UUID course) {
        return tx.execute(s -> {
            var u = new User();
            u.setEmail(UUID.randomUUID() + "@example.test");
            u.setName("Learner");
            u.setVerified(true);
            u.setActiveCourse(em.getReference(Course.class, course));
            em.persist(u);
            em.flush();
            return u;
        });
    }

    UUID shared(String language, String word) {
        return jdbc.queryForObject(
                "select translation_id from dictionary_translations where source_language=? and word_key=?", UUID.class,
                language, word);
    }

    @Test
    void adminCanEditOnlyTranslationAlternativesWithConflictAndAudit() {
        UUID courseId = course("en"), exerciseId = tx.execute(status -> {
            var topic = new LessonTopic();
            topic.setCourse(em.getReference(Course.class, courseId));
            topic.setName("Alternatív válaszok");
            em.persist(topic);
            var lesson = new Lesson();
            lesson.setTopic(topic);
            lesson.setTitle("Fordítás");
            lesson.setLanguage("en");
            em.persist(lesson);
            var exercise = new Exercise();
            exercise.setLesson(lesson);
            exercise.setType("TRANSLATION");
            exercise.setDifficulty("EASY");
            exercise.setContent(Map.of("question", "Fordítsd le: alma", "questionLang", "hu", "answerLang", "en"));
            exercise.setCorrectAnswer(Map.of("answer", "apple"));
            em.persist(exercise);
            em.flush();
            return exercise.getExerciseId();
        });
        String admin = actor();
        var saved = audit.updateTranslationAnswers(exerciseId,
                new AdminService.TranslationAnswers("apple", List.of(), List.of("an apple")), admin);
        assertEquals(List.of("an apple"), saved.correctAnswer().get("acceptedAnswers"));
        assertThrows(ConflictException.class, () -> audit.updateTranslationAnswers(exerciseId,
                new AdminService.TranslationAnswers("apple", List.of(), List.of("the apple")), admin));
        assertThrows(BadRequestException.class, () -> audit.updateTranslationAnswers(exerciseId,
                new AdminService.TranslationAnswers("apple", List.of("an apple"), List.of("APPLE")), admin));
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from audit_events where object_type='EXERCISE' and object_id=? and " +
                        "action='EXERCISE_ANSWERS_UPDATED'",
                Integer.class, exerciseId));
    }

    @Test
    void legacyVocabularyPracticeRouteIsUnavailable() throws Exception {
        UUID course = course("en");
        var learner = account(course);
        var card = personalCards.create(learner.getEmail(),
                new PersonalVocabularyService.Save(course, "apple", "alma", null));
        var session = sessions.createSession(learner.getUserId());
        var principal = org.springframework.security.core.userdetails.User.withUsername(learner.getEmail())
                .password("").roles("STUDENT").build();
        String bearer = "Bearer " + jwt.generateSessionToken(principal, session.id());
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        mvc.perform(post("/api/vocabulary/{id}/practice", card.vocabularyId()).header("Authorization", bearer)
                        .contentType("application/json").content("{}"))
                .andExpect(status().isNotFound());
        assertEquals(0, words.findById(card.vocabularyId()).orElseThrow().getSrsLevel());
    }

    @Test
    void learnerTranslationBudgetAppliesToAllDictionaryRoutesAndKeepsCachedHelpAvailable() throws Exception {
        String language = "t" + UUID.randomUUID().toString().substring(0, 7);
        UUID course = course(language);
        var learner = account(course);
        var session = sessions.createSession(learner.getUserId());
        var principal = org.springframework.security.core.userdetails.User.withUsername(learner.getEmail())
                .password("").roles("STUDENT").build();
        String bearer = "Bearer " + jwt.generateSessionToken(principal, session.id());
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String suggest = "/api/vocabulary/suggest";
        var cached = new PersonalVocabularyService.Suggest(course, "apple", true);
        var missing = new PersonalVocabularyService.Suggest(course, "pear", true);
        requestBudgets.checkWeighted(RequestBudgetStore.budget("learner-translation-terms", "account",
                learner.getUserId().toString(), 40, 86_400), 39);

        mvc.perform(post(suggest).contentType("application/json").content(json.writeValueAsBytes(cached)))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(suggest).header("Authorization", bearer).contentType("application/json")
                        .content(json.writeValueAsBytes(new PersonalVocabularyService.Suggest(course, "123!!!", true))))
                .andExpect(status().isBadRequest());
        mvc.perform(post(suggest).header("Authorization", bearer).contentType("application/json")
                        .content(json.writeValueAsBytes(cached)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.translation").value("jelentés: apple"));
        mvc.perform(post(suggest).header("Authorization", bearer).contentType("application/json")
                        .content(json.writeValueAsBytes(missing)))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
        mvc.perform(post(suggest).header("Authorization", bearer).contentType("application/json")
                        .content(json.writeValueAsBytes(missing)))
                .andExpect(status().isTooManyRequests());
        mvc.perform(post("/api/vocabulary/lookup").header("Authorization", bearer).contentType("application/json")
                        .content(json.writeValueAsBytes(Map.of("courseId", course, "word", "pear"))))
                .andExpect(status().isTooManyRequests());
        mvc.perform(post("/api/vocabulary/known-batch").header("Authorization", bearer).contentType("application/json")
                        .content(json.writeValueAsBytes(Map.of("courseId", course, "words",
                                List.of("pear", "example@example.test")))))
                .andExpect(status().isTooManyRequests());
        mvc.perform(post(suggest).header("Authorization", bearer).contentType("application/json")
                        .content(json.writeValueAsBytes(new PersonalVocabularyService.Suggest(course, " APPLE ", true))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.translation").value("jelentés: apple"));
        verify(provider, times(1)).translateAll(eq(language), anyList());
        var events = jdbc.queryForList("""
                select after_state::text from audit_events
                where actor_id=? and action='DICTIONARY_PROVIDER_LIMITED' and outcome='FAILED'
                order by event_number
                """, String.class, learner.getUserId()).stream().map(json::readTree).toList();
        assertEquals(3, events.size());
        assertEquals("PERSONAL_CARD", events.getFirst().path("source").asText());
        assertEquals("pear", events.getFirst().path("queries").get(0).asText());
        assertTrue(events.getFirst().path("network").asText().matches("[0-9a-f]{32}"));
        assertEquals(events.getFirst().path("network"), events.getLast().path("network"));
        assertEquals("[maszkolva]", events.getLast().path("queries").get(1).asText());

        var longRequests = account(course);
        requestBudgets.checkWeighted(RequestBudgetStore.budget("learner-translation-characters", "account",
                longRequests.getUserId().toString(), 1_000, 86_400), 997);
        assertThrows(TooManyRequestsException.class,
                () -> personalCards.suggest(personalCards.context(longRequests.getEmail(), missing), missing));
        verify(provider, times(1)).translateAll(eq(language), anyList());

        var other = account(course);
        assertEquals("jelentés: pear",
                personalCards.suggest(personalCards.context(other.getEmail(), missing), missing).get("translation"));
        verify(provider).translateAll(language, List.of("pear"));
    }

    @Test
    void storedSuggestionReusesOwnedLegacyCardWithoutSharedCacheOrProviderCall() {
        UUID course = course("en");
        var user = account(course);
        UUID card = tx.execute(status -> {
            var value = new StudentVocabulary();
            value.setUser(em.getReference(User.class, user.getUserId()));
            value.setCourse(em.getReference(Course.class, course));
            value.setWord("fly");
            value.setTranslation("légy");
            value.setSrsLevel(2);
            em.persist(value);
            em.flush();
            return value.getVocabularyId();
        });
        var before = words.findById(card).orElseThrow();
        var request = new PersonalVocabularyService.Suggest(course, " FLY ", true);
        clearInvocations(provider);
        var result = personalCards.suggest(personalCards.context(user.getEmail(), request), request);
        assertEquals(Map.of("translation", "légy", "source", "OWN_CARD"), result);
        assertEquals(before.getSrsLevel(), words.findById(card).orElseThrow().getSrsLevel());
        assertEquals(before.getNextPracticeAt(), words.findById(card).orElseThrow().getNextPracticeAt());
        verifyNoInteractions(provider);
    }

    @Test
    void storedSuggestionKeepsPersonalMeaningPrivateAndScopedToItsCourse() {
        UUID course = course("t" + UUID.randomUUID().toString().substring(0, 7));
        UUID otherCourse = course("t" + UUID.randomUUID().toString().substring(0, 7));
        var owner = account(course);
        var other = account(course);
        personalCards.create(owner.getEmail(), new PersonalVocabularyService.Save(course, "fly", "saját légy", null));
        var request = new PersonalVocabularyService.Suggest(course, "fly", false);
        assertEquals("saját légy",
                personalCards.suggest(personalCards.context(owner.getEmail(), request), request).get("translation"));
        assertTrue(personalCards.suggest(personalCards.context(other.getEmail(), request), request).isEmpty());
        var switched = new PersonalVocabularyService.Suggest(otherCourse, "fly", false);
        assertTrue(personalCards.suggest(personalCards.context(owner.getEmail(), switched), switched).isEmpty());
        verifyNoInteractions(provider);
    }

    @Test
    void storedSuggestionDistinguishesSharedCacheFromOwnedPersonalMeaning() {
        String language = "t" + UUID.randomUUID().toString().substring(0, 7);
        UUID course = course(language);
        var owner = account(course);
        var other = account(course);
        personalCards.create(owner.getEmail(), new PersonalVocabularyService.Save(course, "fly", "saját légy", null));
        dictionary.translateAll(language, List.of("fly"));
        clearInvocations(provider);
        var request = new PersonalVocabularyService.Suggest(course, "fly", false);
        assertEquals("OWN_CARD",
                personalCards.suggest(personalCards.context(owner.getEmail(), request), request).get("source"));
        assertEquals(Map.of("translation", "jelentés: fly", "source", "SHARED", "provider", "GOOGLE_TRANSLATE"),
                personalCards.suggest(personalCards.context(other.getEmail(), request), request));
        verifyNoInteractions(provider);
    }

    @Test
    void storedSuggestionNeverReusesAnInvalidatedSharedCard() {
        String language = "t" + UUID.randomUUID().toString().substring(0, 7);
        UUID course = course(language);
        var user = account(course);
        vocabulary.lookupAndSaveWord(user.getEmail(), "fly", "LESSON", course);
        String actor = actor();
        UUID id = shared(language, "fly");
        var state = dictionaryAdmin.get(id, actor);
        dictionaryAdmin.invalidate(id, mutation(state.version(), null), actor);
        clearInvocations(provider);
        var request = new PersonalVocabularyService.Suggest(course, "fly", false);
        assertTrue(personalCards.suggest(personalCards.context(user.getEmail(), request), request).isEmpty());
        verifyNoInteractions(provider);
    }

    AdminDictionaryStore.Mutation mutation(long version, String value) {
        return new AdminDictionaryStore.Mutation(version, value, "Hibabejelentés alapján javítva");
    }

    @Test
    void userReportsStayPrivateAndAdminUpdatesAreVersionedAndAudited() {
        UUID course = course("t" + UUID.randomUUID().toString().substring(0, 7));
        var owner = account(course);
        var stranger = account(course);
        String admin = actor();
        jdbc.update("update users set user_tag='1234' where user_id=?", owner.getUserId());
        long openBefore = userReports.openCount(admin);
        assertEquals("help@example.test", userReports.contact().email());
        var saved = userReports.create(owner.getEmail(),
                new UserReportService.Create("BUG", "Hibás gomb", "A mentés után üres képernyő látszik.", true));
        assertEquals("LA-" + saved.reportId(), saved.reference());
        assertEquals("LanguageApp bejelentés [" + saved.reference() + "]", saved.emailSubject());
        assertEquals("DUE", saved.status());
        assertTrue(saved.emailExpected());
        assertNull(saved.reporterEmail());
        assertNull(saved.reporterTag());
        assertEquals(1,
                userReports.mine(owner.getEmail(), com.languageapp.backend.dto.request.ListQuery.of(Map.of(), "DESC"))
                        .items().size());
        assertThrows(BadRequestException.class, () -> userReports.create(stranger.getEmail(),
                new UserReportService.Create("BUG", " ", "Leírás", false)));
        assertThrows(BadRequestException.class, () -> userReports.create(stranger.getEmail(),
                new UserReportService.Create(null, "Cím", "Leírás", false)));
        assertThrows(TooManyRequestsException.class, () -> userReports.create(owner.getEmail(),
                new UserReportService.Create("OTHER", "Újabb", "Második", false)));
        assertTrue(userReports.mine(stranger.getEmail(),
                com.languageapp.backend.dto.request.ListQuery.of(Map.of(), "DESC")).items().isEmpty());
        assertThrows(ResourceNotFoundException.class, () -> userReports.mine(stranger.getEmail(), saved.reportId()));
        var listed = userReports.adminList(admin,
                        com.languageapp.backend.dto.request.ListQuery.of(Map.of("q", saved.reference()), "DESC"), "BUG")
                .items();
        assertEquals(1, listed.size());
        assertEquals("1234", listed.getFirst().reporterTag());
        assertEquals(owner.getEmail(), listed.getFirst().reporterEmail());
        assertEquals(1, userReports.adminList(admin,
                        com.languageapp.backend.dto.request.ListQuery.of(Map.of("q", "Learner#1234"), "DESC"), "BUG").items()
                .size());
        assertEquals(1, userReports.adminList(admin,
                        com.languageapp.backend.dto.request.ListQuery.of(Map.of("q", owner.getEmail()), "DESC"), "BUG"
                ).items()
                .size());
        assertEquals(openBefore + 1, userReports.openCount(admin));
        assertThrows(ForbiddenException.class, () -> userReports.adminGet(stranger.getEmail(), saved.reportId()));
        var updated = userReports.update(admin, saved.reportId(),
                new UserReportService.Update(saved.version(), "IN_PROGRESS", true));
        assertNotNull(updated.emailReceivedAt());
        assertEquals(1, updated.version());
        assertThrows(ConflictException.class, () -> userReports.update(admin, saved.reportId(),
                new UserReportService.Update(saved.version(), "DONE", true)));
        assertEquals(1, userReports.export(owner.getUserId()).size());
        assertEquals(2,
                jdbc.queryForObject("select count(*) from audit_events where object_type='USER_REPORT' and object_id=?",
                        Integer.class, saved.reportId()));
        userReports.update(admin, saved.reportId(), new UserReportService.Update(updated.version(), "DONE", true));
        assertEquals(openBefore, userReports.openCount(admin));
        userReports.erase(owner.getUserId());
        assertTrue(userReports.export(owner.getUserId()).isEmpty());
    }

    @Test
    void reportHttpBoundaryRejectsAnonymousAndNonAdminAccess() throws Exception {
        UUID course = course("t" + UUID.randomUUID().toString().substring(0, 7));
        var owner = account(course);
        var stranger = account(course);
        String admin = actor();
        var saved = userReports.create(owner.getEmail(),
                new UserReportService.Create("OTHER", "Ellenőrzés", "Tesztbejelentés", false));
        assertThrows(BadRequestException.class,
                () -> userReports.update(admin, saved.reportId(), new UserReportService.Update(0, null, false)));
        assertThrows(BadRequestException.class,
                () -> userReports.update(admin, saved.reportId(), new UserReportService.Update(0, "DUE", true)));
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                .build();
        var student = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(
                stranger.getEmail()).roles("STUDENT");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/admin/reports"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/admin/reports")
                        .with(student))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/api/reports/" + saved.reportId()).with(student))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                                "/api/admin/reports/" + saved.reportId()).with(student)
                        .contentType("application/json").content("{\"version\":0,\"status\":\"DONE\"," +
                                "\"emailReceived\":false}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                                "/api/admin/reports/" + saved.reportId())
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(
                                admin).roles("ADMIN")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
    }

    @Test
    void approvedSharedAlternativesKeepSrsAndCanonicalizeManualCards() {
        String language = "t" + UUID.randomUUID().toString().substring(0, 7);
        UUID course = course(language);
        var owner = account(course);
        var other = account(course);
        String admin = actor();
        var original = vocabulary.lookupAndSaveWord(owner.getEmail(), "apple", "LESSON", course);
        var before = words.findById(original.getVocabularyId()).orElseThrow();
        UUID id = shared(language, "apple");
        var state = dictionaryAdmin.get(id, admin);
        var saved = dictionaryAdmin.save(id,
                new AdminDictionaryStore.Mutation(state.version(), state.translation(), List.of("alma", "gyümölcs"),
                        "Elfogadott jelentések jóváhagyása"), admin);
        assertEquals(List.of("alma", "gyümölcs"), saved.acceptedMeanings());
        var after = words.findById(original.getVocabularyId()).orElseThrow();
        assertEquals(before.getSrsLevel(), after.getSrsLevel());
        assertEquals(before.getNextPracticeAt(), after.getNextPracticeAt());
        assertTrue(after.getContentVersion() > before.getContentVersion());
        var manual = personalCards.create(other.getEmail(),
                new PersonalVocabularyService.Save(course, "apple", "gyümölcs", null));
        assertFalse(manual.personalMeaning());
        assertEquals(state.translation(), manual.translation());
        assertEquals(List.of("alma", "gyümölcs"), lists.vocabulary(other.getEmail(), course,
                        com.languageapp.backend.dto.request.ListQuery.of(Map.of(), "ASC")).items().getFirst()
                .acceptedMeanings());
        assertThrows(BadRequestException.class, () -> dictionaryAdmin.save(id,
                new AdminDictionaryStore.Mutation(saved.version(), "alma", List.of("ALMA"), "Duplikáció"), admin));
        assertEquals(List.of("alma", "gyümölcs"), dictionaryAdmin.get(id, admin).acceptedMeanings());
    }

    @Test
    void sharedCorrectionUpdatesOnlyLinkedCommonCardsAcrossCoursesAndKeepsSrs() {
        String language = "t" + UUID.randomUUID().toString().substring(0, 7);
        UUID a = course(language), b = course(language);
        var first = account(a);
        var second = account(b);
        var own = account(a);
        var legacy = account(a);
        String admin = actor();
        var x = vocabulary.lookupAndSaveWord(first.getEmail(), "apple", "LESSON", a);
        var y = vocabulary.lookupAndSaveWord(second.getEmail(), "apple", "LESSON", b);
        var privateCard = personalCards.create(own.getEmail(),
                new PersonalVocabularyService.Save(a, "apple", "saját alma", null));
        var manualCommon = personalCards.create(account(a).getEmail(),
                new PersonalVocabularyService.Save(a, "apple", "jelentés: apple", null));
        assertFalse(manualCommon.personalMeaning());
        tx.executeWithoutResult(t -> {
            var v = words.findById(x.getVocabularyId()).orElseThrow();
            v.setSrsLevel(5);
            v.setNextPracticeAt(java.time.Instant.parse("2030-01-01T00:00:00Z"));
            var old = new StudentVocabulary();
            old.setUser(em.getReference(User.class, legacy.getUserId()));
            old.setCourse(em.getReference(Course.class, a));
            old.setWord("apple");
            old.setTranslation("régi külön jelentés");
            em.persist(old);
        });
        var before = words.findById(x.getVocabularyId()).orElseThrow();
        UUID id = shared(language, "apple");
        var state = dictionaryAdmin.get(id, admin);
        dictionaryAdmin.save(id, mutation(state.version(), "javított alma"), admin);
        var after = words.findById(x.getVocabularyId()).orElseThrow();
        assertEquals("javított alma", after.getTranslation());
        assertEquals(before.getSrsLevel(), after.getSrsLevel());
        assertEquals(before.getNextPracticeAt(), after.getNextPracticeAt());
        assertEquals("javított alma", words.findById(y.getVocabularyId()).orElseThrow().getTranslation());
        assertEquals("saját alma", words.findById(privateCard.vocabularyId()).orElseThrow().getTranslation());
        assertEquals("javított alma", words.findById(manualCommon.vocabularyId()).orElseThrow().getTranslation());
        assertTrue(words.findById(manualCommon.vocabularyId()).orElseThrow().isManuallyAdded());
        assertEquals("régi külön jelentés",
                words.findAllByUser_UserIdAndCourse_CourseIdOrderByFirstSeenAtDesc(legacy.getUserId(), a).getFirst()
                        .getTranslation());
        assertThrows(ConflictException.class,
                () -> dictionaryAdmin.save(id, mutation(state.version(), "elavult"), admin));
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from admin_logs where action_type='DICTIONARY_TRANSLATION_CORRECTED' and details " +
                        "like ?",
                Integer.class, "%" + id + "%"));
        var event = jdbc.queryForMap("""
                select before_state->>'translation' as old_translation,
                       after_state->>'translation' as new_translation,reason
                from audit_events where action='DICTIONARY_TRANSLATION_CORRECTED' and object_id=?
                """, id);
        assertEquals("jelentés: apple", event.get("old_translation"));
        assertEquals("javított alma", event.get("new_translation"));
        assertEquals("ADMIN_CORRECTION", event.get("reason"));
    }

    @Test
    void invalidationBlocksEveryPracticeAndLookupUntilRepairButKeepsPersonalCardsUsable() {
        String language = "t" + UUID.randomUUID().toString().substring(0, 7);
        UUID course = course(language);
        var user = account(course);
        var own = account(course);
        String admin = actor();
        var card = vocabulary.lookupAndSaveWord(user.getEmail(), "apple", "LESSON", course);
        var privateCard = personalCards.create(own.getEmail(),
                new PersonalVocabularyService.Save(course, "apple", "saját", null));
        var before = words.findById(card.getVocabularyId()).orElseThrow();
        UUID id = shared(language, "apple");
        var state = dictionaryAdmin.get(id, admin);
        dictionaryAdmin.invalidate(id, mutation(state.version(), null), admin);
        assertTrue(words.findById(card.getVocabularyId()).orElseThrow().isSuspended());
        assertFalse(words.findById(privateCard.vocabularyId()).orElseThrow().isSuspended());
        assertTrue(vocabulary.getDueVocabularyForToday(user.getEmail(), course).isEmpty());
        assertEquals(1, vocabulary.getDueVocabularyForToday(own.getEmail(), course).size());
        assertTrue(lists.vocabulary(user.getEmail(), course,
                com.languageapp.backend.dto.request.ListQuery.of(Map.of(), "ASC"), "ALL", true).items().isEmpty());
        assertTrue(lists.vocabulary(user.getEmail(), course,
                com.languageapp.backend.dto.request.ListQuery.of(Map.of(), "ASC")).items().getFirst().suspended());
        assertThrows(BadRequestException.class, () -> dictionary.translateAll(language, List.of("apple")));
        assertTrue(dictionary.cachedAll(language, List.of("apple")).isEmpty());
        var paused = words.findById(card.getVocabularyId()).orElseThrow();
        assertEquals(before.getSrsLevel(), paused.getSrsLevel());
        assertEquals(before.getNextPracticeAt(), paused.getNextPracticeAt());
        dictionaryAdmin.save(id, mutation(state.version() + 1, "javított"), admin);
        assertFalse(words.findById(card.getVocabularyId()).orElseThrow().isSuspended());
        assertEquals(1, vocabulary.getDueVocabularyForToday(user.getEmail(), course).size());
    }

    @Test
    void explicitProviderPreviewDoesNotChangeStoredMeaningAndRequiresBoundAcceptance() {
        String language = "t" + UUID.randomUUID().toString().substring(0, 7);
        UUID course = course(language);
        var user = account(course);
        String admin = actor(), otherAdmin = actor();
        vocabulary.lookupAndSaveWord(user.getEmail(), "apple", "LESSON", course);
        UUID id = shared(language, "apple");
        jdbc.update("update dictionary_translations set provider='MYMEMORY' where translation_id=?", id);
        var before = dictionaryAdmin.get(id, admin);
        when(provider.translateFresh(language, "apple")).thenAnswer(c -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            return "friss javaslat";
        });
        var preview = dictionaryAdminService.preview(id, mutation(before.version(), null), admin);
        assertEquals(before, dictionaryAdmin.get(id, admin));
        assertThrows(ConflictException.class, () -> dictionaryAdminService.accept(id,
                new AdminDictionaryService.Accept(preview.previewToken(), "ellenőrizve"), otherAdmin));
        var accepted = dictionaryAdminService.accept(id,
                new AdminDictionaryService.Accept(preview.previewToken(), "ellenőrizve"), admin);
        assertEquals("friss javaslat", accepted.translation());
        assertEquals("GOOGLE_TRANSLATE", accepted.provider());
        assertEquals("GOOGLE_TRANSLATE",
                vocabulary.lookupAndSaveWord(user.getEmail(), "apple", "LESSON", course).getProvider());
        assertEquals("GOOGLE_TRANSLATE", lists.vocabulary(user.getEmail(), course,
                com.languageapp.backend.dto.request.ListQuery.of(Map.of(), "ASC")).items().getFirst().provider());
        assertThrows(ConflictException.class, () -> dictionaryAdminService.accept(id,
                new AdminDictionaryService.Accept(preview.previewToken(), "ismétlés"), admin));
    }

    @Test
    void failedProviderPreviewNeverRemovesOrReplacesCurrentMeaning() {
        String language = "t" + UUID.randomUUID().toString().substring(0, 7);
        UUID course = course(language);
        var user = account(course);
        String admin = actor();
        vocabulary.lookupAndSaveWord(user.getEmail(), "apple", "LESSON", course);
        UUID id = shared(language, "apple");
        var before = dictionaryAdmin.get(id, admin);
        when(provider.translateFresh(language, "apple")).thenThrow(new TranslationUnavailableException());
        assertThrows(TranslationUnavailableException.class,
                () -> dictionaryAdminService.preview(id, mutation(before.version(), null), admin));
        assertEquals(before, dictionaryAdmin.get(id, admin));
    }

    @Test
    void targetedSupportPreservesPrivateClassificationSrsAndRequiresReasonOwnerAndVersion() {
        UUID course = course("t" + UUID.randomUUID().toString().substring(0, 7));
        var user = account(course);
        var other = account(course);
        String admin = actor();
        var card = personalCards.create(user.getEmail(),
                new PersonalVocabularyService.Save(course, "private", "saját", null));
        assertThrows(BadRequestException.class, () -> dictionaryAdmin.supportSave(user.getUserId(), card.vocabularyId(),
                new AdminDictionaryStore.Support(card.version(), "javított", " "), admin));
        assertThrows(ResourceNotFoundException.class,
                () -> dictionaryAdmin.supportSave(other.getUserId(), card.vocabularyId(),
                        new AdminDictionaryStore.Support(card.version(), "javított", "támogatás"), admin));
        var before = words.findById(card.vocabularyId()).orElseThrow();
        var after = dictionaryAdmin.supportSave(user.getUserId(), card.vocabularyId(),
                new AdminDictionaryStore.Support(card.version(), "javított saját", "támogatás"), admin);
        assertTrue(after.personalMeaning());
        assertTrue(after.manuallyAdded());
        assertEquals(before.getSrsLevel(), after.srsLevel());
        assertEquals(before.getNextPracticeAt(), after.nextPracticeAt());
        assertThrows(ConflictException.class, () -> dictionaryAdmin.supportDelete(user.getUserId(), card.vocabularyId(),
                new AdminDictionaryStore.Support(card.version(), null, "régi verzió"), admin));
        dictionaryAdmin.supportDelete(user.getUserId(), card.vocabularyId(),
                new AdminDictionaryStore.Support(after.version(), null, "törlési kérés"), admin);
        assertFalse(words.existsById(card.vocabularyId()));
        assertEquals(1, personalCards.limits(user.getEmail()).createdToday());
        assertEquals(2, jdbc.queryForObject(
                "select count(*) from admin_logs where target_user_id=? and action_type like 'VOCABULARY_CARD_%'",
                Integer.class, user.getUserId()));
        var events = jdbc.queryForList("""
                select before_state::text || coalesce(after_state::text, '') || coalesce(reason, '')
                from audit_events where object_id=? and subject_id=?
                """, String.class, card.vocabularyId(), user.getUserId());
        assertEquals(2, events.size());
        assertTrue(events.stream().allMatch(event -> event.endsWith("CARD_SUPPORT")));
        assertTrue(events.stream().noneMatch(event -> event.contains("private") || event.contains("saját")
                || event.contains("támogatás") || event.contains("törlési kérés")));
    }

    @Test
    void lateProviderLeaseCannotOverwriteAdminCorrectionOrInvalidation() {
        String language = "t" + UUID.randomUUID().toString().substring(0, 7);
        UUID owner = UUID.randomUUID();
        String admin = actor();
        var claimed = dictionaryStore.claim(language, "word", owner);
        dictionaryAdmin.save(claimed.id(), mutation(claimed.version(), "admin javítás"), admin);
        assertEquals("admin javítás", dictionaryStore.complete(language, "word", owner, "késői API").translation());
        var state = dictionaryAdmin.get(claimed.id(), admin);
        dictionaryAdmin.invalidate(claimed.id(), mutation(state.version(), null), admin);
        assertThrows(BadRequestException.class, () -> dictionaryStore.complete(language, "word", owner, "késői API"));
        assertTrue(dictionaryAdmin.get(claimed.id(), admin).invalidated());
    }

    @Test
    void sharedCorrectionAndAuditRollBackTogether() {
        String language = "t" + UUID.randomUUID().toString().substring(0, 7);
        var course = course(language);
        var user = account(course);
        String admin = actor();
        var card = vocabulary.lookupAndSaveWord(user.getEmail(), "word", "LESSON", course);
        UUID id = shared(language, "word");
        var before = dictionaryAdmin.get(id, admin);
        tx.executeWithoutResult(t -> {
            dictionaryAdmin.save(id, mutation(before.version(), "visszagörgetendő"), admin);
            t.setRollbackOnly();
        });
        assertEquals(before, dictionaryAdmin.get(id, admin));
        assertEquals(before.translation(), words.findById(card.getVocabularyId()).orElseThrow().getTranslation());
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from admin_logs where action_type='DICTIONARY_TRANSLATION_CORRECTED' and details " +
                        "like ?",
                Integer.class, "%" + id + "%"));
        assertEquals(0, jdbc.queryForObject("select count(*) from audit_events where object_id=?", Integer.class, id));
    }

    @Test
    void invalidationRetiresOldPendingAllocationAndPreventsFeedbackOrReward() {
        String language = "t" + UUID.randomUUID().toString().substring(0, 7);
        var course = course(language);
        var user = account(course);
        String admin = actor();
        vocabulary.lookupAndSaveWord(user.getEmail(), "apple", "LESSON", course);
        var start = dynamicPractice.start(user.getEmail(), course);
        var id = shared(language, "apple");
        var before = dictionaryAdmin.get(id, admin);
        dictionaryAdmin.invalidate(id, mutation(before.version(), null), admin);
        assertThrows(ConflictException.class, () -> dynamicPractice.check(user.getEmail(),
                new com.languageapp.backend.dto.request.DynamicPracticeCheckRequest(start.attemptId(),
                        start.exercises().getFirst().getExerciseId(), "válasz")));
        assertTrue(dynamicPractice.start(user.getEmail(), course).exercises().isEmpty());
        dictionaryAdmin.save(id, mutation(before.version() + 1, "javított"), admin);
        var fresh = dynamicPractice.start(user.getEmail(), course);
        assertNotEquals(start.attemptId(), fresh.attemptId());
        assertEquals(1, fresh.exercises().size());
    }

    @Test
    void previewTokensRejectTamperingExpiryAndWrongRecord() {
        var now = java.time.Instant.parse("2026-11-09T10:00:00Z");
        var issuer = new DictionaryPreviewTokens("unit-only-secret",
                java.time.Clock.fixed(now, java.time.ZoneOffset.UTC), json);
        UUID actor = UUID.randomUUID(), id = UUID.randomUUID();
        var token = issuer.issue(actor, id, 1, "alma");
        assertEquals("alma", issuer.verify(token, actor, id).translation());
        assertThrows(ConflictException.class, () -> issuer.verify(token + "x", actor, id));
        assertThrows(ConflictException.class, () -> issuer.verify(token, actor, UUID.randomUUID()));
        var later = new DictionaryPreviewTokens("unit-only-secret",
                java.time.Clock.fixed(now.plusSeconds(900), java.time.ZoneOffset.UTC), json);
        assertThrows(ConflictException.class, () -> later.verify(token, actor, id));
    }

    @Test
    void dictionaryAdminHttpRequiresAdminRoleForBothSharedAndPrivateData() throws Exception {
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                .build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/admin/dictionary"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());
        var user = account(course("t" + UUID.randomUUID().toString().substring(0, 7)));
        var session = sessions.createSession(user.getUserId());
        String token = jwt.generateSessionToken(
                org.springframework.security.core.userdetails.User.withUsername(user.getEmail()).password("unused")
                        .roles("STUDENT").build(), session.id());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/admin/dictionary")
                        .header("Authorization", "Bearer " + token))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                                "/api/admin/dictionary/users/" + user.getUserId() + "/cards")
                        .header("Authorization", "Bearer " + token))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        var admin = actor();
        var sid = sessions.createSession(users.findByEmail(admin).orElseThrow().getUserId());
        String adminToken = jwt.generateSessionToken(
                org.springframework.security.core.userdetails.User.withUsername(admin).password("unused").roles("ADMIN")
                        .build(), sid.id());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/admin/dictionary")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
    }

    @Test
    void concurrentPersonalEditAndSharedCorrectionNeverOverwriteAPersonalMeaning() throws Exception {
        String language = "t" + UUID.randomUUID().toString().substring(0, 7);
        var course = course(language);
        var user = account(course);
        String admin = actor();
        var card = vocabulary.lookupAndSaveWord(user.getEmail(), "word", "LESSON", course);
        var word = words.findById(card.getVocabularyId()).orElseThrow();
        UUID id = shared(language, "word");
        var previous = dictionaryAdmin.get(id, admin);
        var pool = Executors.newFixedThreadPool(2);
        var go = new CountDownLatch(1);
        try {
            var shared = pool.submit(() -> {
                go.await();
                dictionaryAdmin.save(id, mutation(previous.version(), "közös javítás"), admin);
                return true;
            });
            var personal = pool.submit(() -> {
                go.await();
                try {
                    personalCards.update(user.getEmail(), card.getVocabularyId(),
                            new PersonalVocabularyService.Save(course, "word", "saját javítás",
                                    word.getContentVersion()));
                    return true;
                } catch (ConflictException | org.springframework.dao.OptimisticLockingFailureException expected) {
                    return false;
                }
            });
            go.countDown();
            assertTrue(shared.get(15, TimeUnit.SECONDS));
            boolean applied = personal.get(15, TimeUnit.SECONDS);
            var result = words.findById(card.getVocabularyId()).orElseThrow();
            assertEquals(applied ? "saját javítás" : "közös javítás", result.getTranslation());
            assertEquals(applied, result.isPersonalMeaning());
            assertEquals(word.getSrsLevel(), result.getSrsLevel());
            assertEquals(word.getNextPracticeAt(), result.getNextPracticeAt());
        } finally {
            go.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void invalidationBetweenCacheReadAndCardSaveCannotCreateAnUnlinkedStaleCard() {
        String language = "t" + UUID.randomUUID().toString().substring(0, 7);
        var course = course(language);
        var user = account(course);
        String admin = actor();
        var snapshot = lookupStore.snapshot(user.getEmail(), List.of("word"), course);
        var old = dictionary.translateAll(language, List.of("word")).get("word");
        UUID id = shared(language, "word");
        var current = dictionaryAdmin.get(id, admin);
        dictionaryAdmin.invalidate(id, mutation(current.version(), null), admin);
        assertThrows(ConflictException.class,
                () -> lookupStore.saveLookup(user.getEmail(), snapshot, "word", old, "LESSON"));
        assertThrows(ConflictException.class,
                () -> lookupStore.saveKnown(user.getEmail(), snapshot, Map.of("word", old)));
        assertTrue(
                words.findAllByUser_UserIdAndCourse_CourseIdOrderByFirstSeenAtDesc(user.getUserId(), course).isEmpty());
    }

    String actor() {
        return tx.execute(s -> {
            var u = new User();
            u.setEmail(UUID.randomUUID() + "@example.test");
            u.setName("Admin");
            u.setVerified(true);
            u.setRole(com.languageapp.backend.enums.Role.ADMIN);
            em.persist(u);
            em.flush();
            return u.getEmail();
        });
    }

    @Test
    void structuredAuditIsFilterableAndExportIsSeparatelyAuthorized() throws Exception {
        String email = actor();
        UUID admin = users.findByEmail(email).orElseThrow().getUserId();
        UUID object = UUID.randomUUID();
        tx.executeWithoutResult(status -> {
            auditTrail.success(admin, "AUDIT_TEST_CHANGE", "COURSE", object,
                    Map.of("status", "DRAFT"), Map.of("status", "PUBLISHED"), null);
            auditTrail.systemSuccess("TEST_PROCESS", "AUDIT_TEST_CHANGE", "COURSE", UUID.randomUUID(),
                    null, Map.of("status", "PUBLISHED"), null);
        });
        UUID eventId = jdbc.queryForObject("select event_id from audit_events where object_id=?", UUID.class, object);
        var session = sessions.createSession(admin);
        String token = "Bearer " + jwt.generateSessionToken(org.springframework.security.core.userdetails.User
                .withUsername(email).password("").roles("ADMIN").build(), session.id());
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                .build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/api/admin/audit/filter-options"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                                "/api/admin/audit/filter-options")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                                .user("student@example.test").roles("STUDENT")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                                "/api/admin/audit/filter-options")
                        .header("Authorization", token))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                        "$.actorSystem[?(@ == 'TEST_PROCESS')]").exists())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                        "$.action[?(@ == 'AUDIT_TEST_CHANGE')]").exists())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                        "$.objectType[?(@ == 'COURSE')]").exists());
        for (int index = 0; index < 101; index++) {
            jdbc.update(
                    "insert into audit_events(actor_system, action, object_type, outcome) values (?, " +
                            "'AUDIT_OPTION_TEST', 'COURSE', 'SUCCEEDED')",
                    "SYSTEM_%03d".formatted(index));
        }
        jdbc.update(
                "insert into audit_events(actor_system, action, object_type, outcome) values ('', " +
                        "'AUDIT_OPTION_TEST', 'COURSE', 'SUCCEEDED')");
        jdbc.update(
                "insert into audit_events(actor_system, action, object_type, outcome) values ('SYSTEM_000', " +
                        "'AUDIT_OPTION_TEST', 'COURSE', 'SUCCEEDED')");
        var readOptions = new AuditReadService(cursorLists, namedJdbc, json, users, auditTrail, "");
        var options = readOptions.filterOptions();
        assertEquals(100, options.actorSystem().size());
        assertEquals(options.actorSystem().stream().sorted().toList(), options.actorSystem());
        assertFalse(options.actorSystem().contains(""));
        assertEquals(1, readOptions.events(Map.of("actorSystem", "SYSTEM_100")).items().size());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/admin/audit/events")
                        .header("Authorization", token).param("actorId", admin.toString()).param("objectId",
                                object.toString()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.items.length()")
                                .value(1))
                .andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.items[0].eventId")
                                .value(eventId.toString()))
                .andExpect(
                        org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.items[0].before")
                                .doesNotExist());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                                "/api/admin/audit/events/" + eventId)
                        .header("Authorization", token))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.before.status")
                        .value("DRAFT"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/admin/audit/export")
                        .header("Authorization", token))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        var read = new AuditReadService(cursorLists, namedJdbc, json, users, auditTrail, admin.toString());
        assertTrue(read.canExport(email));
        var exported = tx.execute(status -> read.export(email, Map.of("from", "2000-01-01T00:00:00Z",
                "until", "2100-01-01T00:00:00Z", "action", "AUDIT_TEST_CHANGE", "objectId", object.toString())));
        assertEquals(1, exported.events().size());
        assertEquals("PUBLISHED", exported.events().getFirst().path("after").path("status").asText());
        assertEquals(1,
                jdbc.queryForObject("select count(*) from audit_events where actor_id=? and action='AUDIT_EXPORTED'",
                        Integer.class, admin));

        UUID largeObject = UUID.randomUUID();
        jdbc.update("""
                insert into audit_events (action, object_type, object_id, outcome, after_state)
                values ('AUDIT_TEST_LARGE', 'COURSE', ?, 'SUCCEEDED', jsonb_build_object('content', repeat('x', 8388608)))
                """, largeObject);
        assertThrows(BadRequestException.class, () -> tx.execute(status -> read.export(email,
                Map.of("from", "2000-01-01T00:00:00Z", "until", "2100-01-01T00:00:00Z", "objectId",
                        largeObject.toString()))));
        assertEquals(1,
                jdbc.queryForObject("select count(*) from audit_events where actor_id=? and action='AUDIT_EXPORTED'",
                        Integer.class, admin));
    }

    Map<String, Object> exercise(String language) {
        return Map.of("type", "TRANSLATION", "difficulty", "EASY", "content",
                Map.of("question", "Fordítsd le: alma", "questionLang", "hu", "answerLang", language), "correctAnswer",
                Map.of("answer", "mela"));
    }

    Map<String, Object> lesson(String language) {
        return Map.of("title", "Alapok", "language", language, "orderIndex", 1, "exercises",
                List.of(exercise(language)));
    }

    CurriculumImportService.Request request(UUID course, String language, boolean legacy) {
        Object items = List.of(Map.of("topicName", "Téma", "lessons", List.of(lesson(language))));
        return new CurriculumImportService.Request("FULL_TOPIC", course, null, null,
                json.valueToTree(legacy ? items : Map.of("schemaVersion", 1, "level", "FULL_TOPIC", "items", items)));
    }

    int count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Integer.class);
    }

    @Test
    void cmsImportsMaximumSizeAndItemCountsInOneBatch() throws Exception {
        UUID courseId = course("it");
        String email = actor();
        var session = sessions.createSession(users.findByEmail(email).orElseThrow().getUserId());
        var principal = org.springframework.security.core.userdetails.User.withUsername(email).password("")
                .roles("ADMIN").build();
        String bearer = "Bearer " + jwt.generateSessionToken(principal, session.id());
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String path = "/api/admin/curriculum/import";
        mvc.perform(get(path + "/limits").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.topics").value(100))
                .andExpect(jsonPath("$.lessons").value(1000))
                .andExpect(jsonPath("$.exercises").value(1000))
                .andExpect(jsonPath("$.documentBytes").value(2_000_000));

        var document = json.createObjectNode().put("schemaVersion", 1).put("level", "FULL_TOPIC");
        var topics = document.putArray("items");
        var lessonsToPad = new ArrayList<tools.jackson.databind.node.ObjectNode>();
        for (int topicIndex = 1; topicIndex <= 100; topicIndex++) {
            var lessons = topics.addObject().put("topicName", "Téma " + topicIndex).putArray("lessons");
            for (int lessonIndex = 1; lessonIndex <= 10; lessonIndex++) {
                var lesson = lessons.addObject().put("title", "Lecke " + lessonIndex).put("language", "it")
                        .put("orderIndex", lessonIndex).put("description", "");
                lesson.putArray("exercises").add(json.valueToTree(exercise("it")));
                lessonsToPad.add(lesson);
            }
        }

        // ASCII descriptions add one byte per character without exceeding the per-field limit.
        int remainingBytes = 2_000_000 - json.writeValueAsBytes(document).length;
        for (var lesson : lessonsToPad) {
            int bytes = Math.min(10_000, remainingBytes);
            if (bytes == 0) break;
            lesson.put("description", "x".repeat(bytes));
            remainingBytes -= bytes;
        }
        assertEquals(2_000_000, json.writeValueAsBytes(document).length);
        var request = new CurriculumImportService.Request("FULL_TOPIC", courseId, null, null, document);
        var lastLesson = lessonsToPad.getLast();
        lastLesson.put("description", "x");
        assertEquals(2_000_001, json.writeValueAsBytes(document).length);
        mvc.perform(post(path + "/preview").header("Authorization", bearer).contentType("application/json")
                        .content(json.writeValueAsBytes(request)))
                .andExpect(status().isBadRequest());
        lastLesson.put("description", "");

        int topicsBefore = count("lesson_topics");
        int lessonsBefore = count("lessons");
        int exercisesBefore = count("exercises");
        var response = mvc.perform(post(path + "/preview").header("Authorization", bearer)
                        .contentType("application/json").content(json.writeValueAsBytes(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.topics").value(100))
                .andExpect(jsonPath("$.lessons").value(1000))
                .andExpect(jsonPath("$.exercises").value(1000))
                .andReturn().getResponse();
        assertEquals(topicsBefore, count("lesson_topics"));
        assertEquals(lessonsBefore, count("lessons"));
        assertEquals(exercisesBefore, count("exercises"));

        String token = json.readTree(response.getContentAsByteArray()).path("previewToken").asText();
        var commit = new CurriculumImportService.Commit(request, token);
        mvc.perform(post(path + "/commit").header("Authorization", bearer).contentType("application/json")
                        .content(json.writeValueAsBytes(commit)))
                .andExpect(status().isOk());
        assertEquals(topicsBefore + 100, count("lesson_topics"));
        assertEquals(lessonsBefore + 1000, count("lessons"));
        assertEquals(exercisesBefore + 1000, count("exercises"));
    }

    @Test
    void previewDoesNotWriteAndCommitIsAppendOnlyAndReplayProtected() {
        var id = course("it");
        var actor = actor();
        var r = request(id, "it", false);
        int before = count("lesson_topics");
        var preview = imports.preview(r, actor);
        assertEquals(before, count("lesson_topics"));
        assertEquals(1, preview.topics());
        assertEquals(1, preview.exercises());
        assertFalse(preview.legacy());
        imports.commit(new CurriculumImportService.Commit(r, preview.previewToken()), actor);
        assertEquals(before + 1, count("lesson_topics"));
        assertThrows(ConflictException.class,
                () -> imports.commit(new CurriculumImportService.Commit(r, preview.previewToken()), actor));
        assertEquals(before + 1, count("lesson_topics"));
    }

    @Test
    void versionedAudioImportValidatesMediaPathsAndPersistsProtectedMetadata() {
        var r = request(course("it"), "it", false);
        var tree = (tools.jackson.databind.node.ObjectNode) r.document().deepCopy();
        var exercise = (tools.jackson.databind.node.ObjectNode) tree.path("items").get(0).path("lessons").get(0)
                .path("exercises").get(0);
        exercise.put("audioUrl", "http://untrusted.test/audio.mp3");
        var content = (tools.jackson.databind.node.ObjectNode) exercise.path("content");
        content.put("audioLang", "it");
        content.put("audioTranscript", "Mela.");
        content.put("audioAlternative", "Translate: alma");
        content.put("audioAlternativeLang", "hu");
        content.put("audioAlternativeInAssignments", false);
        var request = new CurriculumImportService.Request(r.level(), r.courseId(), null, null, tree);
        String actor = actor();
        var bad = assertThrows(BadRequestException.class, () -> imports.preview(request, actor));
        assertTrue(bad.getMessage().contains("$.items[0].lessons[0].exercises[0].audioUrl"));
        exercise.put("audioUrl", "https://res.cloudinary.com/demo/video/upload/mela.mp3?access=fixture-marker");
        content.put("unlistedMetadata", "unlisted-fixture");
        var preview = imports.preview(request, actor);
        assertEquals("Mela.", preview.sampleExercises().getFirst().getContent().get("audioTranscript"));
        imports.commit(new CurriculumImportService.Commit(request, preview.previewToken()), actor);
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from exercises e join lessons l on l.lesson_id=e.lesson_id join lesson_topics t on t" +
                        ".topic_id=l.topic_id where t.course_id=? and e.audio_url=? and e" +
                        ".content->>'audioTranscript'='Mela.'",
                Integer.class, r.courseId(), exercise.path("audioUrl").asText()));
        String snapshot = jdbc.queryForObject("""
                select a.after_state::text
                from audit_events a join exercises e on e.exercise_id=a.object_id
                join lessons l on l.lesson_id=e.lesson_id join lesson_topics t on t.topic_id=l.topic_id
                where t.course_id=? and a.action='EXERCISE_IMPORTED'
                """, String.class, r.courseId());
        assertEquals("Mela.", json.readTree(snapshot).path("content").path("audioTranscript").asText());
        assertTrue(json.readTree(snapshot).path("audioConfigured").asBoolean());
        assertFalse(snapshot.contains("fixture-marker"));
        assertFalse(snapshot.contains("unlisted-fixture"));
    }

    @Test
    void laterInvalidExerciseHasAnExactPathAndWritesNothing() {
        var r = request(course("it"), "it", false);
        var tree = (tools.jackson.databind.node.ObjectNode) r.document().deepCopy();
        ((tools.jackson.databind.node.ObjectNode) tree.path("items").get(0).path("lessons").get(0).path("exercises")
                .get(0)).put("type", "UNSUPPORTED");
        int before = count("lesson_topics");
        var error = assertThrows(BadRequestException.class,
                () -> imports.preview(new CurriculumImportService.Request(r.level(), r.courseId(), null, null, tree),
                        actor()));
        assertTrue(error.getMessage().contains("$.items[0].lessons[0].exercises[0]"));
        assertEquals(before, count("lesson_topics"));
    }

    @Test
    void changedCourseOrActorOrPayloadRequiresANewPreview() {
        var id = course("it");
        String actor = actor();
        var r = request(id, "it", false);
        var p = imports.preview(r, actor);
        assertThrows(ConflictException.class,
                () -> imports.commit(new CurriculumImportService.Commit(r, p.previewToken()), actor()));
        var changed = (tools.jackson.databind.node.ObjectNode) r.document().deepCopy();
        ((tools.jackson.databind.node.ObjectNode) changed.path("items").get(0)).put("topicName",
                "Megváltozott témakör");
        assertThrows(ConflictException.class, () -> imports.commit(new CurriculumImportService.Commit(
                new CurriculumImportService.Request(r.level(), id, null, null, changed), p.previewToken()), actor));
        jdbc.update("update courses set row_version=row_version+1 where course_id=?", id);
        assertThrows(ConflictException.class,
                () -> imports.commit(new CurriculumImportService.Commit(r, p.previewToken()), actor));
        assertThrows(ConflictException.class,
                () -> imports.commit(new CurriculumImportService.Commit(r, p.previewToken() + "x"), actor));
    }

    @Test
    void unknownVersionsAndFieldsAndCrossLanguageMetadataAreRejected() {
        var id = course("it");
        var r = request(id, "it", false);
        var tree = (tools.jackson.databind.node.ObjectNode) r.document().deepCopy();
        tree.put("schemaVersion", 2);
        assertThrows(BadRequestException.class,
                () -> imports.preview(new CurriculumImportService.Request("FULL_TOPIC", id, null, null, tree),
                        actor()));
        var wrong = request(id, "de", false);
        assertThrows(BadRequestException.class, () -> imports.preview(wrong, actor()));
        tree.put("schemaVersion", 1);
        tree.put("itemz", 1);
        assertTrue(assertThrows(BadRequestException.class,
                () -> imports.preview(new CurriculumImportService.Request("FULL_TOPIC", id, null, null, tree),
                        actor())).getMessage().contains("$.itemz"));
    }

    @Test
    void legacyListsAndBothPartialLevelsRemainAvailable() {
        var id = course("it");
        var actor = actor();
        var r = request(id, "it", true);
        var p = imports.preview(r, actor);
        assertTrue(p.legacy());
        imports.commit(new CurriculumImportService.Commit(r, p.previewToken()), actor);
        UUID topic = jdbc.queryForObject("select topic_id from lesson_topics where course_id=?", UUID.class, id);
        var l = new CurriculumImportService.Request("LESSON", null, topic, null,
                json.valueToTree(Map.of("schemaVersion", 1, "level", "LESSON", "items", List.of(lesson("it")))));
        var lp = imports.preview(l, actor);
        assertEquals(id, lp.courseId());
        imports.commit(new CurriculumImportService.Commit(l, lp.previewToken()), actor);
        UUID lesson = jdbc.queryForObject("select lesson_id from lessons where topic_id=? order by lesson_id limit 1",
                UUID.class, topic);
        var e = new CurriculumImportService.Request("EXERCISE", null, null, lesson,
                json.valueToTree(List.of(exercise("it"))));
        var ep = imports.preview(e, actor);
        imports.commit(new CurriculumImportService.Commit(e, ep.previewToken()), actor);
        assertEquals(1, ep.exercises());
        var sample = imports.template(new CurriculumImportService.Request("EXERCISE", null, null, lesson, null));
        assertEquals(1, sample.get("schemaVersion"));
        assertTrue(json.writeValueAsString(sample).contains("it"));
    }

    @Test
    void sharedValuesSurviveServiceRecreationAndDifferentCoursesButSrsStaysSeparate() {
        String language = "it-" + UUID.randomUUID().toString().substring(0, 8);
        UUID a = course(language), b = course(language);
        var ua = account(a);
        var ub = account(b);
        var first = vocabulary.lookupAndSaveWord(ua.getEmail(), " MELA ", "LESSON", a);
        tx.executeWithoutResult(s -> {
            var v = words.findById(first.getVocabularyId()).orElseThrow();
            v.setSrsLevel(5);
        });
        var restarted = new SharedDictionaryService(provider, dictionaryStore, requestBudgets, translationAudit);
        assertEquals("jelentés: mela", restarted.translateAll(language, List.of("mela")).get("mela"));
        var second = vocabulary.lookupAndSaveWord(ub.getEmail(), "MELA", "LESSON", b);
        assertNotEquals(first.getVocabularyId(), second.getVocabularyId());
        assertEquals(0, second.getSrsLevel());
        assertEquals(5, words.findById(first.getVocabularyId()).orElseThrow().getSrsLevel());
        assertEquals("GOOGLE_TRANSLATE", first.getProvider());
        assertEquals(first.getProvider(), second.getProvider());
        var va = words.findById(first.getVocabularyId()).orElseThrow();
        var vb = words.findById(second.getVocabularyId()).orElseThrow();
        assertNotNull(va.getSharedTranslationId());
        assertEquals(va.getSharedTranslationId(), vb.getSharedTranslationId());
        assertEquals(1L, va.getSharedTranslationVersion());
        verify(provider, times(1)).translateAll(anyString(), anyList());
    }

    @Test
    void separateLanguagesNeverShareAndLegacyPersonalMeaningsAreNotPromoted() {
        String language = "it-" + UUID.randomUUID().toString().substring(0, 8);
        var id = course(language);
        var user = account(id);
        tx.executeWithoutResult(s -> {
            var v = new StudentVocabulary();
            v.setUser(em.getReference(User.class, user.getUserId()));
            v.setCourse(em.getReference(Course.class, id));
            v.setWord("mela");
            v.setTranslation("privát megjegyzés");
            em.persist(v);
        });
        assertEquals("privát megjegyzés",
                vocabulary.lookupAndSaveWord(user.getEmail(), "mela", null, id).getTranslation());
        verifyNoInteractions(provider);
        assertEquals(0, jdbc.queryForObject("select count(*) from dictionary_translations where source_language=?",
                Integer.class, language.toLowerCase(Locale.ROOT)));
        dictionary.translateAll(language, List.of("mela"));
        dictionary.translateAll("de-" + UUID.randomUUID().toString().substring(0, 8), List.of("mela"));
        verify(provider, times(2)).translateAll(anyString(), anyList());
    }

    @Test
    void parallelInstancesJoinTheSameLeaseWithoutRetainingDatabaseConnections() throws Exception {
        String language = "x-" + UUID.randomUUID();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var worker = Executors.newFixedThreadPool(2);
        when(provider.translateAll(eq(language), anyList())).thenAnswer(c -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            entered.countDown();
            assertTrue(release.await(8, TimeUnit.SECONDS));
            return Map.of("mela", "alma");
        });
        try {
            var first = worker.submit(() -> dictionary.translateAll(language, List.of("mela")));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertEquals(0, pool.getHikariPoolMXBean().getActiveConnections());
            var second = worker.submit(
                    () -> new SharedDictionaryService(provider, dictionaryStore, requestBudgets, translationAudit).translateAll(language,
                            List.of("MELA")));
            release.countDown();
            assertEquals("alma", first.get(8, TimeUnit.SECONDS).get("mela"));
            assertEquals("alma", second.get(8, TimeUnit.SECONDS).get("MELA"));
            verify(provider, times(1)).translateAll(eq(language), anyList());
        } finally {
            release.countDown();
            worker.shutdownNow();
        }
    }

    @Test
    void providerFailureDoesNotSaveAUsableValueAndCanBeRetried() {
        String language = "x-" + UUID.randomUUID();
        when(provider.translateAll(eq(language), anyList())).thenThrow(new TranslationUnavailableException())
                .thenReturn(Map.of("mela", "alma"));
        assertThrows(TranslationUnavailableException.class, () -> dictionary.translateAll(language, List.of("mela")));
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from dictionary_translations where source_language=? and translation is not null",
                Integer.class, language));
        assertEquals("alma", dictionary.translateAll(language, List.of("mela")).get("mela"));
    }

    @Test
    void lateProviderCompletionCannotOverwriteAnAdminCorrectedValue() {
        String language = "x-" + UUID.randomUUID();
        when(provider.translateAll(eq(language), anyList())).thenAnswer(c -> {
            jdbc.update(
                    "update dictionary_translations set translation='javított',origin='ADMIN'," +
                            "translation_version=translation_version+1,lease_owner=null,lease_until=null where " +
                            "source_language=?",
                    language);
            return Map.of("mela", "hibás");
        });
        assertEquals("javított", dictionary.translateAll(language, List.of("mela")).get("mela"));
        clearInvocations(provider);
        assertEquals("javított", dictionary.translateAll(language, List.of("mela")).get("mela"));
        verifyNoInteractions(provider);
    }

    @Test
    void failedFinalAuditRollsBackTheWholeImportAndItsReceipt() {
        var id = course("it");
        var actor = actor();
        var r = request(id, "it", false);
        var preview = imports.preview(r, actor);
        int before = count("lesson_topics"), receipts = count("curriculum_import_receipts"), events = count(
                "audit_events");
        doThrow(new IllegalStateException("synthetic audit failure")).when(audit)
                .logImportAction(eq(actor), eq("CURRICULUM_IMPORTED"), anyString());
        assertThrows(IllegalStateException.class,
                () -> imports.commit(new CurriculumImportService.Commit(r, preview.previewToken()), actor));
        assertEquals(before, count("lesson_topics"));
        assertEquals(receipts, count("curriculum_import_receipts"));
        assertEquals(events, count("audit_events"));
        doCallRealMethod().when(audit).logImportAction(eq(actor), eq("CURRICULUM_IMPORTED"), anyString());
        imports.commit(new CurriculumImportService.Commit(r, preview.previewToken()), actor);
        assertEquals(before + 1, count("lesson_topics"));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"CURRICULUM_IMPORTED", "LESSON_IMPORTED",
            "EXERCISE_IMPORTED", "ACHIEVEMENT_IMPORTED"})
    void compatibilityImportHttpRollsBackOnAuditFailureAndCanBeRetried(String action) throws Exception {
        UUID course = course("it");
        String actor = actor();
        var initial = request(course, "it", false);
        var preview = imports.preview(initial, actor);
        imports.commit(new CurriculumImportService.Commit(initial, preview.previewToken()), actor);
        UUID topic = jdbc.queryForObject("select topic_id from lesson_topics where course_id=?", UUID.class, course);
        UUID lesson = jdbc.queryForObject("select lesson_id from lessons where topic_id=?", UUID.class, topic);
        String path;
        Object body;
        String changedTable;
        switch (action) {
            case "CURRICULUM_IMPORTED" -> {
                path = "/api/admin/curriculum/import";
                changedTable = "lesson_topics";
                body = List.of(Map.of("courseId", course, "topicName", "Új téma", "lessons", List.of(lesson("it"))));
            }
            case "LESSON_IMPORTED" -> {
                path = "/api/admin/curriculum/topic/" + topic + "/lesson/import";
                changedTable = "lessons";
                body = List.of(lesson("it"));
            }
            case "EXERCISE_IMPORTED" -> {
                path = "/api/admin/curriculum/lesson/" + lesson + "/exercise/import";
                changedTable = "exercises";
                body = List.of(exercise("it"));
            }
            default -> {
                path = "/api/admin/achievements/import";
                changedTable = "achievements";
                body = List.of(Map.of("name", "Import " + UUID.randomUUID(), "description", "Atomi import próba",
                        "criteria", Map.of("type", "FIRST_LESSON")));
            }
        }
        Map<String, Integer> before = new HashMap<>();
        for (String table : List.of("lesson_topics", "lessons", "exercises", "achievements", "admin_logs",
                "audit_events"))
            before.put(table, count(table));
        var session = sessions.createSession(users.findByEmail(actor).orElseThrow().getUserId());
        String token = "Bearer " + jwt.generateSessionToken(
                org.springframework.security.core.userdetails.User.withUsername(actor).password("").roles("ADMIN")
                        .build(), session.id());
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                .build();
        String payload = json.writeValueAsString(body);
        doAnswer(invocation -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            invocation.callRealMethod();
            em.flush();
            throw new IllegalStateException("synthetic audit failure after SQL flush");
        }).when(audit).logImportAction(eq(actor), eq(action), anyString());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                        .header("Authorization", token).contentType("application/json").content(payload))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                        .isInternalServerError());
        for (var entry : before.entrySet())
            assertEquals(entry.getValue().intValue(), count(entry.getKey()),
                    entry.getKey() + " must roll back with audit");
        doCallRealMethod().when(audit).logImportAction(eq(actor), eq(action), anyString());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                        .header("Authorization", token).contentType("application/json").content(payload))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        assertEquals(before.get(changedTable) + 1, count(changedTable));
        assertEquals(before.get("admin_logs") + 1, count("admin_logs"));
        assertEquals(action, jdbc.queryForObject(
                "select action_type from admin_logs where admin_id=? order by logged_at desc limit 1", String.class,
                users.findByEmail(actor).orElseThrow().getUserId()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "de", "es"})
    void starterPilotImportsPublishesAndCanBeMasteredAcrossAllLevels(String language) throws Exception {
        var pilotPath = Path.of("..", "developer", "curriculum", language + "-introductions-pilot.json");
        var pilot = json.readValue(Files.readAllBytes(pilotPath), CurriculumEditorService.CoursePackage.class);
        var preview = cmsEditor.previewCourse(pilot);
        assertEquals(language, preview.languageCode());
        assertEquals(1, preview.topics());
        assertEquals(9, preview.lessons());
        assertEquals(270, preview.exercises());

        String admin = actor();
        var draft = cmsEditor.importCourse(pilot, admin);
        assertEquals(com.languageapp.backend.enums.CourseStatus.DRAFT, draft.status());
        var courseId = draft.courseId();
        var learner = account(courseId);
        var lessonIds = jdbc.queryForList("""
                select l.lesson_id from lessons l join lesson_topics t on t.topic_id=l.topic_id
                where t.course_id=? order by l.order_index
                """, UUID.class, courseId);
        assertEquals(9, lessonIds.size());
        assertThrows(ForbiddenException.class,
                () -> lessonService.startAttempt(lessonIds.getFirst(), learner.getEmail(), null, null));
        var published = courseAdmin.status(courseId,
                new CourseAdminService.Status(draft.version(), com.languageapp.backend.enums.CourseStatus.PUBLISHED),
                admin);
        assertEquals(com.languageapp.backend.enums.CourseStatus.PUBLISHED, published.status());

        int xp = 0;
        int alternateAnswers = 0;
        for (UUID lessonId : lessonIds) {
            var initial = lessonService.startAttempt(lessonId, learner.getEmail(), null, null);
            var levels = new ArrayList<>(List.of("EASY", "MEDIUM", "HARD"));
            assertTrue(levels.remove(initial.difficulty()));
            levels.addFirst(initial.difficulty());
            for (String level : levels) {
                var attempt = level.equals(initial.difficulty()) ? initial
                        : lessonService.startAttempt(lessonId, learner.getEmail(), null, level);
                assertEquals(10, attempt.exercises().size());
                var answers = new ArrayList<ExerciseSubmission>();
                for (var exercise : attempt.exercises()) {
                    String answer = jdbc.queryForObject("""
                            select coalesce(correct_answer->'acceptedAnswers'->>0, correct_answer->>'answer')
                            from exercises where exercise_id=?
                            """, String.class, exercise.getExerciseId());
                    var submission = new ExerciseSubmission();
                    submission.setExerciseId(exercise.getExerciseId());
                    submission.setAnswer(answer);
                    answers.add(submission);
                }
                var request = new LessonSubmitRequest();
                request.setAttemptId(attempt.attemptId());
                request.setAnswers(answers);
                var result = evaluationService.evaluateLesson(learner.getUserId(), lessonId, null, request);
                assertEquals(100, result.getScore(), () -> result.getMistakes().toString());
                xp += result.getXpEarned();
                if (level.equals(levels.getLast())) assertTrue(result.isLessonMastered());
                if (level.equals(levels.getLast()) && lessonId.equals(lessonIds.getLast()))
                    assertTrue(result.isTopicMastered());
            }
            alternateAnswers += jdbc.queryForObject("""
                            select count(*) from exercises where lesson_id=? and correct_answer->'acceptedAnswers' is not null
                            """,
                    Integer.class, lessonId);
        }
        assertEquals(2700, xp);
        assertTrue(alternateAnswers >= 9);
        String probeWord = pilot.course().dictionaryProbeWord();
        assertEquals("jelentés: " + probeWord,
                vocabulary.lookupAndSaveWord(learner.getEmail(), probeWord, "LESSON", courseId).getTranslation());
    }

    @Test
    void courseOverviewRespectsVisibilityAndUsesTheSavedDescription() throws Exception {
        String admin = actor();
        String title = "Bemutató " + UUID.randomUUID();
        var draft = courseAdmin.create(
                new CourseSettingsRequest(0, title, "es", "Spanyol", null, false, null, null, null), admin);
        UUID id = draft.courseId();
        String description = "Első bekezdés.\nMásodik bekezdés.";
        var edited = courseAdmin.update(id,
                new CourseSettingsRequest(draft.version(), title, "es", "Spanyol", null, false, null, null,
                        "  " + description.replace("\n", "\r\n") + "  "), admin);
        assertEquals(description, edited.description());
        var saved = courseAdmin.update(id,
                new CourseSettingsRequest(edited.version(), title, "es", "Spanyol", null, false, null, null), admin);
        assertEquals(description, saved.description());
        assertEquals(description, cmsEditor.exportCourse(id).course().description());
        var query = ListQuery.of(Map.of("q", title), "ASC");
        assertEquals(description, lists.adminCourses(query).items().getFirst().description());

        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String overview = "/api/courses/" + id + "/overview";
        mvc.perform(get(overview)).andExpect(status().isNotFound());
        jdbc.update("update courses set status='PUBLISHED',is_active=true where course_id=?", id);
        jdbc.update("insert into lesson_topics(topic_id,course_id,name,is_active) values(?,?,?,?),(?,?,?,?)",
                UUID.randomUUID(), id, "Köszönés", true, UUID.randomUUID(), id, "Rejtett téma", false);
        mvc.perform(get(overview)).andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value(description))
                .andExpect(jsonPath("$.topics.length()").value(1))
                .andExpect(jsonPath("$.topics[0]").value("Köszönés"));

        var learner = account(course("en"));
        assertFalse(lists.courses(query, learner.getEmail()).items().getFirst().enrolled());
        jdbc.update("insert into course_enrollments(user_id,course_id) values (?,?)", learner.getUserId(), id);
        assertTrue(lists.courses(query, learner.getEmail()).items().getFirst().enrolled());
        assertFalse(lists.courses(query, null).items().getFirst().enrolled());
        jdbc.update("update courses set status='ARCHIVED' where course_id=?", id);
        mvc.perform(get(overview)).andExpect(status().isNotFound());
        var session = sessions.createSession(learner.getUserId());
        var principal = org.springframework.security.core.userdetails.User.withUsername(learner.getEmail())
                .password("unused").roles("STUDENT").build();
        String bearer = "Bearer " + jwt.generateSessionToken(principal, session.id());
        mvc.perform(get(overview).header("Authorization", bearer)).andExpect(status().isOk());
        jdbc.update("update courses set status='DISABLED',is_active=false where course_id=?", id);
        mvc.perform(get(overview).header("Authorization", bearer)).andExpect(status().isNotFound());
        var cleared = courseAdmin.update(id,
                new CourseSettingsRequest(saved.version(), title, "es", "Spanyol", null, false, null, null, ""), admin);
        assertNull(cleared.description());
    }

    @Test
    void cmsCoursePackageRoundTripAndVersionedEditing() throws Exception {
        String admin = actor();
        var settings = new com.languageapp.backend.dto.request.CourseSettingsRequest(
                0, "Olasz gyakorlat", "it", "Olasz", null, false, null, null);
        var topic = new com.languageapp.backend.dto.request.TopicImportRequest();
        topic.setTopicName("Kezdés");
        var originalLesson = json.convertValue(lesson("it"),
                com.languageapp.backend.dto.request.LessonImportRequest.class);
        topic.setLessons(List.of(originalLesson));
        var file = new CurriculumEditorService.CoursePackage(1, "COURSE", settings, List.of(topic));
        int courseCount = count("courses");
        assertEquals(1, cmsEditor.previewCourse(file).exercises());
        assertEquals(courseCount, count("courses"));
        var course = cmsEditor.importCourse(file, admin);
        assertEquals(com.languageapp.backend.enums.CourseStatus.DRAFT, course.status());
        assertNull(topic.getCourseId());
        UUID topicId = jdbc.queryForObject("select topic_id from lesson_topics where course_id=?", UUID.class,
                course.courseId());
        UUID lessonId = jdbc.queryForObject("select lesson_id from lessons where topic_id=?", UUID.class, topicId);
        UUID exerciseId = jdbc.queryForObject("select exercise_id from exercises where lesson_id=?", UUID.class,
                lessonId);

        var level = CurriculumEditorService.Level.FULL_TOPIC;
        var read = cmsEditor.get(level, topicId);
        var rename = new CurriculumEditorService.Change(read.version(),
                json.valueToTree(Map.of("topicName", "Új cím")));
        assertEquals(topicId, cmsEditor.save(level, topicId, rename, admin));
        assertThrows(ConflictException.class, () -> cmsEditor.save(level, topicId, rename, admin));

        var session = sessions.createSession(users.findByEmail(admin).orElseThrow().getUserId());
        var principal = org.springframework.security.core.userdetails.User.withUsername(admin).password("")
                .roles("ADMIN").build();
        String bearer = "Bearer " + jwt.generateSessionToken(principal, session.id());
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var lessonState = cmsEditor.get(CurriculumEditorService.Level.LESSON, lessonId);
        String lessonDescription = "Mentett leírás";
        var lessonItem = Map.of("title", originalLesson.getTitle(), "description", lessonDescription, "orderIndex", 1);
        mvc.perform(put("/api/admin/curriculum/editor/LESSON/{id}", lessonId)
                        .header("Authorization", bearer).contentType("application/json")
                        .content(json.writeValueAsString(Map.of("version", lessonState.version(), "item", lessonItem))))
                .andExpect(status().isOk())
                .andExpect(content().string(json.writeValueAsString(lessonId)));
        assertEquals(lessonDescription,
                jdbc.queryForObject("select description from lessons where lesson_id=?", String.class, lessonId));

        var exerciseLevel = CurriculumEditorService.Level.EXERCISE;
        var stored = cmsEditor.get(exerciseLevel, exerciseId);
        var exerciseDefinition = (com.languageapp.backend.dto.request.ExerciseImportRequest) stored.document().items()
                .getFirst();
        exerciseDefinition.setDifficulty("MEDIUM");
        mvc.perform(put("/api/admin/curriculum/editor/EXERCISE/{id}", exerciseId)
                        .header("Authorization", bearer).contentType("application/json")
                        .content(json.writeValueAsString(Map.of("version", stored.version(), "item",
                                exerciseDefinition))))
                .andExpect(status().isOk())
                .andExpect(content().string(json.writeValueAsString(exerciseId)));
        assertEquals("MEDIUM",
                jdbc.queryForObject("select difficulty from exercises where exercise_id=?", String.class, exerciseId));
        assertEquals(1,
                jdbc.queryForObject("select count(*) from exercises where lesson_id=?", Integer.class, lessonId));
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from audit_events where object_id=? and action='EXERCISE_DIFFICULTY_CHANGED'",
                Integer.class, exerciseId));
        stored = cmsEditor.get(exerciseLevel, exerciseId);
        exerciseDefinition.setCorrectAnswer(Map.of("answer", "la mela"));
        mvc.perform(put("/api/admin/curriculum/editor/EXERCISE/{id}", exerciseId)
                        .header("Authorization", bearer).contentType("application/json")
                        .content(json.writeValueAsString(Map.of("version", stored.version(), "item",
                                exerciseDefinition))))
                .andExpect(status().isOk())
                .andExpect(content().string(json.writeValueAsString(exerciseId)));
        assertEquals("la mela",
                jdbc.queryForObject("select correct_answer->>'answer' from exercises where exercise_id=?", String.class,
                        exerciseId));

        UUID targetLessonId = tx.execute(status -> {
            var other = new Lesson();
            other.setTopic(em.getReference(LessonTopic.class, topicId));
            other.setTitle("Céllecke");
            other.setLanguage("it");
            em.persist(other);
            em.flush();
            return other.getLessonId();
        });
        stored = cmsEditor.get(exerciseLevel, exerciseId);
        UUID copied = cmsEditor.transfer(exerciseId,
                new CurriculumEditorService.Transfer(stored.version(), lessonId, targetLessonId,
                        CurriculumEditorService.TransferMode.COPY), admin);
        assertNotEquals(exerciseId, copied);
        assertEquals(lessonId,
                jdbc.queryForObject("select lesson_id from exercises where exercise_id=?", UUID.class, exerciseId));
        var copiedState = cmsEditor.get(exerciseLevel, copied);
        assertEquals(copied, cmsEditor.transfer(copied,
                new CurriculumEditorService.Transfer(copiedState.version(), targetLessonId, lessonId,
                        CurriculumEditorService.TransferMode.MOVE), admin));
        assertEquals(lessonId,
                jdbc.queryForObject("select lesson_id from exercises where exercise_id=?", UUID.class, copied));

        var learner = account(course.courseId());
        jdbc.update("""
                insert into lesson_attempts(attempt_id, lesson_lesson_id, user_user_id, started_at, manual_practice,
                    difficulty, exercise_ids, exercise_snapshot)
                values (?, ?, ?, current_timestamp, false, 'MEDIUM', jsonb_build_array(cast(? as text)), '[]'::jsonb)
                """, UUID.randomUUID(), lessonId, learner.getUserId(), exerciseId);
        assertTrue(cmsEditor.get(exerciseLevel, exerciseId).referenced());
        exerciseDefinition.setCorrectAnswer(Map.of("answer", "una mela"));
        var update = new CurriculumEditorService.Change(stored.version(), json.valueToTree(exerciseDefinition));
        assertThrows(ConflictException.class, () -> cmsEditor.save(exerciseLevel, exerciseId, update, admin));
        assertThrows(ConflictException.class, () -> cmsEditor.transfer(exerciseId,
                new CurriculumEditorService.Transfer(update.version(), lessonId, targetLessonId,
                        CurriculumEditorService.TransferMode.MOVE), admin));
        var replaced = mvc.perform(put("/api/admin/curriculum/editor/EXERCISE/{id}", exerciseId)
                        .header("Authorization", bearer).contentType("application/json")
                        .content(json.writeValueAsString(
                                Map.of("version", update.version(), "item", update.item(), "replace", true))))
                .andExpect(status().isOk())
                .andReturn();
        UUID replacement = json.readValue(replaced.getResponse().getContentAsString(), UUID.class);
        assertNotEquals(exerciseId, replacement);
        assertEquals("la mela",
                jdbc.queryForObject("select correct_answer->>'answer' from exercises where exercise_id=?", String.class,
                        exerciseId));
        assertEquals(Boolean.FALSE,
                jdbc.queryForObject("select is_active from exercises where exercise_id=?", Boolean.class, exerciseId));
        assertThrows(ConflictException.class, () -> cmsEditor.save(exerciseLevel, exerciseId, update, admin));

        var exported = cmsEditor.exportCourse(course.courseId());
        assertEquals("Új cím", exported.topics().getFirst().getTopicName());
        assertEquals(2, cmsEditor.previewCourse(exported).exercises());
        var reimported = cmsEditor.importCourse(exported, admin);
        assertNotEquals(course.courseId(), reimported.courseId());
        assertEquals(1,
                lists.topics(com.languageapp.backend.dto.request.ListQuery.of(Map.of(), "ASC"), course.courseId())
                        .items().size());
    }

    @Test
    void achievementAppearanceChangesKeepTheOriginalCriteriaAndRejectStaleEdits() {
        String admin = actor();
        String name = "Első " + UUID.randomUUID();
        adminImports.achievements(json.valueToTree(List.of(Map.of("name", name, "description", "Régi",
                "iconUrl", "🌱", "criteria", Map.of("type", "FIRST_LESSON")))), admin);
        UUID id = jdbc.queryForObject("select achievement_id from achievements where name=?", UUID.class, name);
        var before = new com.languageapp.backend.validation.AchievementImportRules.Appearance(name, "Régi", "🌱");
        var after = new com.languageapp.backend.validation.AchievementImportRules.Appearance(name, "Új", "svg:star");
        var request = new AdminImportService.AchievementEdit(before, after);
        var saved = adminImports.editAchievement(id, request, admin);
        assertEquals(id, saved.achievementId());
        assertEquals("svg:star", saved.iconUrl());
        assertEquals(Map.of("type", "FIRST_LESSON"), saved.criteria());
        assertThrows(ConflictException.class, () -> adminImports.editAchievement(id, request, admin));
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from audit_events where object_id=? and action='ACHIEVEMENT_UPDATED'", Integer.class,
                id));
    }

    @Test
    void cachedSharedMeaningIsUsableWithExternalDictionaryDisabled() {
        String language = "x-" + UUID.randomUUID();
        UUID id = course(language);
        var user = account(id);
        dictionary.translateAll(language, List.of("mela"));
        jdbc.update("update courses set dictionary_enabled=false,row_version=row_version+1 where course_id=?", id);
        clearInvocations(provider);
        var result = vocabulary.lookupAndSaveWord(user.getEmail(), "mela", null, id);
        assertEquals("jelentés: mela", result.getTranslation());
        assertNotNull(words.findById(result.getVocabularyId()).orElseThrow().getSharedTranslationId());
        verifyNoInteractions(provider);
    }

    @Test
    void sharedLookupReleasesEarlierLeasesWhenAWordCannotBeClaimed() {
        String language = "x-" + UUID.randomUUID();
        dictionaryStore.claim(language, "pear", UUID.randomUUID());
        jdbc.update("update dictionary_translations set invalidated=true,lease_owner=null,lease_until=null " +
                        "where source_language=? and word_key=?", language, "pear");
        assertThrows(BadRequestException.class,
                () -> dictionary.translateAll(language, List.of("apple", "pear")));
        verifyNoInteractions(provider);

        var next = dictionaryStore.claim(language, "apple", UUID.randomUUID());
        assertTrue(next.owned());
    }

    @Test
    void expiredLeaseCanBeTakenOverAndInvalidProviderValuesNeverBecomeUsable() {
        String language = "x-" + UUID.randomUUID();
        UUID old = UUID.randomUUID();
        dictionaryStore.claim(language, "mela", old);
        jdbc.update(
                "update dictionary_translations set lease_until=clock_timestamp()-interval '1 second' where " +
                        "source_language=?",
                language);
        when(provider.translateAll(eq(language), anyList())).thenReturn(Map.of("mela", " "));
        assertThrows(TranslationUnavailableException.class, () -> dictionary.translateAll(language, List.of("mela")));
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from dictionary_translations where source_language=? and translation is not null",
                Integer.class, language));
        when(provider.translateAll(eq(language), anyList())).thenReturn(Map.of("mela", "alma"));
        assertEquals("alma", dictionary.translateAll(language, List.of("mela")).get("mela"));
    }

    @Test
    void courseSettingChangeDuringProviderWaitCannotSaveAnOutdatedCard() {
        String language = "x-" + UUID.randomUUID();
        var id = course(language);
        var user = account(id);
        when(provider.translateAll(eq(language), anyList())).thenAnswer(c -> {
            jdbc.update("update courses set dictionary_enabled=false,row_version=row_version+1 where course_id=?", id);
            return Map.of("mela", "alma");
        });
        assertThrows(ConflictException.class, () -> vocabulary.lookupAndSaveWord(user.getEmail(), "mela", null, id));
        assertEquals(0, jdbc.queryForObject("select count(*) from student_vocabulary where user_id=?", Integer.class,
                user.getUserId()));
    }

    @Test
    void onlyAdminsCanPreviewSolutionsOrCommitImportsThroughHttp() throws Exception {
        var user = account(course("it"));
        var r = request(user.getActiveCourse().getCourseId(), "it", false);
        var session = sessions.createSession(user.getUserId());
        String token = "Bearer " + jwt.generateSessionToken(
                org.springframework.security.core.userdetails.User.withUsername(user.getEmail()).password("")
                        .roles("STUDENT").build(), session.id());
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                .build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                                "/api/admin/curriculum/import/preview").header("Authorization", token).contentType(
                                        "application/json")
                        .content(json.writeValueAsString(r)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                                "/api/admin/curriculum/import/commit").header("Authorization", token).contentType(
                                        "application/json")
                        .content("{}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }

}
