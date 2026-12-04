package com.languageapp.backend;

import com.languageapp.backend.config.DataSeeder;
import com.languageapp.backend.dto.request.*;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.enums.*;
import com.languageapp.backend.exception.*;
import com.languageapp.backend.scheduler.*;
import com.languageapp.backend.security.*;
import com.languageapp.backend.service.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.*;
import java.util.concurrent.*;

import static com.languageapp.backend.enums.AccountChangeReason.ACCESS_REVIEW;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named="ACCOUNT_POLICY_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_account_policy_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties = {"spring.datasource.url=${ACCOUNT_POLICY_TEST_DATABASE_URL}", "spring.jpa.hibernate" +
        ".ddl-auto=validate", "spring.jpa.show-sql=false",
        "jwt.secret=U2VjdXJpdHkgZm91bmRhdGlvbnMgdGVzdCBvbmx5IHNpZ25pbmcga2V5IG5vdCBmb3IgZGVwbG95bWVudCE="})
class AccountPolicyPersistenceTest {
    @Autowired
    AdminService admins;
    @Autowired
    UserService profiles;
    @Autowired
    AccountDeletionService deletion;
    @Autowired
    AuthenticationService authentication;
    @Autowired
    CustomUserDetailsService details;
    @Autowired
    RefreshTokenService refresh;
    @Autowired
    JwtService jwt;
    @Autowired
    EntityManager em;
    @Autowired
    PlatformTransactionManager manager;
    @Autowired
    WebApplicationContext context;
    @Autowired
    PasswordEncoder encoder;
    @Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;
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
    }

    User user(Role role, boolean verified) {
        return tx.execute(status -> {
            String id = UUID.randomUUID().toString().substring(0, 8);
            var c = new Course();
            c.setLanguageCode(id);
            c.setLanguageName("Test");
            em.persist(c);
            var u = new User();
            u.setName(id);
            u.setEmail(id + "@example.test");
            u.setRole(role);
            u.setVerified(verified);
            u.setActiveCourse(c);
            u.setPasswordHash(encoder.encode("Policy-test-password-2026!"));
            em.persist(u);
            em.flush();
            return u;
        });
    }

    String auth(User u) {
        var s = refresh.createSession(u.getUserId());
        return "Bearer " + jwt.generateSessionToken(
                org.springframework.security.core.userdetails.User.withUsername(u.getEmail()).password("test-only")
                        .authorities("ROLE_" + u.getRole().name()).build(), s.id());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/classrooms/teacher", "/api/classrooms/x/members", "/api/assignments/active", "/api" +
            "/friendships", "/api/challenges/active", "/api/admin/users", "/api/exercises/00000000-0000-0000-0000" +
            "-000000000000/check"})
    void unverifiedPrivilegedCallsAreDeniedBeforeTheController(String path) throws Exception {
        var u = user(Role.ADMIN, false);
        var request =
                path.endsWith("check") ? post(path).contentType("application/json").content("{\"answer\":\"apple\"}") :
                        get(path);
        mvc.perform(request.header("Authorization", auth(u))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("e-mail")));
    }

    @Test
    void unverifiedTeacherCannotCreateClassroomButProfileRecoveryAndPracticeRemainAvailable() throws Exception {
        var u = user(Role.TEACHER, false);
        String token = auth(u);
        mvc.perform(post("/api/classrooms").header("Authorization", token).contentType("application/json")
                        .content("{\"name\":\"Blocked\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/users/me").header("Authorization", token)).andExpect(status().isOk());
        mvc.perform(get("/api/lessons").header("Authorization", token)).andExpect(status().isOk());
        mvc.perform(post("/api/users/me/verification-email").header("Authorization", token))
                .andExpect(status().isNoContent());
    }

    @Test
    void verificationTakesEffectWithoutReplacingTheExistingJwt() throws Exception {
        var u = user(Role.ADMIN, false);
        String token = auth(u);
        mvc.perform(get("/api/admin/users").header("Authorization", token)).andExpect(status().isForbidden());
        tx.executeWithoutResult(s -> em.find(User.class, u.getUserId()).setVerified(true));
        mvc.perform(get("/api/admin/users").header("Authorization", token)).andExpect(status().isOk());
    }

    @Test
    void unverifiedChallengeQueryCannotBypassTheSocialGate() throws Exception {
        var u = user(Role.STUDENT, false);
        mvc.perform(post("/api/lessons/" + UUID.randomUUID() + "/attempts").param("challengeId",
                        UUID.randomUUID().toString()).header("Authorization", auth(u)))
                .andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "DELETED"})
    void registrationRejectsEveryNonPublicRoleWithoutCreatingAnAccount(String role) {
        var r = new RegisterRequest();
        r.setName("Rejected");
        r.setEmail(UUID.randomUUID() + "@example.test");
        r.setPassword("Policy-test-password-2026!");
        r.setRole(Role.valueOf(role));
        assertThrows(BadRequestException.class, () -> authentication.register(r));
        long accounts = tx.execute(s -> em.createQuery("select count(u) from User u where u.email=:email", Long.class)
                .setParameter("email", r.getEmail()).getSingleResult());
        assertEquals(0L, accounts);
    }

    @ParameterizedTest
    @ValueSource(strings = {"STUDENT", "TEACHER", "DEFAULT"})
    void publicStudentTeacherAndDefaultRegistrationRemainAvailable(String role) {
        tx.executeWithoutResult(s -> {
            if (em.createQuery("select count(c) from Course c where c.languageCode='en'", Long.class)
                    .getSingleResult() == 0) {
                var c = new Course();
                c.setLanguageCode("en");
                c.setLanguageName("English");
                c.setDefaultCourse(true);
                em.persist(c);
            }
        });
        var r = new RegisterRequest();
        r.setName("Registered" + UUID.randomUUID().toString().substring(0, 8));
        r.setEmail(UUID.randomUUID() + "@example.test");
        r.setPassword("Policy-test-password-2026!");
        r.setRole(role.equals("DEFAULT") ? null : Role.valueOf(role));
        var result = authentication.register(r);
        assertNotNull(result.refreshToken());
        var stored = tx.execute(s -> em.createQuery("select u from User u where u.email=:email", User.class)
                .setParameter("email", r.getEmail()).getSingleResult());
        assertEquals(role.equals("TEACHER") ? Role.TEACHER : Role.STUDENT, stored.getRole());
        assertFalse(stored.isVerified());
    }

    @Test
    void deletedRoleCannotCreateOrRefreshAUsableSessionEvenIfLegacyActiveFlagIsTrue() throws Exception {
        var u = user(Role.STUDENT, true);
        var session = refresh.createSession(u.getUserId());
        String token = auth(u);
        tx.executeWithoutResult(s -> em.find(User.class, u.getUserId()).setRole(Role.DELETED));
        assertFalse(details.loadUserByUsername(u.getEmail()).isEnabled());
        assertFalse(refresh.isSessionActive(session.id(), u.getEmail()));
        assertThrows(BadRequestException.class, () -> refresh.createSession(u.getUserId()));
        assertThrows(BadRequestException.class, () -> authentication.refreshToken(session.rawToken()));
        mvc.perform(get("/api/users/me").header("Authorization", token)).andExpect(status().isUnauthorized());
    }

    @Test
    void adminSelfDemotionSuspensionAndBothDeletionRoutesAreRejected() {
        var u = user(Role.ADMIN, true);
        assertThrows(ForbiddenException.class,
                () -> admins.updateUserRole(u.getUserId(), Role.STUDENT, u.getEmail(), ACCESS_REVIEW));
        assertThrows(ForbiddenException.class,
                () -> admins.toggleUserStatus(u.getUserId(), false, u.getEmail(), ACCESS_REVIEW));
        assertThrows(ForbiddenException.class,
                () -> profiles.deleteAndAnonymizeMyAccount(u.getEmail(), "Policy-test-password-2026!", true));
        tx.executeWithoutResult(s -> em.find(User.class, u.getUserId()).setAuthProvider(AuthProvider.GOOGLE));
        assertThrows(ForbiddenException.class, () -> deletion.request(u.getEmail(), null));
        assertEquals(Role.ADMIN, tx.execute(s -> em.find(User.class, u.getUserId()).getRole()));
        verifyNoInteractions(mail);
    }

    @Test
    void adminCannotGrantDeletedRoleOrReactivateAnAnonymizedAccount() {
        var a = user(Role.ADMIN, true);
        var target = user(Role.DELETED, true);
        assertThrows(BadRequestException.class,
                () -> admins.updateUserRole(target.getUserId(), Role.DELETED, a.getEmail(), ACCESS_REVIEW));
        assertThrows(ConflictException.class,
                () -> admins.updateUserRole(target.getUserId(), Role.STUDENT, a.getEmail(), ACCESS_REVIEW));
        assertThrows(ConflictException.class,
                () -> admins.toggleUserStatus(target.getUserId(), true, a.getEmail(), ACCESS_REVIEW));
    }

    @Test
    void classroomRoleTransitionsPreserveHistoryRevokeTeacherReadsAndAuditTransfer() throws Exception {
        var admin = user(Role.ADMIN, true);
        var teacher = user(Role.TEACHER, true);
        var student = user(Role.STUDENT, true);
        var successor = user(Role.TEACHER, true);
        record Work(UUID room, UUID assignment, UUID finished, UUID running) {}
        var work = tx.execute(status -> {
            var room = new Classroom();
            room.setName("Átadható osztály");
            room.setInviteCode(UUID.randomUUID().toString().substring(0, 8));
            room.setTeacher(em.getReference(User.class, teacher.getUserId()));
            room.setCourse(em.getReference(Course.class, teacher.getActiveCourse().getCourseId()));
            em.persist(room);
            var member = new ClassroomMember();
            member.setClassroom(room);
            member.setUser(em.getReference(User.class, student.getUserId()));
            member.setStatus(MembershipStatus.ACCEPTED);
            em.persist(member);
            var assignment = new ClassroomAssignment();
            assignment.setClassroom(room);
            assignment.setTitle("Korábbi beadás");
            assignment.setTest(true);
            em.persist(assignment);
            var finished = new AssignmentSession();
            finished.setAssignment(assignment);
            finished.setUser(member.getUser());
            finished.setStartedAt(java.time.Instant.now().minusSeconds(600));
            finished.setFinishedAt(java.time.Instant.now().minusSeconds(120));
            finished.setFinalScore(60);
            finished.setDraftTeacherScore(90);
            em.persist(finished);
            var running = new AssignmentSession();
            running.setAssignment(assignment);
            running.setUser(member.getUser());
            running.setStartedAt(java.time.Instant.now());
            em.persist(running);
            return new Work(room.getClassroomId(), assignment.getAssignmentId(), finished.getSessionId(),
                    running.getSessionId());
        });
        String adminToken = auth(admin), teacherToken = auth(teacher), studentToken = auth(student);
        String members = "/api/classrooms/" + work.room() + "/members";
        String statistics = "/api/assignments/classroom/" + work.room() + "/statistics";
        String published = "/api/assignments/sessions/" + work.finished() + "/published";
        mvc.perform(get(members).param("status", "ACCEPTED").header("Authorization", teacherToken))
                .andExpect(status().isOk());
        mvc.perform(get(published).header("Authorization", teacherToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.teacherScore").value(90));
        mvc.perform(get("/api/admin/users/{id}/role-impact", student.getUserId()).header("Authorization", adminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.pendingStudentAttempts").value(1));
        mvc.perform(get("/api/admin/users/{id}/role-impact", teacher.getUserId()).header("Authorization", adminToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.classrooms[0].pendingGrades").value(1));

        mvc.perform(put("/api/admin/users/{id}/role", student.getUserId()).header("Authorization", adminToken)
                        .param("newRole", "TEACHER").param("expectedRole", "STUDENT").param("reason", "ACCESS_REVIEW"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/classrooms/student").header("Authorization", studentToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post("/api/assignments/{id}/start", work.assignment()).header("Authorization", studentToken))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/assignments/sessions/{id}", work.running()).header("Authorization", studentToken))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/assignments/my-history").header("Authorization", studentToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].sessionId").value(work.finished().toString()));
        mvc.perform(get(published).header("Authorization", studentToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.resultsAvailable").value(false))
                .andExpect(jsonPath("$.teacherScore").doesNotExist());

        mvc.perform(put("/api/admin/users/{id}/role", teacher.getUserId()).header("Authorization", adminToken)
                        .param("newRole", "STUDENT").param("expectedRole", "TEACHER").param("reason", "ACCESS_REVIEW"))
                .andExpect(status().isOk());
        mvc.perform(get(members).param("status", "ACCEPTED").header("Authorization", teacherToken))
                .andExpect(status().isForbidden());
        mvc.perform(get(statistics).header("Authorization", teacherToken)).andExpect(status().isForbidden());
        mvc.perform(get(published).header("Authorization", teacherToken)).andExpect(status().isForbidden());
        mvc.perform(put("/api/admin/users/{id}/role", student.getUserId()).header("Authorization", adminToken)
                        .param("newRole", "STUDENT").param("expectedRole", "TEACHER").param("reason", "ACCESS_REVIEW"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/classrooms/student").header("Authorization", studentToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].classroomId").value(work.room().toString()));
        mvc.perform(get("/api/assignments/{id}", work.assignment()).header("Authorization", studentToken))
                .andExpect(status().isOk());

        mvc.perform(put("/api/admin/classrooms/{id}/teacher", work.room()).header("Authorization", adminToken)
                        .param("expectedTeacherId", teacher.getUserId().toString())
                        .param("successorId", successor.getUserId().toString()).param("reason", "ACCESS_REVIEW"))
                .andExpect(status().isNoContent());
        mvc.perform(get(published).header("Authorization", auth(successor)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.teacherScore").value(90));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from audit_events where action='CLASSROOM_TEACHER_CHANGED' and object_id=?
                    and actor_id=? and before_state->>'teacherId'=? and after_state->>'teacherId'=? and reason=?
                """, Integer.class, work.room(), admin.getUserId(), teacher.getUserId().toString(),
                successor.getUserId().toString(), "ACCESS_REVIEW"));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from audit_events where action='ROLE_CHANGED' and object_id=? and actor_id=?
                    and before_state->>'role'='TEACHER' and after_state->>'role'='STUDENT'
                """, Integer.class, teacher.getUserId(), admin.getUserId()));
    }

    @Test
    void roleChangeAndOptionalClassroomTransferCommitTogether() throws Exception {
        var admin = user(Role.ADMIN, true);
        var teacher = user(Role.TEACHER, true);
        var successor = user(Role.TEACHER, true);
        var invalid = user(Role.STUDENT, true);
        UUID roomId = tx.execute(status -> {
            var room = new Classroom();
            room.setName("Átadás szerepkörváltáskor");
            room.setInviteCode(UUID.randomUUID().toString().substring(0, 8));
            room.setTeacher(em.getReference(User.class, teacher.getUserId()));
            room.setCourse(em.getReference(Course.class, teacher.getActiveCourse().getCourseId()));
            em.persist(room);
            return room.getClassroomId();
        });
        String adminToken = auth(admin);
        String rolePath = "/api/admin/users/" + teacher.getUserId() + "/role";
        mvc.perform(put(rolePath).header("Authorization", adminToken)
                        .param("expectedRole", "TEACHER").param("newRole", "STUDENT")
                        .param("reason", "ACCESS_REVIEW").param("successorId", invalid.getUserId().toString()))
                .andExpect(status().isBadRequest());
        assertEquals("TEACHER", jdbc.queryForObject("select role from users where user_id=?", String.class,
                teacher.getUserId()));
        assertEquals(teacher.getUserId(), jdbc.queryForObject("select teacher_id from classrooms where classroom_id=?",
                UUID.class, roomId));

        mvc.perform(put(rolePath).header("Authorization", adminToken)
                        .param("expectedRole", "TEACHER").param("newRole", "STUDENT")
                        .param("reason", "ACCESS_REVIEW").param("successorId", successor.getUserId().toString()))
                .andExpect(status().isOk());
        assertEquals("STUDENT", jdbc.queryForObject("select role from users where user_id=?", String.class,
                teacher.getUserId()));
        assertEquals(successor.getUserId(), jdbc.queryForObject("select teacher_id from classrooms where classroom_id=?",
                UUID.class, roomId));
        assertEquals(2, jdbc.queryForObject("""
                select count(*) from audit_events where actor_id=? and
                    ((action='ROLE_CHANGED' and object_id=?) or
                     (action='CLASSROOM_TEACHER_CHANGED' and object_id=?))
                """, Integer.class, admin.getUserId(), teacher.getUserId(), roomId));
    }

    @Test
    void ordinaryRoleChangesAndBannedAccountRestorationStillWork() {
        var a = user(Role.ADMIN, true);
        var target = user(Role.STUDENT, true);
        admins.updateUserRole(target.getUserId(), Role.TEACHER, a.getEmail(), ACCESS_REVIEW);
        admins.toggleUserStatus(target.getUserId(), false, a.getEmail(), ACCESS_REVIEW);
        admins.toggleUserStatus(target.getUserId(), true, a.getEmail(), ACCESS_REVIEW);
        var stored = tx.execute(s -> em.find(User.class, target.getUserId()));
        assertEquals(Role.TEACHER, stored.getRole());
        assertTrue(stored.isActive());
    }

    @Test
    void aDemotedAdminCannotUseAnAlreadyIssuedJwtToMutatePrivileges() throws Exception {
        var a = user(Role.ADMIN, true);
        var b = user(Role.ADMIN, true);
        String old = auth(b);
        admins.updateUserRole(b.getUserId(), Role.STUDENT, a.getEmail(), ACCESS_REVIEW);
        mvc.perform(put("/api/admin/users/" + a.getUserId() + "/role").param("newRole", "STUDENT")
                .header("Authorization", old)).andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void concurrentAdminsCannotDemoteOrSuspendEachOtherAndLeaveNoUsableAdmin(boolean suspend) throws Exception {
        var a = user(Role.ADMIN, true);
        var b = user(Role.ADMIN, true);
        var pool = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var go = new CountDownLatch(1);
        java.util.function.BiFunction<User, User, Boolean> change = (actor, target) -> {
            ready.countDown();
            try {
                assertTrue(go.await(10, TimeUnit.SECONDS));
                if (suspend) admins.toggleUserStatus(target.getUserId(), false, actor.getEmail(), ACCESS_REVIEW);
                else admins.updateUserRole(target.getUserId(), Role.STUDENT, actor.getEmail(), ACCESS_REVIEW);
                return true;
            } catch (ForbiddenException denied) {
                return false;
            } catch (InterruptedException interrupted) {
                throw new IllegalStateException(interrupted);
            }
        };
        try {
            var one = pool.submit(() -> change.apply(a, b));
            var two = pool.submit(() -> change.apply(b, a));
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            go.countDown();
            assertNotEquals(one.get(25, TimeUnit.SECONDS), two.get(25, TimeUnit.SECONDS));
        } finally {
            go.countDown();
            pool.shutdownNow();
        }
        long remaining = tx.execute(s -> em.createQuery(
                        "select count(u) from User u where u.userId in :ids and u.role=:role and u.isActive=true",
                        Long.class)
                .setParameter("ids", List.of(a.getUserId(), b.getUserId())).setParameter("role", Role.ADMIN)
                .getSingleResult());
        assertEquals(1, remaining);
    }
}
