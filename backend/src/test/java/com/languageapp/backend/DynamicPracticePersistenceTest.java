package com.languageapp.backend;

import com.languageapp.backend.config.DataSeeder;
import com.languageapp.backend.dto.request.*;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.exception.*;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.scheduler.*;
import com.languageapp.backend.security.*;
import com.languageapp.backend.service.*;
import com.languageapp.backend.validation.WordMatching;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named="DYNAMIC_PRACTICE_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_practice_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties = {"spring.datasource.url=${DYNAMIC_PRACTICE_TEST_DATABASE_URL}", "spring.jpa.hibernate" +
        ".ddl-auto=validate", "spring.jpa.show-sql=false",
        "jwt.secret=U2VjdXJpdHkgZm91bmRhdGlvbnMgdGVzdCBvbmx5IHNpZ25pbmcga2V5IG5vdCBmb3IgZGVwbG95bWVudCE="})
class DynamicPracticePersistenceTest {
    static final Instant NOW = Instant.parse("2026-10-28T10:00:00Z");
    @Autowired
    DynamicPracticeService service;
    @Autowired
    CurriculumService curriculum;
    @Autowired
    LessonService lessons;
    @Autowired
    EvaluationService evaluation;
    @Autowired
    LessonAttemptRepository lessonAttempts;
    @Autowired
    PersonalVocabularyService personal;
    @Autowired
    VocabularyBudgets budgets;
    @Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired
    VocabularyService vocabulary;
    @Autowired
    DynamicPracticeAttemptRepository attempts;
    @Autowired
    StudentVocabularyRepository words;
    @Autowired
    UserRepository users;
    @Autowired
    UserService profiles;
    @Autowired
    ListReadService lists;
    @Autowired
    RefreshTokenService sessions;
    @Autowired
    JwtService jwt;
    @Autowired
    PasswordEncoder encoder;
    @Autowired
    EntityManager em;
    @Autowired
    PlatformTransactionManager manager;
    @Autowired
    WebApplicationContext context;
    @Autowired
    tools.jackson.databind.ObjectMapper json;
    @MockitoBean
    Clock clock;
    @MockitoBean
    DataSeeder seeder;
    @MockitoBean
    EmailService mail;
    @MockitoBean
    ImageStorageService images;
    @MockitoBean
    StreakService streak;
    @MockitoBean
    AchievementService achievements;
    @MockitoBean
    SseService sse;
    @MockitoBean
    AssignmentExpiryScheduler expiry;
    @MockitoBean
    ChallengeScheduler challenges;
    TransactionTemplate tx;

    record Fixture(UUID user, String email, UUID course, List<UUID> words) {
    }

    @BeforeEach
    void setup() {
        tx = new TransactionTemplate(manager);
        when(clock.instant()).thenReturn(NOW);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
    }

    Fixture fixture(int count, boolean due) {
        return tx.execute(s -> {
            String key = UUID.randomUUID().toString().substring(0, 8);
            var course = new Course();
            course.setLanguageCode(key);
            course.setLanguageName("Practice test");
            em.persist(course);
            var user = new User();
            user.setName("Practice " + key);
            user.setEmail(key + "@example.test");
            user.setActiveCourse(course);
            user.setXp(10);
            user.setVerified(true);
            user.setPasswordHash(encoder.encode("Practice-password"));
            em.persist(user);
            var ids = new ArrayList<UUID>();
            for (int i = 0; i < count; i++) {
                var word = new StudentVocabulary();
                word.setUser(user);
                word.setCourse(course);
                word.setWord("green apple " + i);
                word.setTranslation("zöld alma " + i);
                word.setSrsLevel(1);
                word.setNextPracticeAt(due ? NOW.minusSeconds(10) : NOW.plusSeconds(3600));
                em.persist(word);
                em.flush();
                ids.add(word.getVocabularyId());
            }
            return new Fixture(user.getUserId(), user.getEmail(), course.getCourseId(), ids);
        });
    }

    DynamicPracticeSubmitRequest submit(UUID id, boolean correct) {
        var a = attempts.findById(id).orElseThrow();
        var request = new DynamicPracticeSubmitRequest();
        request.setAttemptId(id);
        request.setResults(a.getQuestions().stream().map(q -> {
            var answer = new DynamicPracticeSubmitRequest.AnswerResult();
            answer.setExerciseId(q.exercise().getExerciseId());
            answer.setAnswer(correct ? q.expectedAnswer() : "WRONG");
            return answer;
        }).toList());
        return request;
    }

    int xp(Fixture f) {
        return users.findById(f.user).orElseThrow().getXp();
    }

    void finishMatching(Fixture fixture, DynamicPracticeService.Start start) {
        var question = attempts.findById(start.attemptId()).orElseThrow().getQuestions().getFirst();
        long revision = 0;
        for (var pair : WordMatching.decode(question.expectedAnswer()).entrySet())
            service.match(fixture.email(), start.attemptId(), question.exercise().getExerciseId(),
                    new WordMatching.Move(revision++, pair.getKey(), pair.getValue()));
    }

    PersonalVocabularyService.Save save(Fixture f, String word, String translation, Long version) {
        return new PersonalVocabularyService.Save(f.course, word, translation, version);
    }

    void addFutureSynonym(Fixture f, String... meanings) {
        var synonym = personal.create(f.email(), new PersonalVocabularyService.Save(
                f.course(), "synonym", "rokon értelmű szó", null, List.of(meanings)));
        jdbc.update("update student_vocabulary set next_practice_at=? where vocabulary_id=?",
                java.sql.Timestamp.from(NOW.plusSeconds(3600)), synonym.vocabularyId());
    }

    @Test
    void reverseTranslationAndChoiceUseTheTargetLanguageAndGradeOnTheServer() {
        var f = fixture(10, true);
        var start = service.start(f.email(), f.course());
        var questions = attempts.findById(start.attemptId()).orElseThrow().getQuestions();
        var language = jdbc.queryForObject("select language_code from courses where course_id=?", String.class,
                f.course());

        for (var type : List.of("TRANSLATION", "MULTIPLE_CHOICE")) {
            var exercise = start.exercises().stream()
                    .filter(item -> type.equals(item.getType()) && language.equals(item.getAnswerLang()))
                    .findFirst().orElseThrow();
            var snapshot = questions.stream()
                    .filter(item -> item.exercise().getExerciseId().equals(exercise.getExerciseId()))
                    .findFirst().orElseThrow();
            var card = words.findById(snapshot.vocabularyId()).orElseThrow();

            assertEquals("hu", exercise.getQuestionLang());
            assertTrue(exercise.getQuestion().endsWith(card.getTranslation()));
            assertNull(exercise.getCorrectAnswer());
            assertNull(exercise.getTargetWord());
            assertEquals(card.getWord(), snapshot.expectedAnswer());
            if (type.equals("MULTIPLE_CHOICE")) {
                assertEquals(4, new HashSet<>(exercise.getOptions()).size());
                assertTrue(exercise.getOptions().contains(card.getWord()));
            }
            var checked = service.check(f.email(), new DynamicPracticeCheckRequest(
                    start.attemptId(), exercise.getExerciseId(), card.getWord()));
            assertTrue(checked.correct());
        }

        finishMatching(f, start);
        var result = service.submit(f.email(), submit(start.attemptId(), true));
        assertEquals(start.exercises().size(), result.correctCount());
        assertEquals(30, result.earnedXp());
    }

    @Test
    void reverseChoiceOmitsSynonymsAndAmbiguousTypedPromptsFallBackToHungarian() {
        var f = fixture(10, true);
        var synonym = personal.create(f.email(), new PersonalVocabularyService.Save(f.course(), "synonym",
                "rokon értelmű szó", null,
                java.util.stream.IntStream.range(0, 10).mapToObj(i -> "ZÖLD ALMA " + i).toList()));
        jdbc.update("update student_vocabulary set next_practice_at=? where vocabulary_id=?",
                java.sql.Timestamp.from(NOW.plusSeconds(3600)), synonym.vocabularyId());

        var start = service.start(f.email(), f.course());
        assertTrue(start.exercises().stream().filter(exercise -> "TRANSLATION".equals(exercise.getType()))
                .allMatch(exercise -> "hu".equals(exercise.getAnswerLang())));
        var choice = start.exercises().stream()
                .filter(exercise -> "MULTIPLE_CHOICE".equals(exercise.getType()) &&
                        !"hu".equals(exercise.getAnswerLang()))
                .findFirst().orElseThrow();
        assertFalse(choice.getOptions().contains("synonym"));
    }

    @Test
    void synonymOutsideTheHundredCardSampleChangesTypedTranslationButKeepsTheWordBank() {
        var f = fixture(101, false);
        String outsideWord = "alternative expression";
        var targetLanguage = tx.execute(status -> {
            var user = em.find(User.class, f.user());
            var course = user.getActiveCourse();
            var sample = words.findAllByUserAndCourse(user, course, PageRequest.of(0, 100));
            assertEquals(100, sample.size());
            var outsideIds = new HashSet<>(f.words());
            sample.forEach(card -> outsideIds.remove(card.getVocabularyId()));
            assertEquals(1, outsideIds.size());

            // Four cards make a matching board; the remaining five exercise every shuffled format.
            var due = sample.subList(0, 9);
            due.forEach(card -> card.setNextPracticeAt(NOW.minusSeconds(10)));
            var outside = em.find(StudentVocabulary.class, outsideIds.iterator().next());
            outside.setWord(outsideWord);
            outside.setPersonalMeaning(true);
            outside.setPersonalAcceptedMeanings(due.stream().map(StudentVocabulary::getTranslation).toList());
            assertTrue(outside.getNextPracticeAt().isAfter(NOW));
            return course.getLanguageCode();
        });

        var start = service.start(f.email(), f.course());
        var questions = start.exercises();
        assertEquals(6, questions.size());
        assertEquals(1, questions.stream().filter(q -> WordMatching.TYPE.equals(q.getType())).count());
        var translations = questions.stream().filter(q -> "TRANSLATION".equals(q.getType())).toList();
        assertEquals(2, translations.size());
        assertTrue(translations.stream().allMatch(q -> "hu".equals(q.getAnswerLang())
                && q.getQuestion().startsWith("Fordítsd le magyarra: ")));

        var banks = questions.stream().filter(q -> "WORD_BANK".equals(q.getType())).toList();
        assertEquals(1, banks.size());
        var bank = banks.getFirst();
        var question = attempts.findById(start.attemptId()).orElseThrow().getQuestions().stream()
                .filter(q -> bank.getExerciseId().equals(q.exercise().getExerciseId())).findFirst().orElseThrow();
        var card = words.findById(question.vocabularyId()).orElseThrow();
        assertTrue(bank.getQuestion().endsWith(card.getTranslation()));
        assertEquals("hu", bank.getQuestionLang());
        assertEquals(targetLanguage, bank.getAnswerLang());
        assertEquals(Arrays.stream(card.getWord().split(" ")).sorted().toList(),
                bank.getOptions().stream().sorted().toList());
        assertTrue(Collections.disjoint(bank.getOptions(), List.of(outsideWord.split(" "))));
        assertTrue(service.check(f.email(), new DynamicPracticeCheckRequest(
                start.attemptId(), bank.getExerciseId(), card.getWord())).correct());
    }

    @Test
    void reversePromptsUseTheDisplayedMeaningToCheckForConflicts() {
        var f = fixture(0, true);
        var cards = new HashMap<UUID, PersonalVocabularyService.Card>();
        for (int i = 0; i < 9; i++) {
            var card = personal.create(f.email(), new PersonalVocabularyService.Save(
                    f.course(), "green apple " + i, "zöld alma " + i, null, List.of("zöld gyümölcs " + i)));
            cards.put(card.vocabularyId(), card);
        }
        addFutureSynonym(f,
                cards.values().stream().map(PersonalVocabularyService.Card::translation).toArray(String[]::new));

        var start = service.start(f.email(), f.course());
        var questions = attempts.findById(start.attemptId()).orElseThrow().getQuestions();
        var choice = questions.stream().filter(q -> "MULTIPLE_CHOICE".equals(q.exercise().getType())
                && !"hu".equals(q.exercise().getAnswerLang())).findFirst().orElseThrow();
        var choiceCard = cards.get(choice.vocabularyId());
        assertEquals(choiceCard.word(), choice.expectedAnswer());
        assertTrue(choice.exercise().getQuestion().endsWith(choiceCard.translation())
                || choice.exercise().getQuestion().endsWith(choiceCard.acceptedMeanings().getFirst()));
        if (choice.exercise().getQuestion().endsWith(choiceCard.translation())) {
            assertFalse(choice.exercise().getOptions().contains("synonym"));
        }
        questions.stream().filter(q -> "TRANSLATION".equals(q.exercise().getType())
                && !"hu".equals(q.exercise().getAnswerLang())).forEach(q -> {
            var card = cards.get(q.vocabularyId());
            assertTrue(q.exercise().getQuestion().endsWith(card.acceptedMeanings().getFirst()));
            assertEquals(card.word(), q.expectedAnswer());
        });
    }

    @Test
    void manuallySavedExpressionsWithRepeatedWhitespaceHaveNoBlankWordBankTiles() {
        var f = fixture(0, true);
        for (int i = 0; i < 9; i++) {
            personal.create(f.email(), save(f, "green  apple\u00a0" + i, "zöld alma " + i, null));
        }
        var start = service.start(f.email(), f.course());
        var bank = attempts.findById(start.attemptId()).orElseThrow().getQuestions().stream()
                .filter(q -> "WORD_BANK".equals(q.exercise().getType())).findFirst().orElseThrow();
        var stored = words.findById(bank.vocabularyId()).orElseThrow();
        assertTrue(stored.getWord().contains("  "));
        assertEquals(3, bank.exercise().getOptions().size());
        assertTrue(bank.exercise().getOptions().stream().noneMatch(String::isBlank));
        var answer = "green apple " + stored.getWord().substring(stored.getWord().length() - 1);
        assertTrue(service.check(f.email(), new DynamicPracticeCheckRequest(
                start.attemptId(), bank.exercise().getExerciseId(), answer)).correct());
        finishMatching(f, start);
        assertEquals(start.exercises().size(),
                service.submit(f.email(), submit(start.attemptId(), true)).correctCount());
        assertEquals(1, words.findById(bank.vocabularyId()).orElseThrow().getSrsLevel());
    }

    @Test
    void ownAdditionalMeaningsStayPrivateAndCountInPracticeWithoutChangingSrs() {
        var f = fixture(0, true);
        var card = personal.create(f.email(),
                new PersonalVocabularyService.Save(f.course(), "custom", "egyéni", null, List.of("saját", "másik")));
        assertTrue(card.personalMeaning());
        assertEquals(List.of("saját", "másik"), card.acceptedMeanings());
        var stored = words.findById(card.vocabularyId()).orElseThrow();
        assertEquals(List.of("saját", "másik"), stored.getPersonalAcceptedMeanings());
        assertEquals(List.of("saját", "másik"), lists.vocabulary(f.email(), f.course(),
                        com.languageapp.backend.dto.request.ListQuery.of(Map.of(), "ASC")).items().getFirst()
                .acceptedMeanings());
        assertTrue(json.writeValueAsString(profiles.exportUserData(f.email()).get("vocabulary")).contains("másik"));
        addFutureSynonym(f, card.translation(), "saját", "másik");
        var start = service.start(f.email(), f.course());
        var question = attempts.findById(start.attemptId()).orElseThrow().getQuestions().getFirst();
        assertEquals("TRANSLATION", question.exercise().getType());
        assertEquals(List.of("saját", "másik"), question.acceptedAnswers());
        assertTrue(service.check(f.email(),
                        new DynamicPracticeCheckRequest(start.attemptId(), question.exercise().getExerciseId(), "m" +
                                "ásik"))
                .correct());
        var response = submit(start.attemptId(), true);
        response.getResults().getFirst().setAnswer("másik");
        assertEquals(1, service.submit(f.email(), response).correctCount());
        var before = words.findById(card.vocabularyId()).orElseThrow();
        var updated = personal.update(f.email(), card.vocabularyId(),
                new PersonalVocabularyService.Save(f.course(), "custom", "egyéni", before.getContentVersion(),
                        List.of("harmadik")));
        var after = words.findById(card.vocabularyId()).orElseThrow();
        assertEquals(List.of("harmadik"), updated.acceptedMeanings());
        assertEquals(before.getSrsLevel(), after.getSrsLevel());
        assertEquals(before.getNextPracticeAt(), after.getNextPracticeAt());
        assertThrows(BadRequestException.class, () -> personal.update(f.email(), card.vocabularyId(),
                new PersonalVocabularyService.Save(f.course(), "custom", "egyéni", after.getContentVersion(),
                        List.of("EGYÉNI"))));
    }

    @Test
    void fourCorrectAnswersWithThreeAutomaticAndOnePersonalEarnSevenXp() {
        var f = fixture(5, true);
        UUID personalWord = f.words().getFirst();
        jdbc.update(
                "update student_vocabulary set manually_added=true,personal_meaning=true,next_practice_at=? where " +
                        "vocabulary_id=?",
                java.sql.Timestamp.from(NOW.minusSeconds(20)), personalWord);
        var start = service.start(f.email(), f.course());
        finishMatching(f, start);
        var request = submit(start.attemptId(), true);
        request.getResults().getLast().setAnswer("WRONG");
        var result = service.submit(f.email(), request);
        assertEquals(1, result.correctCount());
        assertEquals(2, result.totalQuestions());
        assertEquals(7, result.earnedXp());
        assertEquals(new com.languageapp.backend.dto.response.DynamicPracticeResult.Rewards(6, 1, 1, 50),
                result.rewards());
        assertEquals(1, personal.limits(f.email()).personalXpToday());
        assertEquals(result, service.submit(f.email(), request));
        assertEquals(17, xp(f));
        assertEquals(1, personal.limits(f.email()).personalXpToday());
    }

    @Test
    void dueCorrectCurricularHUBReviewsAccumulateAcrossRealSubmissionsAndReplayPaysOnce() {
        var f = fixture(3, true);
        var activation = jdbc.queryForObject("select activated_at from reward_economy", java.time.OffsetDateTime.class);
        when(clock.instant()).thenReturn(activation.toInstant().plusSeconds(60));
        tx.executeWithoutResult(status -> {
            var course = em.find(Course.class, f.course());
            var topic = new LessonTopic();
            topic.setCourse(course);
            topic.setName("Gyakorlandó szavak");
            em.persist(topic);
            var lesson = new Lesson();
            lesson.setTopic(topic);
            lesson.setTitle("Szókincs");
            lesson.setLanguage(course.getLanguageCode());
            em.persist(lesson);
            for (int i = 0; i < 3; i++) {
                var exercise = new Exercise();
                exercise.setLesson(lesson);
                exercise.setDifficulty("EASY");
                exercise.setType("TRANSLATION");
                exercise.setContent(Map.of("hintParts", List.of(
                        Map.of("text", "zöld alma " + i, "lang", "hu"),
                        Map.of("text", "=", "lang", "hu"),
                        Map.of("text", "green apple " + i, "lang", course.getLanguageCode()))));
                em.persist(exercise);
            }
        });
        var first = service.start(f.email(), f.course());
        var mixed = submit(first.attemptId(), true);
        mixed.getResults().getLast().setAnswer("WRONG");
        service.submit(f.email(), mixed);
        assertEquals(0L,
                jdbc.queryForObject("select balance from reward_accounts where user_id = ?", Long.class, f.user()));
        var second = service.start(f.email(), f.course());
        var correct = submit(second.attemptId(), true);
        service.submit(f.email(), correct);
        service.submit(f.email(), correct);
        assertEquals(10L,
                jdbc.queryForObject("select balance from reward_accounts where user_id = ?", Long.class, f.user()));
    }

    @Test
    void manuallyAddedCommonMeaningStillEarnsAutomaticXpWithoutUsingPersonalBudget() {
        var f = fixture(5, true);
        jdbc.update("update student_vocabulary set manually_added=true where vocabulary_id=?", f.words().getFirst());
        var start = service.start(f.email(), f.course());
        finishMatching(f, start);
        var request = submit(start.attemptId(), true);
        request.getResults().getLast().setAnswer("WRONG");
        var result = service.submit(f.email(), request);
        assertEquals(1, result.correctCount());
        assertEquals(8, result.earnedXp());
        assertEquals(new com.languageapp.backend.dto.response.DynamicPracticeResult.Rewards(8, 0, 0, 50),
                result.rewards());
        assertEquals(0, personal.limits(f.email()).personalXpToday());
    }

    @Test
    void olderCompletedResultsWithoutRewardBreakdownRemainReplayable() {
        var f = fixture(1, true);
        var start = service.start(f.email(), f.course());
        var request = submit(start.attemptId(), true);
        var first = service.submit(f.email(), request);
        jdbc.update("update dynamic_practice_attempts set result=result-'rewards' where attempt_id=?",
                start.attemptId());
        var legacy = service.submit(f.email(), request);
        assertEquals(first.earnedXp(), legacy.earnedXp());
        assertNull(legacy.rewards());
        assertEquals(22, xp(f));
    }

    @Test
    void manualCardUsesOnlyAnExactPublicMeaningAndKeepsPrivateMeaningsOnLaterLookup() {
        var f = fixture(0, true);
        jdbc.update(
                "insert into dictionary_translations(translation_id,source_language,target_language,word_key," +
                        "translation) values (?,?,'hu','apple','alma')",
                UUID.randomUUID(),
                jdbc.queryForObject("select language_code from courses where course_id=?", String.class, f.course));
        var common = personal.create(f.email, save(f, "Apple", "alma", null));
        assertTrue(common.manuallyAdded());
        assertFalse(common.personalMeaning());
        var own = personal.create(f.email, save(f, "other", "saját", null));
        assertTrue(own.personalMeaning());
        assertEquals(own.vocabularyId(),
                vocabulary.lookupAndSaveWord(f.email, "OTHER", "LESSON", f.course).getVocabularyId());
        assertEquals("saját", vocabulary.lookupAndSaveWord(f.email, "other", "LESSON", f.course).getTranslation());
        var duplicate = personal.create(f.email, save(f, " APPLE ", "más", null));
        assertTrue(duplicate.existing());
        assertEquals(common.vocabularyId(), duplicate.vocabularyId());
        assertEquals("alma", duplicate.translation());
        assertEquals(2, personal.limits(f.email).createdToday());
    }

    @Test
    void pendingSharedLookupDoesNotCaptureManualMeaning() {
        var f = fixture(0, true);
        var language = jdbc.queryForObject("select language_code from courses where course_id=?", String.class,
                f.course());
        jdbc.update(
                "insert into dictionary_translations(translation_id,source_language,target_language,word_key) values " +
                        "(?,?,'hu','pending')",
                UUID.randomUUID(), language);
        var manual = personal.create(f.email(), save(f, "pending", "saját jelentés", null));
        assertTrue(manual.personalMeaning());
        assertEquals("saját jelentés", manual.translation());
    }

    @Test
    void approvedMeaningIsFrozenForDynamicTranslationAndAcceptedOnCheckAndSubmit() {
        var f = fixture(1, true);
        var card = words.findById(f.words().getFirst()).orElseThrow();
        var language = jdbc.queryForObject("select language_code from courses where course_id=?", String.class,
                f.course());
        var shared = UUID.randomUUID();
        jdbc.update(
                "insert into dictionary_translations(translation_id,source_language,target_language,word_key," +
                        "translation,accepted_meanings) values (?,?,'hu',?,?,'[\"zöld gyümölcs\"]'::jsonb)",
                shared, language.toLowerCase(Locale.ROOT), card.getWord(), card.getTranslation());
        jdbc.update(
                "update student_vocabulary set shared_translation_id=?,shared_translation_version=0 where " +
                        "vocabulary_id=?",
                shared, card.getVocabularyId());
        addFutureSynonym(f, card.getTranslation(), "zöld gyümölcs");
        var start = service.start(f.email(), f.course());
        var question = attempts.findById(start.attemptId()).orElseThrow().getQuestions().getFirst();
        assertEquals("TRANSLATION", question.exercise().getType());
        assertEquals(List.of("zöld gyümölcs"), question.acceptedAnswers());
        jdbc.update("update dictionary_translations set accepted_meanings='[]'::jsonb where translation_id=?", shared);
        assertTrue(service.check(f.email(),
                new DynamicPracticeCheckRequest(start.attemptId(), question.exercise().getExerciseId(),
                        "zöld gyümölcs")).correct());
        var request = submit(start.attemptId(), true);
        request.getResults().getFirst().setAnswer("zöld gyümölcs");
        assertEquals(1, service.submit(f.email(), request).correctCount());
        assertTrue(service.check(f.email(),
                        new DynamicPracticeCheckRequest(start.attemptId(), question.exercise().getExerciseId(), "más"))
                .correct());
    }

    @Test
    void personalEditsKeepSrsAndProtectVersionOwnershipAndCourse() {
        var f = fixture(1, true);
        var other = fixture(0, true);
        var id = f.words.getFirst();
        var before = words.findById(id).orElseThrow();
        var updated = personal.update(f.email, id,
                save(f, before.getWord(), "saját jelentés", before.getContentVersion()));
        assertTrue(updated.personalMeaning());
        var after = words.findById(id).orElseThrow();
        assertEquals(before.getSrsLevel(), after.getSrsLevel());
        assertEquals(before.getNextPracticeAt(), after.getNextPracticeAt());
        assertThrows(ConflictException.class,
                () -> personal.update(f.email, id, save(f, before.getWord(), "stale", before.getContentVersion())));
        assertThrows(ForbiddenException.class,
                () -> personal.update(other.email, id, save(other, before.getWord(), "private", updated.version())));
        assertThrows(BadRequestException.class, () -> personal.delete(f.email, id, f.course, updated.version()));
        assertEquals(0, personal.limits(f.email).cards());
    }

    @Test
    void deletingManualCardFreesSpaceButDoesNotRefundDailyCreations() {
        var f = fixture(0, true);
        var a = personal.create(f.email, save(f, "custom", "saját", null));
        personal.delete(f.email, a.vocabularyId(), f.course, a.version());
        assertEquals(0, personal.limits(f.email).cards());
        assertEquals(1, personal.limits(f.email).createdToday());
        personal.create(f.email, save(f, "custom", "új", null));
        assertEquals(2, personal.limits(f.email).createdToday());
    }

    @Test
    void budgetsSurviveServiceCallsAndResetOnlyAtUtcDayBoundary() {
        var f = fixture(0, true);
        personal.create(f.email, save(f, "first", "első", null));
        jdbc.update("update vocabulary_daily_budgets set cards_created=100,personal_xp=49 where user_id=?", f.user);
        assertThrows(BadRequestException.class, () -> personal.create(f.email, save(f, "blocked", "tiltott", null)));
        assertEquals(1, tx.execute(t -> budgets.award(f.user, 20)).intValue());
        assertEquals(0, tx.execute(t -> budgets.award(f.user, 20)).intValue());
        when(clock.instant()).thenReturn(NOW.plus(Duration.ofDays(1)));
        assertEquals(0, personal.limits(f.email).createdToday());
        personal.create(f.email, save(f, "tomorrow", "holnap", null));
        assertEquals(1, personal.limits(f.email).createdToday());
        assertEquals(0, personal.limits(f.email).personalXpToday());
    }

    @Test
    void personalPracticeEarnsHalfXpAndCappedBonusWithoutStoppingSrs() {
        var f = fixture(0, true);
        var own = personal.create(f.email, save(f, "custom", "saját", null));
        jdbc.update("update vocabulary_daily_budgets set personal_xp=48 where user_id=?", f.user);
        var start = service.start(f.email, f.course);
        var request = submit(start.attemptId(), true);
        assertEquals(2, service.submit(f.email, request).earnedXp());
        assertEquals(2, service.submit(f.email, request).earnedXp());
        assertEquals(12, xp(f));
        assertEquals(50, personal.limits(f.email).personalXpToday());
        assertEquals(1, words.findById(own.vocabularyId()).orElseThrow().getSrsLevel());
        verify(achievements).checkAndAwardAchievements(any(), eq(-1));
        personal.create(f.email, save(f, "another", "másik", null));
        var next = service.start(f.email, f.course);
        assertEquals(0, service.submit(f.email, submit(next.attemptId(), true)).earnedXp());
    }

    @Test
    void mixedPracticeKeepsAutomaticXpOutsidePersonalBudget() {
        var f = fixture(1, true);
        personal.create(f.email, save(f, "custom", "saját", null));
        jdbc.update("update vocabulary_daily_budgets set personal_xp=50 where user_id=?", f.user);
        var start = service.start(f.email, f.course);
        assertEquals(2, service.submit(f.email, submit(start.attemptId(), true)).earnedXp());
    }

    @Test
    void editingDuringAllocatedPracticeCannotGradeOldContentOrAwardXp() {
        var f = fixture(0, true);
        var own = personal.create(f.email, save(f, "custom", "saját", null));
        var start = service.start(f.email, f.course);
        var request = submit(start.attemptId(), true);
        personal.update(f.email, own.vocabularyId(), save(f, "custom", "módosított", own.version()));
        assertEquals(0, service.submit(f.email, request).earnedXp());
        assertEquals(0, words.findById(own.vocabularyId()).orElseThrow().getSrsLevel());
    }

    @Test
    void concurrentDuplicateCreatesExactlyOneCardAndConsumesOneSlot() throws Exception {
        var f = fixture(0, true);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var tasks = pool.invokeAll(List.<Callable<PersonalVocabularyService.Card>>of(
                    () -> personal.create(f.email, save(f, "duplicate", "azonos", null)),
                    () -> personal.create(f.email, save(f, "DUPLICATE", "azonos", null))));
            assertEquals(tasks.get(0).get().vocabularyId(), tasks.get(1).get().vocabularyId());
            assertEquals(1, personal.limits(f.email).createdToday());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void totalManualCapacityIsGlobalAndFreedByDeletion() {
        var f = fixture(0, true);
        jdbc.update(
                "insert into student_vocabulary(vocabulary_id,user_id,course_id,word,translation,srs_level," +
                        "first_seen_at,next_practice_at,manually_added,personal_meaning) select gen_random_uuid(),?," +
                        "?,'bulk-'||n,'saját',0,now(),now(),true,true from generate_series(1,1000) n",
                f.user, f.course);
        assertThrows(BadRequestException.class, () -> personal.create(f.email, save(f, "blocked", "tiltott", null)));
        var row = jdbc.queryForMap(
                "select vocabulary_id,content_version from student_vocabulary where user_id=? limit 1", f.user);
        personal.delete(f.email, (UUID) row.get("vocabulary_id"), f.course,
                ((Number) row.get("content_version")).longValue());
        personal.create(f.email, save(f, "allowed", "engedett", null));
        assertEquals(1000, personal.limits(f.email).cards());
        assertEquals(0, words.countByUser_UserId(f.user));
    }

    @Test
    void cardEndpointsRequireAuthenticationAndCheckOwner() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(post("/api/vocabulary/cards").contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
        var f = fixture(0, true);
        var other = fixture(0, true);
        var card = personal.create(f.email, save(f, "private", "magán", null));
        var session = sessions.createSession(other.user);
        String token = jwt.generateSessionToken(
                org.springframework.security.core.userdetails.User.withUsername(other.email).password("unused")
                        .roles("STUDENT").build(), session.id());
        mvc.perform(put("/api/vocabulary/cards/" + card.vocabularyId()).header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(json.writeValueAsString(save(other, "private", "tiltott", card.version()))))
                .andExpect(status().isForbidden());
    }

    @Test
    void publicAllocationContainsLanguagesAndNoPrematureSolutionsOrTargetWord() {
        Fixture f = fixture(10, true);
        var started = service.start(f.email, f.course);
        assertEquals(7, started.exercises().size());
        String payload = json.writeValueAsString(started);
        assertFalse(payload.contains("\"correctAnswer\""));
        assertFalse(payload.contains("\"targetWord\""));
        assertFalse(payload.contains("\"hint\""));
        for (var e : started.exercises()) {
            assertNotNull(e.getAnswerLang());
            assertEquals("hu", e.getQuestionLang());
            if (e.getQuestionParts() != null) assertEquals(e.getQuestion(),
                    e.getQuestionParts().stream().map(p -> p.text()).collect(java.util.stream.Collectors.joining()));
        }
        assertEquals(started.attemptId(), service.start(f.email, f.course).attemptId());
    }

    @Test
    void startIsBoundToActiveCourseAndOnlyAllocatesDueOwnedWords() {
        Fixture f = fixture(15, true), other = fixture(2, true);
        var start = service.start(f.email, f.course);
        assertEquals(7, start.exercises().size());
        assertThrows(ConflictException.class, () -> service.start(f.email, other.course));
        var allocated = attempts.findById(start.attemptId()).orElseThrow().getQuestions().stream()
                .flatMap(question -> question.cards().stream()).map(DynamicPracticeAttempt.MatchingCard::vocabularyId)
                .toList();
        assertEquals(10, new HashSet<>(allocated).size());
        assertTrue(f.words.containsAll(allocated));
    }

    @Test
    void aFailedMatchingExercisePreservesPartialSrsAndRejectsForgedFullCredit() {
        var f = fixture(4, true);
        var start = service.start(f.email(), f.course());
        var question = attempts.findById(start.attemptId()).orElseThrow().getQuestions().getFirst();
        UUID exercise = question.exercise().getExerciseId();
        assertEquals(WordMatching.TYPE, start.exercises().getFirst().getType());
        assertEquals(2, start.matching().get(exercise).errorsAllowed());
        assertThrows(BadRequestException.class, () -> service.submit(f.email(), submit(start.attemptId(), true)));
        var pairs = new ArrayList<>(WordMatching.decode(question.expectedAnswer()).entrySet());
        var first = pairs.get(0);
        var second = pairs.get(1);
        var move = new WordMatching.Move(0, first.getKey(), second.getValue());
        var rejected = service.match(f.email(), start.attemptId(), exercise, move);
        assertEquals(1, rejected.progress().misses());
        assertEquals(rejected, service.match(f.email(), start.attemptId(), exercise, move));
        assertEquals(rejected, service.start(f.email(), f.course()).matching().get(exercise));
        var matched = service.match(f.email(), start.attemptId(), exercise,
                new WordMatching.Move(1, first.getKey(), first.getValue()));
        assertEquals(1, matched.errorsAllowed());
        assertEquals(0, matched.progress().misses());
        var secondMiss = service.match(f.email(), start.attemptId(), exercise,
                new WordMatching.Move(2, second.getKey(), pairs.get(2).getValue()));
        assertFalse(secondMiss.finished());
        var failed = service.match(f.email(), start.attemptId(), exercise,
                new WordMatching.Move(3, second.getKey(), pairs.get(3).getValue()));
        assertTrue(failed.finished());
        assertFalse(failed.correct());
        var request = submit(start.attemptId(), true);
        request.getResults().getFirst().setAnswer(WordMatching.encode(failed.progress().pairs()));
        var result = service.submit(f.email(), request);
        assertEquals(0, result.correctCount());
        assertEquals(2, result.earnedXp());
        for (var card : question.cards()) {
            var word = words.findById(card.vocabularyId()).orElseThrow();
            assertEquals(card.wordId().equals(first.getKey()) ? 2 : card.wordId().equals(second.getKey()) ? 0 : 1,
                    word.getSrsLevel());
        }
        assertEquals(result, service.submit(f.email(), request));
    }

    @Test
    void anImportedLessonPersistsMatchingProgressAndGradesOnlyTheRecordedPairs() {
        var f = fixture(0, false);
        UUID lessonId = tx.execute(transaction -> {
            var topic = new LessonTopic();
            topic.setName("Szópárosítás");
            topic.setCourse(em.getReference(Course.class, f.course()));
            em.persist(topic);
            var lesson = new Lesson();
            lesson.setTitle("Szavak");
            lesson.setTopic(topic);
            em.persist(lesson);
            return lesson.getLessonId();
        });
        var exercise = new ExerciseImportRequest();
        exercise.setDifficulty("EASY");
        exercise.setType(WordMatching.TYPE);
        exercise.setContent(Map.of("question", WordMatching.QUESTION, "questionLang", "hu", "answerLang", "hu"));
        exercise.setCorrectAnswer(Map.of("pairs", List.of(Map.of("word", "apple", "meaning", "alma"),
                Map.of("word", "pear", "meaning", "körte"), Map.of("word", "peach", "meaning", "barack"),
                Map.of("word", "plum", "meaning", "szilva"))));
        curriculum.importExercisesToExistingLesson(lessonId, List.of(exercise));
        var started = lessons.startAttempt(lessonId, f.email(), null, null);
        var allocated = lessonAttempts.findById(started.attemptId()).orElseThrow().getExerciseSnapshot().getFirst();
        var key = WordMatching.key(allocated.correctAnswer());
        assertNull(started.exercises().getFirst().getAnswerHash());
        assertFalse(json.writeValueAsString(started).contains("\"key\""));
        var answer = new ExerciseSubmission();
        answer.setExerciseId(allocated.exerciseId());
        answer.setAnswer(WordMatching.encode(key));
        var request = new LessonSubmitRequest();
        request.setAttemptId(started.attemptId());
        request.setAnswers(List.of(answer));
        assertThrows(BadRequestException.class, () -> evaluation.evaluateLesson(f.user(), lessonId, null, request));
        assertThrows(ForbiddenException.class,
                () -> evaluation.checkSingleExercise(allocated.exerciseId(), (String) answer.getAnswer()));
        long revision = 0;
        for (var pair : key.entrySet())
            evaluation.moveLessonPair(lessonId, started.attemptId(), allocated.exerciseId(), f.email(),
                    new WordMatching.Move(revision++, pair.getKey(), pair.getValue()));
        var resumed = lessons.startAttempt(lessonId, f.email(), null, null);
        assertEquals(started.attemptId(), resumed.attemptId());
        assertTrue(resumed.matching().get(allocated.exerciseId()).correct());
        assertEquals(1, evaluation.evaluateLesson(f.user(), lessonId, null, request).getCorrectAnswersCount());
    }

    @Test
    void noDueWordsCreateNoAttemptAndNoReward() {
        Fixture f = fixture(1, false);
        var start = service.start(f.email, f.course);
        assertNull(start.attemptId());
        assertTrue(start.exercises().isEmpty());
        assertTrue(attempts.findByUserUserId(f.user).isEmpty());
        assertEquals(10, xp(f));
        verifyNoInteractions(streak, achievements);
    }

    @Test
    void rawCorrectAnswersAreEvaluatedAndRewardedExactlyOnceAcrossRetries() {
        Fixture f = fixture(1, true);
        var start = service.start(f.email, f.course);
        var request = submit(start.attemptId(), true);
        var first = service.submit(f.email, request);
        var repeat = service.submit(f.email, request);
        assertEquals(first, repeat);
        assertEquals(12, first.earnedXp());
        assertEquals(22, xp(f));
        var word = words.findById(f.words.getFirst()).orElseThrow();
        assertEquals(2, word.getSrsLevel());
        assertEquals(NOW.plus(Duration.ofDays(3)), word.getNextPracticeAt());
        verify(streak, times(1)).updateActivity(any(), any());
        verify(achievements, times(1)).checkAndAwardAchievements(any(), eq(100));
        assertTrue(service.start(f.email, f.course).exercises().isEmpty());
    }

    @Test
    void firstCheckedWrongAnswerCannotBeChangedAfterRevealingTheSolution() {
        Fixture f = fixture(1, true);
        var start = service.start(f.email, f.course);
        var good = submit(start.attemptId(), true);
        var q = good.getResults().getFirst();
        var bad = new DynamicPracticeCheckRequest(start.attemptId(), q.getExerciseId(), "WRONG");
        var first = service.check(f.email, bad);
        assertFalse(first.correct());
        var retry = service.check(f.email,
                new DynamicPracticeCheckRequest(start.attemptId(), q.getExerciseId(), q.getAnswer()));
        assertEquals(first, retry);
        assertThrows(BadRequestException.class, () -> service.submit(f.email, good));
        assertEquals(10, xp(f));
        assertNull(attempts.findById(start.attemptId()).orElseThrow().getCompletedAt());
        assertEquals(0, service.submit(f.email, submit(start.attemptId(), false)).earnedXp());
        assertEquals(0, words.findById(f.words.getFirst()).orElseThrow().getSrsLevel());
    }

    @Test
    void checkingReturnsTheServerAcceptedAnswerWithoutAwardingXp() {
        Fixture f = fixture(1, true);
        var start = service.start(f.email, f.course);
        var q = submit(start.attemptId(), true).getResults().getFirst();
        var checked = service.check(f.email, new DynamicPracticeCheckRequest(start.attemptId(), q.getExerciseId(),
                "  " + q.getAnswer().toUpperCase(Locale.ROOT) + "  "));
        assertTrue(checked.correct());
        assertEquals(10, xp(f));
        assertNull(words.findById(f.words.getFirst()).orElseThrow().getLastPracticedAt());
        verifyNoInteractions(streak, achievements);
    }

    @Test
    void forgedForeignQuestionAndDuplicateIdsRollBackWithoutAnySrsOrXp() {
        Fixture f = fixture(2, true);
        var start = service.start(f.email, f.course);
        var request = submit(start.attemptId(), true);
        request.getResults().getLast().setExerciseId(UUID.randomUUID());
        assertThrows(BadRequestException.class, () -> service.submit(f.email, request));
        assertEquals(10, xp(f));
        for (UUID id : f.words) assertEquals(1, words.findById(id).orElseThrow().getSrsLevel());
        var duplicate = submit(start.attemptId(), true);
        duplicate.getResults().getLast().setExerciseId(duplicate.getResults().getFirst().getExerciseId());
        assertThrows(BadRequestException.class, () -> service.submit(f.email, duplicate));
        verifyNoInteractions(streak, achievements);
    }

    @Test
    void foreignUserAndCourseSwitchCannotUseTheAttempt() {
        Fixture f = fixture(1, true), other = fixture(1, true);
        var start = service.start(f.email, f.course);
        var request = submit(start.attemptId(), true);
        assertThrows(ForbiddenException.class, () -> service.submit(other.email, request));
        tx.executeWithoutResult(s -> users.changeCourseSelection(f.user, other.course, 0, UUID.randomUUID()));
        assertThrows(ConflictException.class, () -> service.submit(f.email, request));
        assertEquals(10, xp(f));
        assertNull(attempts.findById(start.attemptId()).orElseThrow().getCompletedAt());
    }

    @Test
    void aWordPracticedElsewhereCannotEarnDuplicateXpOrThePerfectBonus() {
        Fixture f = fixture(1, true);
        var start = service.start(f.email, f.course);
        tx.executeWithoutResult(status -> {
            var reviewed = words.findById(f.words.getFirst()).orElseThrow();
            reviewed.setSrsLevel(1);
            reviewed.setLastPracticedAt(NOW);
            reviewed.setNextPracticeAt(NOW.plusSeconds(86_400));
        });
        var before = words.findById(f.words.getFirst()).orElseThrow().getNextPracticeAt();
        clearInvocations(achievements);
        assertEquals(0, service.submit(f.email, submit(start.attemptId(), true)).earnedXp());
        assertEquals(10, xp(f));
        assertEquals(before, words.findById(f.words.getFirst()).orElseThrow().getNextPracticeAt());
        verifyNoInteractions(streak);
        verify(achievements, never()).checkAndAwardAchievements(any(), anyInt());
    }

    @Test
    void concurrentStartsShareOnePendingAllocation() throws Exception {
        Fixture f = fixture(1, true);
        var pool = Executors.newFixedThreadPool(2);
        var go = new CountDownLatch(1);
        try {
            Callable<UUID> job = () -> {
                go.await();
                return service.start(f.email, f.course).attemptId();
            };
            var a = pool.submit(job);
            var b = pool.submit(job);
            go.countDown();
            assertEquals(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
            assertEquals(1, attempts.findByUserUserId(f.user).size());
        } finally {
            go.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentSubmissionsHaveOneRewardAndOneSrsTransition() throws Exception {
        Fixture f = fixture(1, true);
        var start = service.start(f.email, f.course);
        var request = submit(start.attemptId(), true);
        var pool = Executors.newFixedThreadPool(2);
        var go = new CountDownLatch(1);
        try {
            Callable<com.languageapp.backend.dto.response.DynamicPracticeResult> job = () -> {
                go.await();
                return service.submit(f.email, request);
            };
            var a = pool.submit(job);
            var b = pool.submit(job);
            go.countDown();
            assertEquals(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
        } finally {
            go.countDown();
            pool.shutdownNow();
        }
        assertEquals(22, xp(f));
        assertEquals(2, words.findById(f.words.getFirst()).orElseThrow().getSrsLevel());
        verify(streak, times(1)).updateActivity(any(), any());
    }

    @Test
    void rollbackDoesNotLeaveARewardOrConsumedAttempt() {
        Fixture f = fixture(1, true);
        var start = service.start(f.email, f.course);
        tx.executeWithoutResult(s -> {
            service.submit(f.email, submit(start.attemptId(), true));
            s.setRollbackOnly();
        });
        assertEquals(10, xp(f));
        assertNull(attempts.findById(start.attemptId()).orElseThrow().getResult());
        assertEquals(12, service.submit(f.email, submit(start.attemptId(), true)).earnedXp());
    }

    @Test
    void accountExportIncludesRawPracticeDataAndDeletionRemovesIt() {
        Fixture f = fixture(1, true);
        var start = service.start(f.email, f.course);
        var q = submit(start.attemptId(), true).getResults().getFirst();
        service.check(f.email, new DynamicPracticeCheckRequest(start.attemptId(), q.getExerciseId(), "WRONG"));
        var data = profiles.exportUserData(f.email);
        assertEquals(1, ((List<?>) data.get("dynamicPracticeAttempts")).size());
        assertFalse(json.writeValueAsString(data.get("dynamicPracticeAttempts")).contains("expectedAnswer"));
        profiles.deleteAndAnonymizeMyAccount(f.email, "Practice-password", true);
        assertTrue(attempts.findByUserUserId(f.user).isEmpty());
        assertFalse(attempts.existsById(start.attemptId()));
    }

    @Test
    void postedCorrectFlagDoesNotOverrideTheWrongRawAnswer() throws Exception {
        Fixture f = fixture(1, true);
        var start = service.start(f.email, f.course);
        var sid = sessions.createSession(f.user);
        String token = jwt.generateSessionToken(
                org.springframework.security.core.userdetails.User.withUsername(f.email).password("unused")
                        .roles("STUDENT").build(), sid.id());
        String body = "{\"attemptId\":\"" + start.attemptId() + "\",\"results\":[{\"exerciseId\":\"" +
                start.exercises().getFirst().getExerciseId() + "\",\"answer\":\"WRONG\",\"isCorrect\":true}]}";
        MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build().perform(
                        post("/api/vocabulary/practice/submit").header("Authorization", "Bearer " + token)
                                .contentType("application/json").content(body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.earnedXp").value(0));
        assertEquals(10, xp(f));
    }

    @Test
    void aPersistedAchievementResponseRetainsItsWireShapeOnRetry() {
        Fixture f = fixture(1, true);
        var started = service.start(f.email, f.course);
        var award = new com.languageapp.backend.dto.response.AchievementFeedback(UUID.randomUUID(), "Award",
                "Description", null, "2026-10-28T10:00:00Z");
        when(achievements.checkAndAwardAchievements(any(), anyInt())).thenReturn(List.of(award));
        var first = service.submit(f.email, submit(started.attemptId(), true));
        var retry = service.submit(f.email, submit(started.attemptId(), true));
        assertEquals(json.readTree(json.writeValueAsString(first)), json.readTree(json.writeValueAsString(retry)));
        assertEquals(22, xp(f));
        verify(achievements, times(1)).checkAndAwardAchievements(any(), anyInt());
    }

    @Test
    void aDeletedDictionaryEntryCannotBeRewardedFromAnOlderAllocation() {
        Fixture f = fixture(1, true);
        var start = service.start(f.email, f.course);
        var request = submit(start.attemptId(), true);
        tx.executeWithoutResult(s -> words.deleteById(f.words.getFirst()));
        assertEquals(0, service.submit(f.email, request).earnedXp());
        assertEquals(10, xp(f));
        verifyNoInteractions(streak, achievements);
    }

    @Test
    void anotherTabCanReadFrozenFeedbackAfterCompletionWithoutAnotherReward() {
        Fixture f = fixture(1, true);
        var start = service.start(f.email, f.course);
        var request = submit(start.attemptId(), true);
        var summary = service.submit(f.email, request);
        var answer = request.getResults().getFirst();
        var frozen = service.check(f.email,
                new DynamicPracticeCheckRequest(start.attemptId(), answer.getExerciseId(), "WRONG"));
        assertEquals(answer.getAnswer(), frozen.answer());
        assertTrue(frozen.correct());
        assertEquals(json.readTree(json.writeValueAsString(summary)),
                json.readTree(json.writeValueAsString(service.submit(f.email, request))));
        assertEquals(22, xp(f));
        verify(streak, times(1)).updateActivity(any(), any());
    }
}
