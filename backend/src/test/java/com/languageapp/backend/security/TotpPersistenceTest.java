package com.languageapp.backend.security;

import com.languageapp.backend.config.DataSeeder;
import com.languageapp.backend.entity.Course;
import com.languageapp.backend.entity.OAuthIdentity;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.enums.AuthProvider;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.scheduler.AssignmentExpiryScheduler;
import com.languageapp.backend.scheduler.ChallengeScheduler;
import com.languageapp.backend.service.EmailService;
import com.languageapp.backend.service.ExpiredTokenCleanup;
import com.languageapp.backend.service.UserService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockCookie;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named="TOTP_TEST_DATABASE_URL", matches="jdbc:postgresql://[^/]+/languageapp_totp_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties = {
        "spring.datasource.url=${TOTP_TEST_DATABASE_URL}", "spring.jpa.hibernate.ddl-auto=validate",
        "spring.jpa.show-sql=false", "app.totp.key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "jwt.secret=U2VjdXJpdHkgZm91bmRhdGlvbnMgdGVzdCBvbmx5IHNpZ25pbmcga2V5IG5vdCBmb3IgZGVwbG95bWVudCE="
})
class TotpPersistenceTest {
    private static final String PASSWORD = "Test-only-passphrase-42!";
    private static final String ORIGIN = "http://localhost:5173";
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager transactions;
    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired TotpService totp;
    @Autowired TotpCrypto crypto;
    @Autowired RefreshTokenService sessions;
    @Autowired AuthenticationService auth;
    @Autowired FederatedIdentityService federated;
    @Autowired OAuthLinkService links;
    @Autowired UserService profiles;
    @Autowired PasswordEncoder encoder;
    @Autowired ExpiredTokenCleanup cleanup;
    @Autowired Clock clock;
    @MockitoBean DataSeeder seeder;
    @MockitoBean EmailService mail;
    @MockitoBean AssignmentExpiryScheduler expiry;
    @MockitoBean ChallengeScheduler challenges;
    MockMvc mvc;

    @BeforeEach void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    User user(Role role) {
        return new TransactionTemplate(transactions).execute(status -> {
            String suffix = UUID.randomUUID().toString().substring(0, 8);
            Course course = new Course();
            course.setLanguageCode(suffix);
            course.setLanguageName("Authenticator test");
            em.persist(course);
            User user = new User();
            user.setName("Authenticator " + suffix);
            user.setEmail(suffix + "@example.test");
            user.setVerified(true);
            user.setRole(role);
            user.setActiveCourse(course);
            user.setPasswordHash(encoder.encode(PASSWORD));
            em.persist(user);
            em.flush();
            return user;
        });
    }

    AuthenticationService.AuthResult password(User user, String trusted) {
        var request = new com.languageapp.backend.dto.request.LoginRequest();
        request.setEmail(user.getEmail());
        request.setPassword(PASSWORD);
        return auth.authenticate(request, trusted);
    }

    byte[] pendingSecret(User user) {
        byte[] encrypted = jdbc.queryForObject("select encrypted_secret from totp_enrollments where user_id=?",
                byte[].class, user.getUserId());
        return crypto.open(user.getUserId(), encrypted);
    }

    List<String> enable(User user) {
        var session = sessions.createSession(user.getUserId());
        var enrollment = totp.start(user.getEmail(), session.id(), session.rawToken(), PASSWORD, null);
        byte[] secret = pendingSecret(user);
        assertEquals(TotpCrypto.base32(secret), enrollment.secret());
        assertTrue(enrollment.uri().startsWith("otpauth://totp/LanguageApp:"));
        return totp.enable(user.getEmail(), session.id(), session.rawToken(), TotpCrypto.code(secret, counter() - 1)).codes();
    }

    long counter() {
        return clock.instant().getEpochSecond() / 30;
    }

    String currentCode(User user) {
        byte[] encrypted = jdbc.queryForObject("select encrypted_secret from totp_factors where user_id=?",
                byte[].class, user.getUserId());
        return TotpCrypto.code(crypto.open(user.getUserId(), encrypted), counter());
    }

    @Test void canceledAndExpiredEnrollmentsNeverEnableAndAreCleaned() {
        var user = user(Role.STUDENT);
        var session = sessions.createSession(user.getUserId());
        totp.start(user.getEmail(), session.id(), session.rawToken(), PASSWORD, null);
        assertNotNull(password(user, null).refreshToken());
        String code = TotpCrypto.code(pendingSecret(user), counter());
        totp.cancelEnrollment(user.getEmail(), session.id(), session.rawToken());
        assertThrows(BadRequestException.class, () -> totp.enable(user.getEmail(), session.id(), session.rawToken(), code));
        totp.start(user.getEmail(), session.id(), session.rawToken(), PASSWORD, null);
        jdbc.update("update totp_enrollments set expires_at=now()-interval '2 days' where user_id=?", user.getUserId());
        assertEquals(1, cleanup.purge(ExpiredTokenCleanup.Kind.TOTP_ENROLLMENT));
        assertFalse(totp.status(user.getEmail()).enabled());
    }

    @Test void enrollmentAcceptsTheBrowserPayloadForPasswordAndOAuthAccounts() throws Exception {
        var passwordUser = user(Role.STUDENT);
        var passwordLogin = password(passwordUser, null);
        assertEnrollment(passwordLogin.responseDto().getAccessToken(), passwordLogin.refreshToken(), PASSWORD);

        var oauthUser = user(Role.STUDENT);
        String subject = "enrollment-" + oauthUser.getUserId();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            User account = em.find(User.class, oauthUser.getUserId());
            account.setPasswordHash(null);
            var identity = new OAuthIdentity();
            identity.setProvider(AuthProvider.GOOGLE);
            identity.setSubject(subject);
            identity.setUser(account);
            em.persist(identity);
        });
        var oauthLogin = federated.issueSession(
                new FederatedIdentityService.Binding(oauthUser.getUserId(), AuthProvider.GOOGLE, subject));
        assertEnrollment(oauthLogin.accessToken(), oauthLogin.refreshToken(), "");
    }

    private void assertEnrollment(String accessToken, String refreshToken, String password) throws Exception {
        mvc.perform(post("/api/users/me/totp/enrollment").header("Origin", ORIGIN)
                .header("Authorization", "Bearer " + accessToken)
                .cookie(new MockCookie("refreshToken", refreshToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\":\"" + password + "\",\"code\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.secret").isString())
                .andExpect(jsonPath("$.uri").isString());
    }

    @Test void passwordChangeRequiresFreshProofEvenFromARememberedBrowser() throws Exception {
        var user = user(Role.STUDENT);
        var codes = enable(user);
        String challenge = password(user, null).responseDto().getTotpChallenge();
        var login = auth.completeTotp(challenge, currentCode(user), true, null, null);
        String access = "Bearer " + login.result().responseDto().getAccessToken();
        var trusted = new MockCookie(TotpService.DEVICE_COOKIE, login.deviceToken());
        String newPassword = "New-test-passphrase-76!";
        String body = "{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"" + newPassword + "\"";
        mvc.perform(put("/api/users/me/password").header("Origin", ORIGIN).header("Authorization", access)
                .cookie(trusted).contentType(MediaType.APPLICATION_JSON).content(body + "}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/users/me/password").header("Origin", ORIGIN).header("Authorization", access)
                .cookie(trusted).contentType(MediaType.APPLICATION_JSON)
                .content(body + ",\"secondFactorCode\":\"invalid\"}"))
                .andExpect(status().isBadRequest());
        assertEquals(10, totp.status(user.getEmail()).remainingRecoveryCodes());
        assertEquals(1, totp.status(user.getEmail()).devices().size());

        mvc.perform(put("/api/users/me/password").header("Origin", ORIGIN).header("Authorization", access)
                .cookie(trusted).contentType(MediaType.APPLICATION_JSON)
                .content(body + ",\"secondFactorCode\":\"" + codes.getFirst() + "\"}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/users/me/totp").header("Authorization", access))
                .andExpect(status().isUnauthorized());
        assertTrue(totp.status(user.getEmail()).enabled());
        assertEquals(9, totp.status(user.getEmail()).remainingRecoveryCodes());
        assertTrue(totp.status(user.getEmail()).devices().isEmpty());
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from audit_events where actor_id=? and object_type='ACCOUNT' and object_id=?
                    and action='TOTP_RECOVERY_CODE_USED' and outcome='SUCCEEDED'
                    and before_state='{}'::jsonb and after_state='{}'::jsonb and reason is null
                """, Integer.class, user.getUserId(), user.getUserId()));
    }

    @Test void emailChangeRequiresProofBeforeIssuanceAndStillVerifiesTheNewAddress() throws Exception {
        var user = user(Role.STUDENT);
        UUID id = user.getUserId();
        String destination = "new-" + id + "@example.test";
        profiles.requestEmailChange(user.getEmail(), destination, PASSWORD, null);
        assertEquals(1, emailRequests(id));
        var codes = enable(user);
        assertEquals(0, emailRequests(id));
        assertThrows(BadRequestException.class, () -> profiles.requestEmailChange(user.getEmail(), destination, PASSWORD, null));
        assertThrows(BadRequestException.class, () -> profiles.requestEmailChange(user.getEmail(), destination, PASSWORD, "invalid"));
        assertEquals(0, emailRequests(id));

        var login = auth.completeTotp(password(user, null).responseDto().getTotpChallenge(), codes.getFirst(), false, null, null);
        String access = "Bearer " + login.result().responseDto().getAccessToken();
        String code = currentCode(user);
        doThrow(new IllegalStateException("mail rollback fixture")).when(mail).sendEmailChangeOtp(eq(id), eq(destination), anyString());
        assertThrows(IllegalStateException.class, () -> profiles.requestEmailChange(user.getEmail(), destination, PASSWORD, code));
        assertEquals(0, emailRequests(id));
        doNothing().when(mail).sendEmailChangeOtp(eq(id), eq(destination), anyString());
        mvc.perform(post("/api/users/me/email-change/request").header("Origin", ORIGIN).header("Authorization", access)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"newEmail\":\"" + destination + "\",\"currentPassword\":\"" + PASSWORD
                        + "\",\"secondFactorCode\":\"" + code + "\"}"))
                .andExpect(status().isOk());
        assertThrows(BadRequestException.class, () -> profiles.requestEmailChange(user.getEmail(), destination, PASSWORD, code));
        assertEquals(user.getEmail(), jdbc.queryForObject("select email from users where user_id=?", String.class, id));
        String otp = jdbc.queryForObject("select otp_code from email_change_tokens where user_id=?", String.class, id);
        mvc.perform(post("/api/users/me/email-change/verify").header("Origin", ORIGIN).header("Authorization", access)
                .contentType(MediaType.APPLICATION_JSON).content("{\"otpCode\":\"" + otp + "\"}"))
                .andExpect(status().isOk());
        assertTrue(totp.status(destination).enabled());
        assertEquals(0, emailRequests(id));
    }

    private int emailRequests(UUID userId) {
        return jdbc.queryForObject("select count(*) from email_change_tokens where user_id=?", Integer.class, userId);
    }

    @ParameterizedTest
    @EnumSource(value = AuthProvider.class, names = {"GOOGLE", "DISCORD"})
    void oauthLinkRequiresFreshProofOnlyAtFinalConfirmation(AuthProvider provider) throws Exception {
        var user = user(Role.STUDENT);
        var codes = enable(user);
        var login = auth.completeTotp(password(user, null).responseDto().getTotpChallenge(), codes.getFirst(), false, null, null);
        String access = "Bearer " + login.result().responseDto().getAccessToken();
        String cookie = login.result().refreshToken();
        UUID sid = sessions.findByRawToken(cookie).orElseThrow().getRefreshTokenId();
        String providerName = provider.name().toLowerCase(java.util.Locale.ROOT);
        links.request(user.getEmail(), sid, cookie, providerName);
        var otp = ArgumentCaptor.forClass(String.class);
        verify(mail).sendOAuthLinkCode(eq(user.getEmail()), anyString(), otp.capture());
        String authorization = links.verify(user.getEmail(), sid, cookie, otp.getValue()).authorizationUrl();
        var context = links.startAuthorization(authorization.split("\\?link=", 2)[1], providerName, "test-state");
        String subject = UUID.randomUUID().toString();
        String proof = links.providerVerified(context,
                new OAuthClaims(provider, subject, "provider@example.test", "Provider", null)).token();
        String body = "{\"proof\":\"" + proof + "\",\"confirmed\":true";

        mvc.perform(post("/api/oauth-links/preview").header("Origin", ORIGIN).header("Authorization", access)
                .cookie(new MockCookie("refreshToken", cookie)).contentType(MediaType.APPLICATION_JSON).content(body + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.secondFactorRequired").value(true));
        mvc.perform(post("/api/oauth-links/confirm").header("Origin", ORIGIN).header("Authorization", access)
                .cookie(new MockCookie("refreshToken", cookie)).contentType(MediaType.APPLICATION_JSON).content(body + "}"))
                .andExpect(status().isBadRequest());
        assertFalse(links.preview(user.getEmail(), sid, cookie, proof).linked());

        mvc.perform(post("/api/oauth-links/confirm").header("Origin", ORIGIN).header("Authorization", access)
                .cookie(new MockCookie("refreshToken", cookie)).contentType(MediaType.APPLICATION_JSON)
                .content(body + ",\"secondFactorCode\":\"" + currentCode(user) + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.linked").value(true));
        assertTrue(links.confirm(user.getEmail(), sid, cookie, proof, true, null).linked());
        verify(mail).sendOAuthLinkSecurityAlert(eq(user.getEmail()), anyString());
    }

    @Test void passwordRequiresFactorBeforeIssuingSessionAndLogoutForgetsTheDevice() throws Exception {
        var user = user(Role.TEACHER);
        var old = password(user, null);
        assertEquals(10, enable(user).size());
        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + old.responseDto().getAccessToken()))
                .andExpect(status().isUnauthorized());
        var firstStep = mvc.perform(post("/api/auth/login").header("Origin", ORIGIN)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + user.getEmail() + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(cookie().maxAge("refreshToken", 0)).andReturn().getResponse();
        String challenge = com.jayway.jsonpath.JsonPath.read(firstStep.getContentAsString(), "$.totpChallenge");
        String code = currentCode(user);
        var response = mvc.perform(post("/api/auth/totp").header("Origin", ORIGIN)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/142.0.0.0 Safari/537.36")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"challenge\":\"" + challenge + "\",\"code\":\"" + code + "\",\"rememberDevice\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.accessToken").isString())
                .andExpect(cookie().httpOnly(TotpService.DEVICE_COOKIE, true))
                .andExpect(cookie().secure(TotpService.DEVICE_COOKIE, true)).andReturn().getResponse();
        String access = com.jayway.jsonpath.JsonPath.read(response.getContentAsString(), "$.accessToken");
        mvc.perform(get("/api/users/me/totp").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.devices[0].label").value("Windows – Chrome"));
        String trusted = response.getCookie(TotpService.DEVICE_COOKIE).getValue();
        assertNotNull(password(user, trusted).refreshToken());
        var other = user(Role.STUDENT);
        enable(other);
        assertNull(password(other, trusted).refreshToken());
        assertNull(auth.completeTotp(password(user, null).responseDto().getTotpChallenge(), code, false, null, null));
        mvc.perform(post("/api/auth/logout").header("Origin", ORIGIN)
                .cookie(new MockCookie(TotpService.DEVICE_COOKIE, trusted), response.getCookie("refreshToken")))
                .andExpect(status().isOk()).andExpect(cookie().maxAge(TotpService.DEVICE_COOKIE, 0));
        assertNull(password(user, trusted).refreshToken());
    }

    @Test void googleAndDiscordBindingsCannotCreateSessionsBeforeSecondFactor() {
        var user = user(Role.STUDENT);
        var codes = enable(user);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            for (AuthProvider provider : List.of(AuthProvider.GOOGLE, AuthProvider.DISCORD)) {
                var identity = new OAuthIdentity();
                identity.setProvider(provider);
                identity.setSubject("totp-" + user.getUserId());
                identity.setUser(em.getReference(User.class, user.getUserId()));
                em.persist(identity);
            }
        });
        int index = 0;
        for (AuthProvider provider : List.of(AuthProvider.GOOGLE, AuthProvider.DISCORD)) {
            var binding = new FederatedIdentityService.Binding(user.getUserId(), provider, "totp-" + user.getUserId());
            var login = federated.issueSession(binding);
            assertNull(login.accessToken());
            assertNull(login.refreshToken());
            var complete = auth.completeTotp(login.totpChallenge(), codes.get(index++), true, null, null);
            assertNotNull(complete.result().responseDto().getAccessToken());
            assertNull(complete.deviceToken());
        }
    }

    @Test void recoveryCodeCanBeRedeemedOnceAcrossConcurrentChallenges() throws Exception {
        var user = user(Role.STUDENT);
        var codes = enable(user);
        String first = password(user, null).responseDto().getTotpChallenge();
        String second = password(user, null).responseDto().getTotpChallenge();
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            Callable<Boolean> redeemFirst = () -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                return auth.completeTotp(first, codes.getFirst(), false, null, null) != null;
            };
            var a = pool.submit(redeemFirst);
            var b = pool.submit(() -> {
                assertTrue(start.await(5, TimeUnit.SECONDS));
                return auth.completeTotp(second, codes.getFirst(), false, null, null) != null;
            });
            start.countDown();
            assertNotEquals(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
            assertEquals(9, totp.status(user.getEmail()).remainingRecoveryCodes());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void fiveIncorrectCodesExhaustOneChallengeWithoutConsumingRecoveryCodes() {
        var user = user(Role.STUDENT);
        var codes = enable(user);
        String challenge = password(user, null).responseDto().getTotpChallenge();
        for (int attempt = 0; attempt < 5; attempt++) {
            assertNull(auth.completeTotp(challenge, "invalid", false, null, null));
        }
        assertNull(auth.completeTotp(challenge, codes.getFirst(), false, null, null));
        assertEquals(10, totp.status(user.getEmail()).remainingRecoveryCodes());
        String replacement = password(user, null).responseDto().getTotpChallenge();
        assertNotNull(auth.completeTotp(replacement, codes.getFirst(), false, null, null));
    }

    @Test void rotationNeedsMatchingSessionAndKeepsOldFactorUntilConfirmation() {
        var user = user(Role.TEACHER);
        var codes = enable(user);
        var session = sessions.createSession(user.getUserId());
        var other = sessions.createSession(user.getUserId());
        assertThrows(BadRequestException.class, () -> totp.start(user.getEmail(), session.id(),
                other.rawToken(), PASSWORD, codes.getFirst()));
        totp.start(user.getEmail(), session.id(), session.rawToken(), PASSWORD, codes.getFirst());
        String oldChallenge = password(user, null).responseDto().getTotpChallenge();
        assertNotNull(auth.completeTotp(oldChallenge, codes.get(1), false, null, null));
        var rotated = totp.enable(user.getEmail(), session.id(), session.rawToken(),
                TotpCrypto.code(pendingSecret(user), counter() - 1));
        assertFalse(sessions.isSessionActive(session.id(), user.getEmail()));
        assertFalse(sessions.isSessionActive(other.id(), user.getEmail()));
        assertNotNull(rotated.accessToken());
        assertEquals(10, rotated.codes().size());
        String challenge = password(user, null).responseDto().getTotpChallenge();
        assertNull(auth.completeTotp(challenge, codes.get(2), false, null, null));
        assertNotNull(auth.completeTotp(challenge, rotated.codes().getFirst(), false, null, null));
    }

    @Test void adminRecoveryRequiresConfirmationAndRevokesSessionsAndFactorTogether() {
        var target = user(Role.TEACHER);
        enable(target);
        var session = sessions.createSession(target.getUserId());
        var actor = user(Role.ADMIN);
        var admin = sessions.createSession(actor.getUserId());
        assertThrows(BadRequestException.class, () -> totp.adminRecover(actor.getEmail(), admin.id(),
                admin.rawToken(), target.getUserId(), PASSWORD, null, false, "Verified by established contact"));
        assertTrue(totp.status(target.getEmail()).enabled());
        totp.adminRecover(actor.getEmail(), admin.id(), admin.rawToken(), target.getUserId(),
                PASSWORD, null, true, "Verified by established contact");
        assertFalse(totp.status(target.getEmail()).enabled());
        assertFalse(sessions.isSessionActive(session.id(), target.getEmail()));
        assertEquals(1, jdbc.queryForObject("select count(*) from admin_logs where target_user_id=? and action_type='TOTP_RECOVERY'",
                Integer.class, target.getUserId()));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from audit_events where actor_id=? and object_type='ACCOUNT' and object_id=?
                    and action='TOTP_RECOVERY' and outcome='SUCCEEDED' and reason='ADMIN_RECOVERY'
                    and before_state='{"enabled": true}'::jsonb
                    and after_state='{"enabled": false, "identityVerified": true}'::jsonb
                """, Integer.class, actor.getUserId(), target.getUserId()));
        org.mockito.Mockito.verify(mail).sendTotpSecurityAlert(target.getEmail(), "adminisztrátori helyreállítással kikapcsolták");
    }
}
