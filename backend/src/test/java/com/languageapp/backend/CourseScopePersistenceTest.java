package com.languageapp.backend;

import com.languageapp.backend.config.DataSeeder;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.scheduler.*;
import com.languageapp.backend.security.*;
import com.languageapp.backend.service.*;
import com.languageapp.backend.exception.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import org.springframework.web.context.WebApplicationContext;

import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named="COURSE_SCOPE_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_course_scope_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties = {"spring.datasource.url=${COURSE_SCOPE_TEST_DATABASE_URL}", "spring.jpa.hibernate" +
        ".ddl-auto=validate",
        "spring.jpa.show-sql=false", "spring.datasource.hikari.maximum-pool-size=2", "spring.datasource.hikari" +
        ".connection-timeout=1000",
        "jwt.secret=U2VjdXJpdHkgZm91bmRhdGlvbnMgdGVzdCBvbmx5IHNpZ25pbmcga2V5IG5vdCBmb3IgZGVwbG95bWVudCE="})
class CourseScopePersistenceTest {
    @Autowired
    VocabularyService service;
    @Autowired
    UserService profiles;
    @Autowired
    LessonService lessons;
    @Autowired
    VocabularyLookupStore store;
    @Autowired
    UserRepository users;
    @Autowired
    CourseRepository courses;
    @Autowired
    CourseAdminService courseAdmin;
    @Autowired
    CurriculumService curriculum;
    @Autowired
    StudentVocabularyRepository words;
    @Autowired
    EntityManager em;
    @Autowired
    PlatformTransactionManager manager;
    @Autowired
    com.zaxxer.hikari.HikariDataSource pool;
    @Autowired
    WebApplicationContext context;
    @Autowired
    RefreshTokenService sessions;
    @Autowired
    JwtService jwt;
    @MockitoBean
    SharedDictionaryService translations;
    @MockitoBean
    AchievementService achievements;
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
    ChallengeScheduler challenges;
    TransactionTemplate tx;
    MockMvc mvc;

    @BeforeEach
    void setup() {
        tx = new TransactionTemplate(manager);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        when(translations.translateAll(anyString(), anyList())).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive(),
                    "Provider must never run inside a DB transaction");
            Map<String, String> values = new LinkedHashMap<>();
            for (String word : call.<List<String>>getArgument(1)) values.put(word, "Meaning: " + word);
            return values;
        });
    }

    User account() {
        return tx.execute(s -> {
            var course = new Course();
            course.setLanguageCode(UUID.randomUUID().toString().substring(0, 8));
            course.setLanguageName("Test language");
            em.persist(course);
            var user = new User();
            user.setEmail(UUID.randomUUID() + "@example.test");
            user.setName("Learner");
            user.setVerified(true);
            user.setActiveCourse(course);
            em.persist(user);
            em.flush();
            return user;
        });
    }

    String access(User user) {
        var session = sessions.createSession(user.getUserId());
        return "Bearer " + jwt.generateSessionToken(
                org.springframework.security.core.userdetails.User.withUsername(user.getEmail()).password("")
                        .roles(user.getRole().name()).build(), session.id());
    }

    User adminAccount() {
        var user = account();
        tx.executeWithoutResult(
                s -> users.findById(user.getUserId()).orElseThrow().setRole(com.languageapp.backend.enums.Role.ADMIN));
        return users.findById(user.getUserId()).orElseThrow();
    }

    com.languageapp.backend.dto.request.CourseSettingsRequest italian(boolean dictionary) {
        return new com.languageapp.backend.dto.request.CourseSettingsRequest(0, "Italian-" + UUID.randomUUID(), "it",
                "Olasz", null, dictionary, "it", dictionary ? "mela" : null);
    }

    void content(UUID course) {
        var exercise = new com.languageapp.backend.dto.request.ExerciseImportRequest();
        exercise.setType("TRANSLATION");
        exercise.setDifficulty("EASY");
        exercise.setContent(Map.of("question", "Fordítsd le: alma", "questionLang", "hu", "answerLang", "it"));
        exercise.setCorrectAnswer(Map.of("answer", "mela"));
        var lesson = new com.languageapp.backend.dto.request.LessonImportRequest();
        lesson.setTitle("Első lecke");
        lesson.setLanguage("it");
        lesson.setOrderIndex(1);
        lesson.setExercises(List.of(exercise));
        var topic = new com.languageapp.backend.dto.request.TopicImportRequest();
        topic.setCourseId(course);
        topic.setTopicName("Alapok");
        topic.setLessons(List.of(lesson));
        curriculum.importTopicAndLessons(topic);
    }

    @Test
    void adminCreationIsDraftAndEmptyCourseCannotBePublishedOrSelected() throws Exception {
        var admin = adminAccount();
        var draft = courseAdmin.create(italian(false), admin.getEmail());
        assertEquals(com.languageapp.backend.enums.CourseStatus.DRAFT, draft.status());
        assertFalse(courses.findById(draft.courseId()).orElseThrow().isActive());
        assertThrows(BadRequestException.class, () -> courseAdmin.status(draft.courseId(),
                new CourseAdminService.Status(draft.version(), com.languageapp.backend.enums.CourseStatus.PUBLISHED),
                admin.getEmail()));
        var learner = account();
        assertThrows(ForbiddenException.class,
                () -> profiles.changeActiveCourse(learner.getEmail(), draft.courseId(), null, 0, UUID.randomUUID()));
        mvc.perform(get("/api/courses").param("q", draft.title())).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get("/api/admin/courses").header("Authorization", access(admin)).param("q", draft.title()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].status").value("DRAFT"));
    }

    @Test
    void studentsCannotCreateOrEditCoursesThroughAdminEndpoints() throws Exception {
        var learner = account();
        String token = access(learner);
        mvc.perform(post("/api/admin/courses").header("Authorization", token).contentType("application/json")
                        .content("{\"title\":\"Forbidden\",\"languageCode\":\"it\",\"languageName\":\"Olasz\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/courses").header("Authorization", token)).andExpect(status().isForbidden());
    }

    @Test
    void archivedCourseRemainsAvailableToPriorLearnersButCannotAcquireNewLearners() throws Exception {
        var admin = adminAccount();
        var draft = courseAdmin.create(italian(false), admin.getEmail());
        content(draft.courseId());
        var published = courseAdmin.status(draft.courseId(),
                new CourseAdminService.Status(draft.version(), com.languageapp.backend.enums.CourseStatus.PUBLISHED),
                admin.getEmail());
        var old = account();
        profiles.changeActiveCourse(old.getEmail(), published.courseId(), null, 0, UUID.randomUUID());
        var away = otherCourse();
        profiles.changeActiveCourse(old.getEmail(), away.getCourseId(), null, 1, UUID.randomUUID());
        var archived = courseAdmin.status(published.courseId(),
                new CourseAdminService.Status(published.version(), com.languageapp.backend.enums.CourseStatus.ARCHIVED),
                admin.getEmail());
        assertEquals(archived.courseId(),
                profiles.changeActiveCourse(old.getEmail(), archived.courseId(), null, 2, UUID.randomUUID())
                        .getActiveCourseId());
        var newcomer = account();
        assertThrows(ForbiddenException.class,
                () -> profiles.changeActiveCourse(newcomer.getEmail(), archived.courseId(), null, 0,
                        UUID.randomUUID()));
        mvc.perform(get("/api/courses").header("Authorization", access(old)).param("q", archived.title())
                        .param("includeEnrolled", "true"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1));
        mvc.perform(get("/api/courses").header("Authorization", access(newcomer)).param("q", archived.title())
                        .param("includeEnrolled", "true"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));
        assertFalse(lessons.getAllLessonsForUser(old.getEmail()).isEmpty());
    }

    @Test
    void staleAdminVersionsCannotOverwriteSettingsAndLanguageLocksAfterContent() {
        var admin = adminAccount();
        var draft = courseAdmin.create(italian(false), admin.getEmail());
        var update = new com.languageapp.backend.dto.request.CourseSettingsRequest(draft.version(), "Updated title",
                "it", "Olasz", null, false, "it", null);
        var saved = courseAdmin.update(draft.courseId(), update, admin.getEmail());
        assertTrue(saved.version() > draft.version());
        assertThrows(ConflictException.class, () -> courseAdmin.update(draft.courseId(), update, admin.getEmail()));
        content(draft.courseId());
        var different = new com.languageapp.backend.dto.request.CourseSettingsRequest(saved.version(), saved.title(),
                "fr", "Francia", null, false, "fr", null);
        assertThrows(BadRequestException.class,
                () -> courseAdmin.update(saved.courseId(), different, admin.getEmail()));
    }

    @Test
    void disabledExternalDictionaryMakesNoProviderCallAndPreservesStoredVocabulary() {
        var admin = adminAccount();
        var draft = courseAdmin.create(italian(false), admin.getEmail());
        content(draft.courseId());
        var published = courseAdmin.status(draft.courseId(),
                new CourseAdminService.Status(draft.version(), com.languageapp.backend.enums.CourseStatus.PUBLISHED),
                admin.getEmail());
        var learner = account();
        profiles.changeActiveCourse(learner.getEmail(), published.courseId(), null, 0, UUID.randomUUID());
        clearInvocations(translations);
        assertThrows(BadRequestException.class,
                () -> service.lookupAndSaveWord(learner.getEmail(), "mela", "LESSON", published.courseId()));
        service.addKnownWordsBatch(learner.getEmail(), List.of("mela"), published.courseId());
        verify(translations, never()).translateAll(anyString(), anyList());
        tx.executeWithoutResult(s -> {
            var entry = new StudentVocabulary();
            entry.setUser(em.getReference(User.class, learner.getUserId()));
            entry.setCourse(em.getReference(Course.class, published.courseId()));
            entry.setWord("mela");
            entry.setTranslation("alma");
            entry.setSrsLevel(4);
            em.persist(entry);
        });
        assertEquals("alma",
                service.lookupAndSaveWord(learner.getEmail(), "mela", "LESSON", published.courseId()).getTranslation());
        verify(translations, never()).translateAll(anyString(), anyList());
    }

    @Test
    void providerProbeIsOutsideTransactionAndDefaultCourseCannotBeDisabled() {
        var admin = adminAccount();
        var draft = courseAdmin.create(italian(true), admin.getEmail());
        content(draft.courseId());
        assertNotNull(
                courseAdmin.probe(draft.courseId(), new CourseAdminService.Version(draft.version())).translation());
        var published = courseAdmin.status(draft.courseId(),
                new CourseAdminService.Status(draft.version(), com.languageapp.backend.enums.CourseStatus.PUBLISHED),
                admin.getEmail());
        var selected = courseAdmin.makeDefault(published.courseId(),
                new CourseAdminService.Version(published.version()), admin.getEmail());
        assertTrue(selected.defaultCourse());
        assertThrows(BadRequestException.class, () -> courseAdmin.status(selected.courseId(),
                new CourseAdminService.Status(selected.version(), com.languageapp.backend.enums.CourseStatus.DISABLED),
                admin.getEmail()));
    }

    Course otherCourse() {
        return tx.execute(s -> {
            var c = new Course();
            c.setLanguageCode(UUID.randomUUID().toString().substring(0, 8));
            c.setLanguageName("Other course");
            em.persist(c);
            em.flush();
            return c;
        });
    }

    @Test
    void sameLanguageCoursesUseExplicitIdentityAndKeepSeparateSrsData() {
        User u = account();
        Course a = u.getActiveCourse();
        Course b = tx.execute(s -> {
            var c = new Course();
            c.setLanguageCode(a.getLanguageCode());
            c.setLanguageName("Same language");
            c.setTitle("Second course");
            em.persist(c);
            em.flush();
            return c;
        });
        var first = service.lookupAndSaveWord(u.getEmail(), "apple", "LESSON", a.getCourseId());
        tx.executeWithoutResult(s -> words.findById(first.getVocabularyId()).orElseThrow().setSrsLevel(4));
        assertThrows(BadRequestException.class,
                () -> profiles.changeActiveCourse(u.getEmail(), a.getLanguageCode(), 0, UUID.randomUUID()));
        UUID intent = UUID.randomUUID();
        assertEquals(b.getCourseId(),
                profiles.changeActiveCourse(u.getEmail(), b.getCourseId(), null, 0, intent).getActiveCourseId());
        assertEquals(1,
                profiles.changeActiveCourse(u.getEmail(), b.getCourseId(), null, 0, intent).getActiveCourseRevision());
        assertThrows(ConflictException.class,
                () -> profiles.changeActiveCourse(u.getEmail(), a.getCourseId(), null, 1, intent));
        var second = service.lookupAndSaveWord(u.getEmail(), "apple", "LESSON", b.getCourseId());
        assertNotEquals(first.getVocabularyId(), second.getVocabularyId());
        assertEquals(4, words.findById(first.getVocabularyId()).orElseThrow().getSrsLevel());
        assertEquals(1, users.findCourseSelection(u.getEmail()).orElseThrow().revision());
    }

    @Test
    void publicCourseCatalogIsBoundedSearchableAndExcludesInactiveCourses() throws Exception {
        String prefix = "Catalog-" + UUID.randomUUID();
        tx.executeWithoutResult(s -> {
            for (int i = 0; i < 3; i++) {
                var c = new Course();
                c.setLanguageCode("it");
                c.setLanguageName("Italian");
                c.setTitle(prefix + "-" + i);
                c.setActive(i < 2);
                em.persist(c);
            }
        });
        var response = mvc.perform(get("/api/courses").param("q", prefix).param("limit", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.hasMore").value(true)).andReturn();
        var json = new tools.jackson.databind.ObjectMapper().readTree(response.getResponse().getContentAsString());
        String id = json.path("items").get(0).path("courseId").asText();
        mvc.perform(get("/api/courses").param("q", prefix).param("limit", "1")
                        .param("cursor", json.path("nextCursor").asText()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.items[0].courseId").value(org.hamcrest.Matchers.not(id)));
        mvc.perform(get("/api/courses").param("limit", "101")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/courses")).andExpect(status().isUnauthorized());
    }

    @Test
    void uuidCourseSelectionHttpContractDoesNotConfuseTwoCoursesSharingALanguage() throws Exception {
        User u = account();
        Course b = tx.execute(s -> {
            var c = new Course();
            c.setLanguageCode(u.getActiveCourse().getLanguageCode());
            c.setLanguageName("Other");
            c.setTitle("Business course");
            em.persist(c);
            em.flush();
            return c;
        });
        String token = access(u), intent = UUID.randomUUID().toString();
        mvc.perform(patch("/api/users/me/active-course").header("Authorization", token)
                        .param("courseId", b.getCourseId().toString())
                        .param("expectedRevision", "0").param("intentId", intent))
                .andExpect(status().isOk()).andExpect(jsonPath("$.activeCourseId").value(b.getCourseId().toString()))
                .andExpect(jsonPath("$.activeCourseName").value("Business course"));
        mvc.perform(patch("/api/users/me/active-course").header("Authorization", token)
                        .param("courseId", b.getCourseId().toString())
                        .param("expectedRevision", "0").param("intentId", intent))
                .andExpect(status().isOk()).andExpect(jsonPath("$.activeCourseRevision").value(1));
        mvc.perform(patch("/api/users/me/active-course").header("Authorization", token)
                        .param("courseCode", b.getLanguageCode())
                        .param("expectedRevision", "1").param("intentId", UUID.randomUUID().toString()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void legacyRegionalLanguageTagsAreCaseInsensitiveAndInactiveCoursesCannotBeSelected() {
        Course c = tx.execute(s -> {
            var value = new Course();
            value.setLanguageCode("de-AT");
            value.setLanguageName("Austrian German");
            em.persist(value);
            em.flush();
            return value;
        });
        assertEquals(c.getCourseId(), CourseSelection.selectable(courses, null, " DE-at ").getCourseId());
        tx.executeWithoutResult(s -> courses.findById(c.getCourseId()).orElseThrow().setActive(false));
        assertThrows(BadRequestException.class, () -> CourseSelection.selectable(courses, c.getCourseId(), null));
    }

    @Test
    void uuidLessonDropdownReadsOnlyTheRequestedCourseWithinItsReadTransaction() throws Exception {
        User u = account();
        Course b = tx.execute(s -> {
            var second = new Course();
            second.setLanguageCode(u.getActiveCourse().getLanguageCode());
            second.setLanguageName("Other course");
            em.persist(second);
            for (Course course : List.of(u.getActiveCourse(), second)) {
                var topic = new LessonTopic();
                topic.setName("Topic");
                topic.setCourse(em.getReference(Course.class, course.getCourseId()));
                em.persist(topic);
                var lesson = new Lesson();
                lesson.setTopic(topic);
                lesson.setTitle(course == second ? "Business lesson" : "General lesson");
                em.persist(lesson);
            }
            em.flush();
            return second;
        });
        mvc.perform(get("/api/lessons/all-for-challenge").header("Authorization", access(u))
                        .param("courseId", b.getCourseId().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].title").value("Business lesson"));
    }

    @Test
    void repeatedIntentIsIdempotentAndOldOrReusedIntentsCannotOverwrite() {
        User u = account();
        Course b = otherCourse();
        UUID first = UUID.randomUUID();
        var accepted = profiles.changeActiveCourse(u.getEmail(), b.getLanguageCode(), 0, first);
        assertEquals(1, accepted.getActiveCourseRevision());
        assertEquals(1,
                profiles.changeActiveCourse(u.getEmail(), b.getLanguageCode(), 0, first).getActiveCourseRevision());
        assertThrows(ConflictException.class,
                () -> profiles.changeActiveCourse(u.getEmail(), u.getActiveCourse().getLanguageCode(), 1, first));
        profiles.changeActiveCourse(u.getEmail(), u.getActiveCourse().getLanguageCode(), 1, UUID.randomUUID());
        assertThrows(ConflictException.class,
                () -> profiles.changeActiveCourse(u.getEmail(), b.getLanguageCode(), 0, first));
        var current = users.findCourseSelection(u.getEmail()).orElseThrow();
        assertEquals(u.getActiveCourse().getCourseId(), current.courseId());
        assertEquals(2, current.revision());
    }

    @Test
    void concurrentDifferentIntentsHaveOnlyOneWinner() throws Exception {
        User u = account();
        Course b = otherCourse(), c = otherCourse();
        var workers = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> attempts = new ArrayList<>();
            for (Course target : List.of(b, c))
                attempts.add(workers.submit(() -> {
                    start.await();
                    try {
                        profiles.changeActiveCourse(u.getEmail(), target.getLanguageCode(), 0, UUID.randomUUID());
                        return true;
                    } catch (ConflictException expected) {
                        return false;
                    }
                }));
            start.countDown();
            int wins = 0;
            for (var attempt : attempts) if (attempt.get(15, TimeUnit.SECONDS)) wins++;
            assertEquals(1, wins);
            assertEquals(1, users.findCourseSelection(u.getEmail()).orElseThrow().revision());
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void staleManagedUserSaveCannotRollBackCourseMetadata() throws Exception {
        User u = account();
        Course b = otherCourse();
        var worker = Executors.newSingleThreadExecutor();
        UUID intent = UUID.randomUUID();
        try {
            assertThrows(org.springframework.orm.ObjectOptimisticLockingFailureException.class,
                    () -> tx.executeWithoutResult(s -> {
                        var stale = users.findById(u.getUserId()).orElseThrow();
                        try {
                            worker.submit(
                                            () -> profiles.changeActiveCourse(u.getEmail(), b.getLanguageCode(), 0,
                                                    intent))
                                    .get(10, TimeUnit.SECONDS);
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                        stale.setXp(777);
                        users.saveAndFlush(stale);
                    }));
        } finally {
            worker.shutdownNow();
        }
        // A stale whole-user save is now rejected. An explicit fresh retry retains the course CAS metadata.
        tx.executeWithoutResult(s -> users.findForLearningUpdate(u.getUserId()).orElseThrow().setXp(777));
        var current = users.findById(u.getUserId()).orElseThrow();
        assertEquals(777, current.getXp());
        assertEquals(1, current.getActiveCourseRevision());
        assertEquals(intent, current.getLastCourseIntentId());
        assertEquals(b.getCourseId(), users.findCourseSelection(u.getEmail()).orElseThrow().courseId());
    }

    @Test
    void sameCourseIntentAdvancesRevisionAndInvalidTargetDoesNot() {
        User u = account();
        profiles.changeActiveCourse(u.getEmail(), u.getActiveCourse().getLanguageCode(), 0, UUID.randomUUID());
        assertThrows(ResourceNotFoundException.class,
                () -> profiles.changeActiveCourse(u.getEmail(), "missing-course", 1, UUID.randomUUID()));
        assertEquals(1, users.findCourseSelection(u.getEmail()).orElseThrow().revision());
    }

    @Test
    void explicitLookupKeepsItsCourseDuringASlowProviderCall() {
        User u = account();
        Course b = otherCourse();
        when(translations.translateAll(anyString(), anyList())).thenAnswer(call -> {
            assertEquals(u.getActiveCourse().getLanguageCode(), call.getArgument(0));
            profiles.changeActiveCourse(u.getEmail(), b.getLanguageCode(), 0, UUID.randomUUID());
            return Map.of("apple", "alma");
        });
        service.lookupAndSaveWord(u.getEmail(), "apple", "LESSON", u.getActiveCourse().getCourseId());
        assertEquals(1, words.findAllByUser_UserIdAndCourse_CourseIdOrderByFirstSeenAtDesc(u.getUserId(),
                u.getActiveCourse().getCourseId()).size());
        assertTrue(words.findAllByUser_UserIdAndCourse_CourseIdOrderByFirstSeenAtDesc(u.getUserId(), b.getCourseId())
                .isEmpty());
    }

    @Test
    void knownBatchAndReadsUseExplicitCourseAndPracticeRejectsMismatchedScope() {
        User u = account();
        Course b = otherCourse();
        UUID a = u.getActiveCourse().getCourseId();
        profiles.changeActiveCourse(u.getEmail(), b.getLanguageCode(), 0, UUID.randomUUID());
        service.addKnownWordsBatch(u.getEmail(), List.of("pear"), a);
        var word = words.findByUser_UserIdAndCourse_CourseIdAndWordIgnoreCase(u.getUserId(), a, "pear").orElseThrow();
        assertThrows(ConflictException.class,
                () -> service.recordPracticeResult(word.getVocabularyId(), u.getEmail(), true, b.getCourseId()));
        service.recordPracticeResult(word.getVocabularyId(), u.getEmail(), true, a);
        assertEquals(1, service.getVocabularyMap(u.getEmail(), a).size());
        assertTrue(service.getVocabularyMap(u.getEmail(), b.getCourseId()).isEmpty());
        assertEquals(1, service.getDetailedVocabularyForUser(u.getEmail(), a).size());
        assertTrue(service.getDetailedVocabularyForUser(u.getEmail(), b.getCourseId()).isEmpty());
    }

    @Test
    void publicDictionaryMutationsRequireAnExplicitCourse() throws Exception {
        User u = account();
        String bearer = access(u);
        mvc.perform(post("/api/vocabulary/lookup").header("Authorization", bearer).contentType("application/json")
                        .content("{\"word\":\"apple\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/vocabulary/known-batch").header("Authorization", bearer).contentType("application/json")
                        .content("{\"words\":[\"apple\"]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void notificationDueCountIsPerRequestedCourseAndCarriesCurrentSelection() throws Exception {
        User u = account();
        Course b = otherCourse();
        UUID a = u.getActiveCourse().getCourseId();
        service.lookupAndSaveWord(u.getEmail(), "apple", null, a);
        service.lookupAndSaveWord(u.getEmail(), "pear", null, a);
        service.lookupAndSaveWord(u.getEmail(), "birne", null, b.getCourseId());
        profiles.changeActiveCourse(u.getEmail(), b.getLanguageCode(), 0, UUID.randomUUID());
        mvc.perform(
                        get("/api/notifications/summary").param("courseId", a.toString()).header("Authorization",
                                access(u)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.dueVocabularyCount").value(2))
                .andExpect(jsonPath("$.vocabularyCourseId").value(a.toString()))
                .andExpect(jsonPath("$.activeCourseId").value(b.getCourseId().toString()))
                .andExpect(jsonPath("$.activeCourseRevision").value(1));
    }

    @Test
    void staleHttpSelectionReturnsConflictAndMissingRevisionReturnsBadRequest() throws Exception {
        User u = account();
        Course b = otherCourse();
        String bearer = access(u);
        mvc.perform(patch("/api/users/me/active-course").param("courseCode", b.getLanguageCode())
                        .header("Authorization", bearer))
                .andExpect(status().isBadRequest());
        profiles.changeActiveCourse(u.getEmail(), b.getLanguageCode(), 0, UUID.randomUUID());
        mvc.perform(patch("/api/users/me/active-course").param("courseCode", u.getActiveCourse().getLanguageCode())
                        .param("expectedRevision", "0")
                        .param("intentId", UUID.randomUUID().toString()).header("Authorization", bearer))
                .andExpect(status().isConflict());
    }

    @Test
    void lessonResponseAndDashboardReadsKeepTheExplicitCourseAfterGlobalSwitch() {
        User u = account();
        UUID a = u.getActiveCourse().getCourseId();
        Course b = otherCourse();
        UUID lessonId = tx.execute(s -> {
            LessonTopic topic = new LessonTopic();
            topic.setCourse(em.getReference(Course.class, a));
            topic.setName("Test topic");
            em.persist(topic);
            Lesson lesson = new Lesson();
            lesson.setTopic(topic);
            lesson.setTitle("English lesson");
            lesson.setLanguage("en");
            em.persist(lesson);
            Exercise exercise = new Exercise();
            exercise.setLesson(lesson);
            exercise.setDifficulty("EASY");
            exercise.setType("TRANSLATION");
            exercise.setContent(Map.of("question", "apple", "questionLang", "en", "answerLang", "hu"));
            exercise.setCorrectAnswer(Map.of("answer", "alma"));
            em.persist(exercise);
            return lesson.getLessonId();
        });
        var attempt = lessons.startAttempt(lessonId, u.getEmail(), null, null);
        assertEquals(a, attempt.courseId());
        assertEquals(u.getActiveCourse().getLanguageCode(), attempt.courseCode());
        profiles.changeActiveCourse(u.getEmail(), b.getLanguageCode(), 0, UUID.randomUUID());
        assertEquals(1, lessons.getAllLessonsForUser(u.getEmail(), a).size());
        assertTrue(lessons.getAllLessonsForUser(u.getEmail(), b.getCourseId()).isEmpty());
        assertEquals(a, attempt.courseId());
    }
}
