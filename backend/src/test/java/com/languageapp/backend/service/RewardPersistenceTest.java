package com.languageapp.backend.service;

import com.languageapp.backend.config.DataSeeder;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.enums.DifficultyLevel;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.exception.ForbiddenException;
import com.languageapp.backend.repository.LessonRepository;
import com.languageapp.backend.repository.ProgressRepository;
import com.languageapp.backend.repository.UserRepository;
import com.languageapp.backend.scheduler.AssignmentExpiryScheduler;
import com.languageapp.backend.scheduler.ChallengeScheduler;
import com.languageapp.backend.security.JwtService;
import com.languageapp.backend.security.RefreshTokenService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.languageapp.backend.service.RewardCatalog.*;
import static com.languageapp.backend.service.RewardShop.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named="REWARD_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_reward_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties = {"spring.datasource.url=${REWARD_TEST_DATABASE_URL}",
        "spring.jpa.hibernate.ddl-auto=validate", "spring.jpa.show-sql=false",
        "jwt.secret=U2VjdXJpdHkgZm91bmRhdGlvbnMgdGVzdCBvbmx5IHNpZ25pbmcga2V5IG5vdCBmb3IgZGVwbG95bWVudCE="})
class RewardPersistenceTest {
    private static final UUID FRAME = UUID.fromString("16000000-0000-4000-8000-000000000001");
    private static final UUID BACKGROUND = UUID.fromString("16000000-0000-4000-8000-000000000004");
    private static final UUID BIOGRAPHY = UUID.fromString("16000000-0000-4000-8000-000000000009");
    @Autowired
    EntityManager em;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    PlatformTransactionManager transactions;
    @Autowired
    UserRepository users;
    @Autowired
    LessonRepository lessons;
    @Autowired
    ProgressRepository progress;
    @Autowired
    LearningRewards learning;
    @Autowired
    AchievementService achievementService;
    @Autowired
    RewardLedger ledger;
    @Autowired
    RewardShop shop;
    @Autowired
    AuditReadService auditRead;
    @Autowired
    RewardCatalogAdmin admin;
    @Autowired
    OtherProfileService profiles;
    @Autowired
    WebApplicationContext context;
    @Autowired
    RefreshTokenService sessions;
    @Autowired
    JwtService jwt;
    @MockitoBean
    DataSeeder seeder;
    @MockitoBean
    EmailService mail;
    @MockitoBean
    SseService sse;
    @MockitoBean
    ImageStorageService images;
    @MockitoBean
    AssignmentExpiryScheduler expiry;
    @MockitoBean
    ChallengeScheduler scheduler;
    private TransactionTemplate tx;
    private Instant now;

    @BeforeEach
    void setup() {
        tx = new TransactionTemplate(transactions);
        now = jdbc.queryForObject("select activated_at from reward_economy", OffsetDateTime.class)
                .toInstant().plus(2, ChronoUnit.DAYS);
    }

    @Test
    void sharedDailyRepeatAndMilestonesUseBudapestCalendarDays() {
        var f = fixture(1);
        var budapest = ZoneId.of("Europe/Budapest");
        Instant second = now.atZone(budapest).toLocalDate().plusDays(1).atStartOfDay(budapest).toInstant();
        Instant first = second.minusSeconds(1);
        assertEquals(LocalDate.of(2027, 3, 27), LearningRewards.day(Instant.parse("2027-03-27T22:59:59Z")));
        assertEquals(LocalDate.of(2027, 3, 28), LearningRewards.day(Instant.parse("2027-03-27T23:00:00Z")));
        assertEquals(LocalDate.of(2027, 3, 29), LearningRewards.day(Instant.parse("2027-03-28T22:00:00Z")));
        assertEquals(LocalDate.of(2027, 10, 31), LearningRewards.day(Instant.parse("2027-10-31T22:59:59Z")));
        assertEquals(LocalDate.of(2027, 11, 1), LearningRewards.day(Instant.parse("2027-10-31T23:00:00Z")));
        var cards = cards(f, Map.of("alma", "apple", "körte", "pear", "szilva", "plum"), 1);
        review(f, first, Set.of(cards.get("apple"), cards.get("pear")));
        assertEquals(0, balance(f));
        review(f, first, Set.of(cards.get("apple"), cards.get("plum")));
        assertEquals(10, balance(f));
        independent(f, 0, first);
        independent(f, 0, first);
        assertEquals(55, balance(f)); // 10 daily + 5 lesson + 40 course.
        for (int i = 0; i < 30; i++) independent(f, 0, second.atZone(budapest).plusDays(i).toInstant());
        assertEquals(435, balance(f)); // Includes the one-time 7- and 30-day rewards.
        independent(f, 0, second.plus(40, ChronoUnit.DAYS));
        assertEquals(445, balance(f));
    }

    @Test
    void masteryUsesChallengeLevelsButCourseRequiresIndependentPasses() {
        var f = fixture(2);
        setMastery(f, 0);
        assertEquals(0, balance(f)); // Existing challenge progress alone posts nothing.
        independent(f, 0, now);
        assertEquals(25, balance(f));
        independent(f, 0, now);
        assertEquals(25, balance(f));
        independent(f, 1, now);
        assertEquals(70, balance(f));
    }

    @Test
    void historicalMasteryAndLessonsDoNotPayButNewMilestonesCan() {
        var f = fixture(10);
        setMastery(f, 0);
        jdbc.update("insert into reward_previous_mastery values (?, ?)", f.userId(), f.lessons().getFirst());
        for (var lesson : f.lessons().subList(0, 9)) {
            jdbc.update("insert into reward_independent_lessons values (?, ?)", f.userId(), lesson);
        }
        independent(f, 0, now);
        assertEquals(10, balance(f));
        independent(f, 9, now);
        assertEquals(75, balance(f));
        independent(f, 9, now);
        assertEquals(75, balance(f));
    }

    @Test
    void vocabularyIdentityPersistsAcrossDuplicateReviewsAndRecreatedCards() {
        var f = fixture(1);
        var words = cards(f, Map.of("alma", "apple", "körte", "pear", "szilva", "plum", "dinnye", "melon"), 6);
        for (int i = 0; i < 24; i++) {
            jdbc.update("insert into reward_mastered_words values (?, 'en', ?)", f.userId(), "prior-" + i);
        }
        var apple = words.get("apple");
        review(f, now, Set.of(apple));
        assertEquals(25, balance(f));
        jdbc.update("delete from student_vocabulary where vocabulary_id = ?", apple);
        UUID recreated = card(f, "apple", "alma", false, 6);
        review(f, now.plus(1, ChronoUnit.DAYS), Set.of(recreated, words.get("pear"), words.get("plum")));
        assertEquals(25, balance(f)); // The recreated apple is still gated by the original due date.
        UUID unrelated = card(f, "unrelated", "ismeretlen", false, 6);
        UUID personal = card(f, "melon", "saját", true, 6);
        review(f, now.plus(1, ChronoUnit.DAYS), Set.of(unrelated, personal));
        assertEquals(25, balance(f));
        assertEquals(27L,
                jdbc.queryForObject("select count(*) from reward_mastered_words where user_id = ?", Long.class,
                        f.userId()));
    }

    @Test
    void concurrentPurchasesCannotDoubleSpendAndRollbackLeavesNoPartialPurchase() throws Exception {
        var f = fixture(1);
        grant(f, 50);
        var launch = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var frame = pool.submit(() -> {
                launch.await(10, TimeUnit.SECONDS);
                return shop.purchase(f.email(), FRAME, new Purchase(BigDecimal.valueOf(30)));
            });
            var background = pool.submit(() -> {
                launch.await(10, TimeUnit.SECONDS);
                return shop.purchase(f.email(), BACKGROUND, new Purchase(BigDecimal.valueOf(35)));
            });
            assertEquals(Set.of(PurchaseStatus.PURCHASED, PurchaseStatus.INSUFFICIENT_BALANCE),
                    Set.of(frame.get(15, TimeUnit.SECONDS).status(), background.get(15, TimeUnit.SECONDS).status()));
        }
        var owned = shop.shop(f.email()).items().stream().filter(ShopItem::owned).map(ShopItem::item).findFirst()
                .orElseThrow();
        var before = balance(f);
        assertEquals(PurchaseStatus.ALREADY_OWNED,
                shop.purchase(f.email(), owned.id(), new Purchase(BigDecimal.valueOf(owned.price()))).status());
        assertEquals(before, balance(f));
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(status -> {
            grant(f, 100);
            assertEquals(PurchaseStatus.PURCHASED,
                    shop.purchase(f.email(), BIOGRAPHY, new Purchase(BigDecimal.valueOf(60))).status());
            throw new IllegalStateException("Rollback test");
        }));
        assertEquals(before, balance(f));
        assertNull(shop.shop(f.email()).biography());
    }

    @Test
    void adminEditsAuditStalePriceAndSuspendedOwnership() {
        var f = fixture(1);
        var operator = fixture(1, Role.ADMIN);
        grant(f, 100);
        var visual = new Appearance("#112233", "#ffeedd", Pattern.STARS);
        var details = new RewardCatalogAdmin.Details(Kind.FRAME, "Csillagok", "Részletek", BigDecimal.valueOf(40),
                visual, 0);
        assertThrows(ForbiddenException.class, () -> admin.create(f.email(), details));
        var created = admin.create(operator.email(), details);
        var invalid = new RewardCatalogAdmin.Details(Kind.FRAME, "Hiba", "", BigDecimal.valueOf(40),
                new Appearance("url(invalid)", "#ffeedd", Pattern.STARS), 0);
        assertThrows(BadRequestException.class, () -> admin.create(operator.email(), invalid));
        var updated = admin.update(operator.email(), created.id(),
                new RewardCatalogAdmin.Details(Kind.FRAME, "Új név", "Részletek", BigDecimal.valueOf(45), visual,
                        created.revision()));
        assertEquals(PurchaseStatus.PRICE_CHANGED,
                shop.purchase(f.email(), created.id(), new Purchase(BigDecimal.valueOf(40))).status());
        assertEquals(100, balance(f));
        assertEquals(PurchaseStatus.PURCHASED,
                shop.purchase(f.email(), created.id(), new Purchase(BigDecimal.valueOf(45))).status());
        var suspended = admin.availability(operator.email(), created.id(),
                new RewardCatalogAdmin.Availability(false, updated.revision()));
        assertEquals(PurchaseStatus.UNAVAILABLE,
                shop.purchase(operator.email(), created.id(), new Purchase(BigDecimal.valueOf(45))).status());
        shop.equip(f.email(), new Equipment(Kind.FRAME, created.id()));
        assertEquals(visual, shop.frames(operator.email(), Set.of(f.userId())).get(f.userId()));
        var restored = admin.availability(operator.email(), created.id(),
                new RewardCatalogAdmin.Availability(true, suspended.revision()));
        assertEquals(created.id(), restored.id());
        assertEquals(
                List.of("REWARD_ITEM_CREATED", "REWARD_ITEM_UPDATED", "REWARD_ITEM_SUSPENDED", "REWARD_ITEM_RESTORED"),
                jdbc.queryForList(
                        "select action from audit_events where actor_id = ? and object_id = ? order by event_number",
                        String.class, operator.userId(), created.id()));
        assertEquals(4,
                auditRead.events(Map.of("objectType", "reward_", "objectId", created.id().toString())).items().size());
        assertEquals(1,
                auditRead.events(Map.of("action", "_suspended", "objectId", created.id().toString())).items().size());
        assertEquals(4, jdbc.queryForObject("select count(*) from admin_logs where details like ?", Integer.class,
                "%" + created.id() + "%"));
        assertEquals("40→45", jdbc.queryForObject("""
                select (before_state->>'price') || '→' || (after_state->>'price')
                from audit_events where object_id = ? and action = 'REWARD_ITEM_UPDATED'
                """, String.class, created.id()));
    }

    @Test
    void biographyIsOwnerOnlyUntilAuthorizedVisibilityAndUsesPlainText() {
        var f = fixture(1);
        var viewer = fixture(1);
        var text = "<script>alert(1)</script> https://example.test";
        assertThrows(ForbiddenException.class,
                () -> shop.updateBiography(f.email(), new Biography("Hello", Visibility.PROFILE)));
        assertThrows(ForbiddenException.class, () -> shop.equip(f.email(), new Equipment(Kind.FRAME, FRAME)));
        grant(f, 100);
        shop.purchase(f.email(), BIOGRAPHY, new Purchase(BigDecimal.valueOf(60)));
        assertEquals(Visibility.HIDDEN, shop.shop(f.email()).biography().visibility());
        assertThrows(BadRequestException.class,
                () -> shop.updateBiography(f.email(), new Biography("x".repeat(161), Visibility.PROFILE)));
        shop.updateBiography(f.email(), new Biography(text, Visibility.HIDDEN));
        assertEquals(text, shop.ownPresentation(f.email()).biographySettings().text());
        assertNull(profiles.profile(viewer.email(), f.userId()).cosmetics().biography());
        shop.updateBiography(f.email(), new Biography(text, Visibility.FRIENDS));
        assertNull(profiles.profile(viewer.email(), f.userId()).cosmetics().biography());
        assertEquals(text, shop.presentation(f.userId(), false, true).biography());
        shop.updateBiography(f.email(), new Biography(text, Visibility.PROFILE));
        assertEquals(text, profiles.profile(viewer.email(), f.userId()).cosmetics().biography());
        assertEquals(0, shop.shop(viewer.email()).balance());
    }

    @Test
    void httpRejectsUnauthorizedAccessAndFractionalPrices() throws Exception {
        var f = fixture(1);
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var session = sessions.createSession(f.userId());
        var principal = org.springframework.security.core.userdetails.User.withUsername(f.email())
                .password("unused").roles("STUDENT").build();
        String authorization = "Bearer " + jwt.generateSessionToken(principal, session.id());
        mvc.perform(get("/api/rewards/shop")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/reward-catalog").header("Authorization", authorization))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/rewards/shop/" + FRAME + "/purchase").header("Authorization", authorization)
                .contentType("application/json").content("{\"price\":30.5}")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/rewards/shop").header("Authorization", authorization))
                .andExpect(status().isOk()).andExpect(jsonPath("$.balance").value(0));
    }

    @Test
    void newlyEarnedAchievementsCreditOnceAndHistoricalAwardsRemainZero() {
        var f = fixture(1);
        var achievementIds = tx.execute(status -> {
            var historical = new Achievement();
            historical.setName("Korábbi kitüntetés");
            historical.setCriteria(Map.of("type", "PERFECT_SCORE"));
            em.persist(historical);
            var previousAward = new UserAchievement();
            previousAward.setUser(em.getReference(User.class, f.userId()));
            previousAward.setAchievement(historical);
            previousAward.setAchievedAt(Instant.parse("2024-01-01T00:00:00Z"));
            previousAward.setFeedbackEnabled(true);
            em.persist(previousAward);
            var fresh = new Achievement();
            fresh.setName("Friss kitüntetés");
            fresh.setCriteria(Map.of("type", "PERFECT_SCORE"));
            em.persist(fresh);
            return List.of(historical.getAchievementId(), fresh.getAchievementId());
        });
        assertEquals(0, balance(f));
        var user = users.findById(f.userId()).orElseThrow();
        var awards = achievementService.checkAndAwardAchievements(user, 100);
        assertEquals(1, awards.size());
        assertEquals(10, awards.getFirst().rewardPoints());
        assertTrue(achievementService.checkAndAwardAchievements(user, 100).isEmpty());
        assertEquals(10, balance(f));
        assertEquals(Map.of(achievementIds.getLast(), 10), ledger.achievementCredits(f.userId()));
        assertEquals(List.of(0, 10), achievementService.getPendingFeedback(f.userId()).stream()
                .map(award -> award.rewardPoints()).toList());
    }

    private void grant(Fixture f, int amount) {
        tx.executeWithoutResult(status -> {
            ledger.initialize(f.userId());
            ledger.record(f.userId(), "TEST", UUID.randomUUID().toString(), amount, now);
        });
    }

    private long balance(Fixture f) {
        return shop.shop(f.email()).balance();
    }

    private void independent(Fixture f, int index, Instant at) {
        tx.executeWithoutResult(status -> {
            var user = users.findForLearningUpdate(f.userId()).orElseThrow();
            var lesson = lessons.findById(f.lessons().get(index)).orElseThrow();
            learning.lesson(user, lesson, progress.findByUserUserId(f.userId()), at);
        });
    }

    private void review(Fixture f, Instant at, Set<UUID> cards) {
        tx.executeWithoutResult(status -> {
            users.findForLearningUpdate(f.userId()).orElseThrow();
            learning.reviews(f.userId(), cards, at);
        });
    }

    private Map<String, UUID> cards(Fixture f, Map<String, String> terms, int level) {
        tx.executeWithoutResult(status -> {
            var exercise = new Exercise();
            exercise.setLesson(em.getReference(Lesson.class, f.lessons().getFirst()));
            exercise.setDifficulty("EASY");
            exercise.setType("WORD_MATCHING");
            exercise.setCorrectAnswer(Map.of("pairs", terms.entrySet().stream()
                    .map(e -> Map.of("word", e.getValue(), "meaning", e.getKey())).toList()));
            em.persist(exercise);
        });
        var cards = new java.util.HashMap<String, UUID>();
        terms.entrySet().stream().filter(entry -> level != 6 || !entry.getValue().equals("melon"))
                .forEach(entry -> cards.put(entry.getValue(), card(f, entry.getValue(), entry.getKey(), false, level)));
        return cards;
    }

    private UUID card(Fixture f, String word, String meaning, boolean personal, int level) {
        return tx.execute(status -> {
            var card = new StudentVocabulary();
            card.setCourse(em.getReference(Course.class, f.courseId()));
            card.setUser(em.getReference(User.class, f.userId()));
            card.setWord(word);
            card.setTranslation(meaning);
            card.setPersonalMeaning(personal);
            card.setSrsLevel(level);
            card.setNextPracticeAt(now.plus(5, ChronoUnit.DAYS));
            em.persist(card);
            return card.getVocabularyId();
        });
    }

    private void setMastery(Fixture f, int index) {
        tx.executeWithoutResult(status -> {
            var lesson = em.getReference(Lesson.class, f.lessons().get(index));
            var exercise = new Exercise();
            exercise.setLesson(lesson);
            exercise.setDifficulty("MEDIUM");
            exercise.setType("TRANSLATION");
            em.persist(exercise);
            for (var difficulty : List.of("EASY", "MEDIUM")) {
                var pass = new Progress();
                pass.setLesson(lesson);
                pass.setUser(em.getReference(User.class, f.userId()));
                pass.setCompletedDifficulty(difficulty);
                pass.setIsCompleted(true);
                em.persist(pass);
            }
        });
    }

    private Fixture fixture(int count) {
        return fixture(count, Role.STUDENT);
    }

    private Fixture fixture(int count, Role role) {
        return tx.execute(status -> {
            var course = new Course();
            course.setLanguageCode("en");
            course.setLanguageName("Reward tests");
            em.persist(course);
            var key = UUID.randomUUID().toString();
            var user = new User();
            user.setEmail(key + "@example.test");
            user.setName(key);
            user.setUserTag("1234");
            user.setFriendCode(key.substring(0, 8));
            user.setVerified(true);
            user.setRole(role);
            user.setActiveCourse(course);
            user.setPreferredDifficulty(DifficultyLevel.MEDIUM);
            em.persist(user);
            var topic = new LessonTopic();
            topic.setCourse(course);
            topic.setName("Reward tests");
            em.persist(topic);
            var ids = new java.util.ArrayList<UUID>();
            for (int i = 0; i < count; i++) {
                var lesson = new Lesson();
                lesson.setTitle("Lesson " + i);
                lesson.setLanguage("en");
                lesson.setOrderIndex(i);
                lesson.setTopic(topic);
                em.persist(lesson);
                ids.add(lesson.getLessonId());
                var exercise = new Exercise();
                exercise.setLesson(lesson);
                exercise.setType("TRANSLATION");
                exercise.setDifficulty("EASY");
                em.persist(exercise);
            }
            return new Fixture(user.getUserId(), user.getEmail(), course.getCourseId(), ids);
        });
    }

    private record Fixture(UUID userId, String email, UUID courseId, List<UUID> lessons) {
    }
}
