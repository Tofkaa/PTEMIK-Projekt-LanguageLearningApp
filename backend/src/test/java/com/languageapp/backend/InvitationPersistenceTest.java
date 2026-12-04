package com.languageapp.backend;

import com.languageapp.backend.config.DataSeeder;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.enums.*;
import com.languageapp.backend.exception.*;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.scheduler.AssignmentExpiryScheduler;
import com.languageapp.backend.security.JwtService;
import com.languageapp.backend.service.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Never creates a schema in the application's database. Opt-in disposable database only.
 */
@EnabledIfEnvironmentVariable(named="INVITATION_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_invitation_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties = {"spring.datasource.url=${INVITATION_TEST_DATABASE_URL}", "spring.jpa.hibernate" +
        ".ddl-auto=validate", "spring.jpa.show-sql=false"})
class InvitationPersistenceTest {
    @Autowired
    InvitationService invitations;
    @Autowired
    org.springframework.jdbc.core.JdbcTemplate quotaJdbc;
    @Autowired
    FriendshipService friendships;
    @Autowired
    OtherProfileService profiles;
    @Autowired
    ClassroomService classroomService;
    @Autowired
    UserRepository users;
    @Autowired
    ClassroomRepository classrooms;
    @Autowired
    ClassroomMemberRepository memberships;
    @Autowired
    FriendshipRepository connections;
    @Autowired
    InvitationLinkRepository links;
    @Autowired
    JwtService jwt;
    @Autowired
    com.languageapp.backend.security.RefreshTokenService refresh;
    @Autowired
    EntityManager em;
    @Autowired
    PlatformTransactionManager manager;
    @Autowired
    WebApplicationContext context;
    @MockitoBean
    DataSeeder seeder;
    @MockitoBean
    EmailService email;
    @MockitoBean
    SseService sse;
    @MockitoBean
    AssignmentExpiryScheduler expiry;
    TransactionTemplate tx;
    MockMvc mvc;

    record Fixture(User teacher, User student, User other, UUID classroomId) {
    }

    @BeforeEach
    void setup() {
        tx = new TransactionTemplate(manager);
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    User user(String key, Role role, Course course) {
        User user = new User();
        user.setEmail(key + "@example.test");
        user.setName(key);
        user.setUserTag("1234");
        user.setFriendCode(UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        user.setRole(role);
        user.setActiveCourse(course);
        user.setVerified(true);
        em.persist(user);
        return user;
    }

    Fixture fixture() {
        return tx.execute(status -> {
            String key = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
            Course course = new Course();
            course.setLanguageCode(key);
            course.setLanguageName("Test");
            em.persist(course);
            User teacher = user("teacher" + key, Role.TEACHER, course), student = user("student" + key, Role.STUDENT,
                    course), other = user("other" + key, Role.STUDENT, course);
            Classroom classroom = new Classroom();
            classroom.setName("Invitation test");
            classroom.setTeacher(teacher);
            classroom.setCourse(course);
            classroom.setInviteCode(key.toUpperCase());
            em.persist(classroom);
            em.flush();
            return new Fixture(teacher, student, other, classroom.getClassroomId());
        });
    }

    String auth(User user) {
        var session = refresh.createSession(user.getUserId());
        return "Bearer " + jwt.generateSessionToken(
                org.springframework.security.core.userdetails.User.withUsername(user.getEmail())
                        .password("test-only").authorities("ROLE_" + user.getRole().name()).build(), session.id());
    }

    String body(String kind, String token) {
        return "{\"kind\":\"" + kind + "\",\"token\":\"" + token + "\"}";
    }

    <T> List<T> parallel(Callable<T> a, Callable<T> b) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch gate = new CountDownLatch(1);
        try {
            Future<T> x = pool.submit(() -> {
                gate.await();
                return a.call();
            });
            Future<T> y = pool.submit(() -> {
                gate.await();
                return b.call();
            });
            gate.countDown();
            return List.of(x.get(20, TimeUnit.SECONDS), y.get(20, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void previewIsReadOnlyAndRepeatedClassroomConfirmationCreatesOnePendingMembership() {
        Fixture f = fixture();
        String token = invitations.manage(f.teacher.getEmail(), "classroom", f.classroomId, "current").token();
        assertEquals("READY", invitations.preview(f.student.getEmail(), "classroom", token).state());
        assertFalse(memberships.existsByClassroom_ClassroomIdAndUser_UserId(f.classroomId, f.student.getUserId()));
        assertEquals("PENDING", invitations.confirm(f.student.getEmail(), "classroom", token).state());
        assertEquals("PENDING", invitations.confirm(f.student.getEmail(), "classroom", token).state());
        assertEquals(1,
                memberships.findAllByClassroom_ClassroomIdAndStatus(f.classroomId, MembershipStatus.PENDING).size());
    }

    @Test
    void profileVisibilityFollowsViewerAndClassroomOwnership() throws Exception {
        Fixture f = fixture();
        UUID target = f.other.getUserId();
        String ownerAuth = auth(f.other);
        mvc.perform(put("/api/users/me/profile-visibility").header("Authorization", ownerAuth)
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"hideUserTag":true,"hideFriendCode":true}
                        """)).andExpect(status().isNoContent());
        mvc.perform(get("/api/users/me").header("Authorization", ownerAuth))
                .andExpect(jsonPath("$.userTag").value(f.other.getUserTag()))
                .andExpect(jsonPath("$.friendCode").value(f.other.getFriendCode()))
                .andExpect(jsonPath("$.hideUserTag").value(true))
                .andExpect(jsonPath("$.hideFriendCode").value(true));

        String profile = "/api/users/" + target + "/profile";
        mvc.perform(get(profile)).andExpect(status().isUnauthorized());
        mvc.perform(get(profile).header("Authorization", auth(f.student)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.person.userTag").doesNotExist())
                .andExpect(jsonPath("$.friendCode").doesNotExist())
                .andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.registeredEmail").doesNotExist())
                .andExpect(jsonPath("$.recentResults").doesNotExist())
                .andExpect(jsonPath("$.mutualFriends").doesNotExist())
                .andExpect(jsonPath("$.viewerStats").doesNotExist());
        assertNull(profiles.profile(f.teacher.getEmail(), target).person().userTag());
        tx.executeWithoutResult(status -> {
            Classroom room = em.getReference(Classroom.class, f.classroomId);
            for (User student : List.of(f.student, f.other)) {
                ClassroomMember member = new ClassroomMember();
                member.setClassroom(room);
                member.setUser(em.getReference(User.class, student.getUserId()));
                member.setStatus(MembershipStatus.ACCEPTED);
                em.persist(member);
            }
        });
        assertEquals(1, profiles.profile(f.student.getEmail(), target).commonClassrooms().size());
        assertEquals(f.other.getUserTag(),
                classroomService.getClassroomMembers(f.classroomId, MembershipStatus.ACCEPTED, f.teacher.getEmail())
                        .stream().filter(member -> target.equals(member.getUserId())).findFirst().orElseThrow()
                        .getUserTag());
        assertNull(classroomService.getClassroomMembers(f.classroomId, MembershipStatus.ACCEPTED, f.student.getEmail())
                .stream().filter(member -> target.equals(member.getUserId())).findFirst().orElseThrow().getUserTag());
        String token = invitations.manage(f.other.getEmail(), "friend", null, "current").token();
        assertEquals(f.other.getName(), invitations.preview(f.student.getEmail(), "friend", token).title());
        User admin = tx.execute(
                status -> user("admin" + target, Role.ADMIN, em.find(User.class, target).getActiveCourse()));
        var adminProfile = profiles.profile(admin.getEmail(), target);
        assertEquals(f.other.getUserTag(), adminProfile.person().userTag());
        assertEquals(f.other.getFriendCode(), adminProfile.friendCode());
        mvc.perform(get(profile).header("Authorization", auth(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.registeredEmail").value(f.other.getEmail()));
    }

    @Test
    void classroomModerationOnlyChangesPendingMemberships() {
        Fixture f = fixture();
        var room = classrooms.findById(f.classroomId()).orElseThrow();
        UUID studentId = f.student().getUserId();
        String teacher = f.teacher().getEmail();
        classroomService.joinClassroom(room.getInviteCode(), f.student().getEmail());
        classroomService.moderateJoinRequest(f.classroomId(), studentId, teacher, true);

        assertThrows(ConflictException.class,
                () -> classroomService.moderateJoinRequest(f.classroomId(), studentId, teacher, false));
        assertEquals(MembershipStatus.ACCEPTED, memberships
                .findByClassroom_ClassroomIdAndUser_UserId(f.classroomId(), studentId).orElseThrow().getStatus());
        classroomService.kickStudent(f.classroomId(), studentId, teacher);
        assertFalse(memberships.existsByClassroom_ClassroomIdAndUser_UserId(f.classroomId(), studentId));
    }

    @Test
    void concurrentFriendshipModerationAcceptsOnlyOnce() throws Exception {
        Fixture f = fixture();
        UUID sender = f.student().getUserId(), receiver = f.other().getUserId();
        friendships.requestFromProfile(f.student().getEmail(), receiver);
        UUID request = connections.findConnectionsBetween(sender, receiver).getFirst().getFriendshipId();
        var ready = new CyclicBarrier(2);
        Callable<Boolean> approve = () -> {
            ready.await(5, TimeUnit.SECONDS);
            try {
                friendships.acceptRequest(request, receiver);
                return true;
            } catch (BadRequestException alreadyProcessed) {
                return false;
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(approve);
            var second = pool.submit(approve);
            assertNotEquals(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
        }
        assertEquals(FriendshipStatus.ACCEPTED, connections.findById(request).orElseThrow().getStatus());
    }

    @Test
    void profileRequestAndProgressRequireAcceptedFriendship() throws Exception {
        Fixture f = fixture();
        UUID viewer = f.student.getUserId(), target = f.other.getUserId();
        profiles.updateVisibility(f.other.getEmail(), true, true);
        String viewerAuth = auth(f.student);
        String comparison = "/api/users/" + target + "/profile/comparison";
        mvc.perform(get(comparison).header("Authorization", viewerAuth)).andExpect(status().isForbidden());
        mvc.perform(post("/api/friendships/request/" + target).header("Authorization", viewerAuth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("CREATED"));
        assertEquals(FriendshipService.RequestState.INCOMING_PENDING,
                friendships.requestFromProfile(f.other.getEmail(), viewer));
        var rows = connections.findConnectionsBetween(viewer, target);
        assertEquals(1, rows.size());
        UUID request = rows.getFirst().getFriendshipId();
        assertEquals(request, profiles.profile(f.other.getEmail(), viewer).relationship().incomingRequestId());
        mvc.perform(get(comparison).header("Authorization", viewerAuth)).andExpect(status().isForbidden());
        friendships.acceptRequest(request, target);
        for (User student : List.of(f.student, f.other)) {
            friendships.requestFromProfile(student.getEmail(), f.teacher.getUserId());
            UUID mutual = connections.findConnectionsBetween(student.getUserId(), f.teacher.getUserId()).getFirst()
                    .getFriendshipId();
            friendships.acceptRequest(mutual, f.teacher.getUserId());
        }
        assertEquals(List.of(f.teacher.getUserId()), profiles.profile(f.student.getEmail(), target).mutualFriends()
                .stream().map(person -> person.userId()).toList());
        tx.executeWithoutResult(status -> {
            User student = em.find(User.class, viewer);
            User friend = em.find(User.class, target);
            student.setXp(70);
            student.setStreak(4);
            student.setLastActivityDate(java.time.LocalDate.now(java.time.ZoneId.of("Europe/Budapest")).minusDays(3));
            Course course = student.getActiveCourse();
            Achievement sharedAward = new Achievement();
            sharedAward.setName("A közös kitüntetés");
            em.persist(sharedAward);
            Achievement ownAward = new Achievement();
            ownAward.setName("B saját kitüntetés");
            em.persist(ownAward);
            for (User recipient : List.of(student, friend)) {
                UserAchievement award = new UserAchievement();
                award.setUser(recipient);
                award.setAchievement(sharedAward);
                em.persist(award);
            }
            UserAchievement earnedOnlyByViewer = new UserAchievement();
            earnedOnlyByViewer.setUser(student);
            earnedOnlyByViewer.setAchievement(ownAward);
            em.persist(earnedOnlyByViewer);
            em.flush();
            quotaJdbc.update(
                    "update user_achievements set achieved_at='2026-01-02T00:00:00Z' where user_id=? and " +
                            "achievement_id=?",
                    target, sharedAward.getAchievementId());
            quotaJdbc.update(
                    "update user_achievements set achieved_at='2026-01-01T00:00:00Z' where user_id=? and " +
                            "achievement_id=?",
                    viewer, sharedAward.getAchievementId());
            quotaJdbc.update("insert into course_enrollments(user_id,course_id) values (?,?)", viewer,
                    course.getCourseId());
            StudentVocabulary card = new StudentVocabulary();
            card.setUser(student);
            card.setCourse(course);
            card.setWord("apple");
            card.setTranslation("alma");
            em.persist(card);
            LessonTopic topic = new LessonTopic();
            topic.setCourse(course);
            topic.setName("Topic");
            em.persist(topic);
            Lesson lesson = new Lesson();
            lesson.setTopic(topic);
            lesson.setTitle("Lesson");
            em.persist(lesson);
            for (String difficulty : List.of("EASY", "MEDIUM")) {
                Exercise exercise = new Exercise();
                exercise.setLesson(lesson);
                exercise.setDifficulty(difficulty);
                exercise.setType("TRANSLATION");
                em.persist(exercise);
                Progress pass = new Progress();
                pass.setUser(student);
                pass.setLesson(lesson);
                pass.setCompletedDifficulty(difficulty);
                pass.setIsCompleted(true);
                pass.setCompletedAt(java.time.Instant.now());
                em.persist(pass);
            }
        });
        String profile = "/api/users/" + target + "/profile";
        mvc.perform(get(profile).header("Authorization", viewerAuth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.viewerStats.xp").value(70))
                .andExpect(jsonPath("$.viewerStats.streak").value(0))
                .andExpect(jsonPath("$.achievements[0].first").value("VIEWER"))
                .andExpect(jsonPath("$.achievements[0].viewerAchievedAt").value("2026-01-01T00:00:00Z"))
                .andExpect(jsonPath("$.achievements[0].otherAchievedAt").value("2026-01-02T00:00:00Z"))
                .andExpect(jsonPath("$.achievements[1].name").value("B saját kitüntetés"))
                .andExpect(jsonPath("$.achievements[1].otherAchievedAt").doesNotExist());
        mvc.perform(get("/api/users/" + viewer + "/profile").header("Authorization", auth(f.other)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.achievements[0].first").value("OTHER"))
                .andExpect(jsonPath("$.achievements[1].viewerAchievedAt").doesNotExist());
        mvc.perform(get(comparison).header("Authorization", viewerAuth)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].viewer.vocabularyCards").value(1))
                .andExpect(jsonPath("$[0].viewer.completedLessons").value(1))
                .andExpect(jsonPath("$[0].viewer.masteredLessons").value(1))
                .andExpect(jsonPath("$[0].viewer.masteredTopics").value(1))
                .andExpect(jsonPath("$[0].other").doesNotExist());
        friendships.removeFriend(request, viewer);
        mvc.perform(get(comparison).header("Authorization", viewerAuth)).andExpect(status().isForbidden());
        mvc.perform(get(profile).header("Authorization", viewerAuth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.viewerStats").doesNotExist())
                .andExpect(jsonPath("$.achievements.length()").value(1))
                .andExpect(jsonPath("$.achievements[0].otherAchievedAt").doesNotExist());
        assertNull(profiles.profile(f.student.getEmail(), target).mutualFriends());
    }

    @Test
    void oppositeDirectionFriendConfirmationsCannotCreateTwoRowsOrAutoAccept() throws Exception {
        Fixture f = fixture();
        String a = invitations.manage(f.student.getEmail(), "friend", null, "current").token();
        String b = invitations.manage(f.other.getEmail(), "friend", null, "current").token();
        parallel(() -> invitations.confirm(f.other.getEmail(), "friend", a).state(),
                () -> invitations.confirm(f.student.getEmail(), "friend", b).state());
        var rows = connections.findConnectionsBetween(f.student.getUserId(), f.other.getUserId());
        assertEquals(1, rows.size());
        assertEquals(FriendshipStatus.PENDING, rows.getFirst().getStatus());
    }

    @Test
    void manualCodeAndLinkUseTheSameFriendshipWriteGuard() throws Exception {
        Fixture f = fixture();
        String token = invitations.manage(f.other.getEmail(), "friend", null, "current").token();
        parallel(() -> {
                    try {
                        friendships.sendFriendRequest(f.student.getUserId(), f.other.getFriendCode());
                        return "created";
                    } catch (BadRequestException duplicate) {
                        return "existing";
                    }
                },
                () -> invitations.confirm(f.student.getEmail(), "friend", token).state());
        assertEquals(1, connections.findConnectionsBetween(f.student.getUserId(), f.other.getUserId()).size());
    }

    @Test
    void manualCodeAndLinkSerializeClassroomMembershipCreation() throws Exception {
        Fixture f = fixture();
        String token = invitations.manage(f.teacher.getEmail(), "classroom", f.classroomId, "current").token();
        String code = classrooms.findById(f.classroomId).orElseThrow().getInviteCode();
        parallel(() -> {
                    try {
                        classroomService.joinClassroom(code, f.student.getEmail());
                        return "created";
                    } catch (BadRequestException duplicate) {
                        return "existing";
                    }
                },
                () -> invitations.confirm(f.student.getEmail(), "classroom", token).state());
        assertEquals(1,
                memberships.findAllByClassroom_ClassroomIdAndStatus(f.classroomId, MembershipStatus.PENDING).size());
    }

    @Test
    void rotationAndRevocationDoNotCancelExistingRequestsAndOldLinksStopWorking() {
        Fixture f = fixture();
        String old = invitations.manage(f.other.getEmail(), "friend", null, "current").token();
        invitations.confirm(f.student.getEmail(), "friend", old);
        String current = invitations.manage(f.other.getEmail(), "friend", null, "rotate").token();
        assertNotEquals(old, current);
        assertThrows(ResourceNotFoundException.class, () -> invitations.preview(f.student.getEmail(), "friend", old));
        invitations.manage(f.other.getEmail(), "friend", null, "revoke");
        assertThrows(ResourceNotFoundException.class,
                () -> invitations.confirm(f.student.getEmail(), "friend", current));
        assertEquals(1, connections.findConnectionsBetween(f.student.getUserId(), f.other.getUserId()).size());
    }

    @Test
    void rotationRacingWithConfirmationHasAnOrderedOutcome() throws Exception {
        Fixture f = fixture();
        String token = invitations.manage(f.other.getEmail(), "friend", null, "current").token();
        parallel(() -> {
                    try {
                        return invitations.confirm(f.student.getEmail(), "friend", token).state();
                    } catch (ResourceNotFoundException revoked) {
                        return "revoked";
                    }
                },
                () -> invitations.manage(f.other.getEmail(), "friend", null, "rotate").token());
        assertTrue(connections.findConnectionsBetween(f.student.getUserId(), f.other.getUserId()).size() <= 1);
        assertThrows(ResourceNotFoundException.class, () -> invitations.preview(f.student.getEmail(), "friend", token));
    }

    @Test
    void archivedClassroomAndInactiveOwnerAreUnavailableInsteadOfServerErrors() {
        Fixture f = fixture();
        String classroom = invitations.manage(f.teacher.getEmail(), "classroom", f.classroomId, "current").token();
        String friend = invitations.manage(f.other.getEmail(), "friend", null, "current").token();
        tx.executeWithoutResult(status -> {
            classrooms.deleteById(f.classroomId);
            users.findById(f.other.getUserId()).orElseThrow().setActive(false);
        });
        assertThrows(ResourceNotFoundException.class,
                () -> invitations.preview(f.student.getEmail(), "classroom", classroom));
        assertThrows(ResourceNotFoundException.class,
                () -> invitations.confirm(f.student.getEmail(), "friend", friend));
    }

    @Test
    void teacherAndUnverifiedAccountsCannotBypassTheCodeBasedJoinPolicy() {
        Fixture f = fixture();
        String token = invitations.manage(f.teacher.getEmail(), "classroom", f.classroomId, "current").token();
        tx.executeWithoutResult(status -> users.findById(f.other.getUserId()).orElseThrow().setRole(Role.TEACHER));
        assertThrows(ForbiddenException.class, () -> invitations.confirm(f.other.getEmail(), "classroom", token));
        String code = classrooms.findById(f.classroomId).orElseThrow().getInviteCode();
        assertThrows(ForbiddenException.class, () -> classroomService.joinClassroom(code, f.other.getEmail()));
        tx.executeWithoutResult(status -> users.findById(f.student.getUserId()).orElseThrow().setVerified(false));
        assertThrows(ForbiddenException.class, () -> classroomService.joinClassroom(code, f.student.getEmail()));
    }

    @Test
    void securityFilterRequiresAuthenticationAndServicesRequireVerification() throws Exception {
        Fixture f = fixture();
        String token = invitations.manage(f.other.getEmail(), "friend", null, "current").token();
        mvc.perform(
                        post("/api/invitations/preview").contentType(MediaType.APPLICATION_JSON).content(body("friend"
                                , token)))
                .andExpect(status().isUnauthorized());
        tx.executeWithoutResult(status -> users.findById(f.student.getUserId()).orElseThrow().setVerified(false));
        mvc.perform(post("/api/invitations/confirm").header("Authorization", auth(f.student))
                        .contentType(MediaType.APPLICATION_JSON).content(body("friend", token)))
                .andExpect(status().isForbidden());
        assertTrue(connections.findConnectionsBetween(f.student.getUserId(), f.other.getUserId()).isEmpty());
    }

    @Test
    void invitationPreviewRejectsLegacyTokensWithoutAPersistedSession() throws Exception {
        Fixture f = fixture();
        String token = invitations.manage(f.other.getEmail(), "friend", null, "current").token();
        String legacy = jwt.generateToken(
                org.springframework.security.core.userdetails.User.withUsername(f.student.getEmail())
                        .password("test-only").authorities("ROLE_STUDENT").build());
        mvc.perform(post("/api/invitations/preview").header("Authorization", "Bearer " + legacy)
                        .contentType(MediaType.APPLICATION_JSON).content(body("friend", token)))
                .andExpect(status().isUnauthorized());
        assertTrue(connections.findConnectionsBetween(f.student.getUserId(), f.other.getUserId()).isEmpty());
    }

    @Test
    void httpPreviewIsMinimalNonCacheableAndBadInputHasNoEffects() throws Exception {
        Fixture f = fixture();
        String token = invitations.manage(f.other.getEmail(), "friend", null, "current").token();
        var response = mvc.perform(post("/api/invitations/preview").header("Authorization", auth(f.student))
                        .contentType(MediaType.APPLICATION_JSON).content(body("friend", token)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.state").value("READY")).andReturn().getResponse().getContentAsString();
        assertFalse(response.contains(f.other.getEmail()));
        assertFalse(response.contains(token));
        mvc.perform(post("/api/invitations/confirm").header("Authorization", auth(f.student))
                        .contentType(MediaType.APPLICATION_JSON).content(body("friend", "bad")))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/invitations/confirm").header("Authorization", auth(f.student)))
                .andExpect(status().isMethodNotAllowed());
        assertTrue(connections.findConnectionsBetween(f.student.getUserId(), f.other.getUserId()).isEmpty());
    }

    @Test
    void httpLinkManagementChecksOwnershipAndHasBoundedRequestRates() throws Exception {
        Fixture f = fixture();
        mvc.perform(post("/api/invitations/classrooms/" + f.classroomId).header("Authorization", auth(f.other)))
                .andExpect(status().isForbidden());
        String authorization = auth(f.student);
        mvc.perform(post("/api/invitations/friend").header("Authorization", authorization)).andExpect(status().isOk());
        // Saturate the actual shared bucket against DB time. Ten HTTP requests are not
        // an instantaneous burst on a slow host: GCRA may legitimately refill while they run.
        var bucket = com.languageapp.backend.security.RequestBudgetStore.budget("INVITATION_MANAGE", "account",
                f.student.getEmail().toLowerCase(Locale.ROOT), 10, 60);
        assertEquals(1, quotaJdbc.update(
                "UPDATE request_budgets SET next_at=floor(extract(epoch FROM clock_timestamp())*1000000)" +
                        "::bigint+60000000 WHERE bucket_key=?",
                bucket.key()));
        mvc.perform(post("/api/invitations/friend").header("Authorization", authorization))
                .andExpect(status().isTooManyRequests()).andExpect(result -> {
                    long retry = Long.parseLong(result.getResponse().getHeader("Retry-After"));
                    assertTrue(retry >= 1 && retry <= 60);
                });
    }
}
