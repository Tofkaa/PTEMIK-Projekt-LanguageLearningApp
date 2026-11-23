package com.languageapp.backend;

import com.languageapp.backend.config.DataSeeder;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.enums.*;
import com.languageapp.backend.mail.*;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.scheduler.*;
import com.languageapp.backend.security.*;
import com.languageapp.backend.service.*;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.mail.*;
import jakarta.mail.internet.MimeMessage;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.*;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

import java.io.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named="MAIL_OUTBOX_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_mail_outbox_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties = {"spring.datasource.url=${MAIL_OUTBOX_TEST_DATABASE_URL}", "spring.jpa.hibernate" +
        ".ddl-auto=validate", "spring.jpa.show-sql=false", "app.mail.outbox.enabled=false", "management.health.mail" +
        ".enabled=false"})
class MailOutboxPersistenceTest {
    @Autowired
    MailOutboxQueue queue;
    @Autowired
    AuthenticationService authentication;
    @Autowired
    PasswordResetTokenRepository resets;
    @Autowired
    OAuthLinkIntentRepository linkIntents;
    @Autowired
    MailOutboxCrypto crypto;
    @Autowired
    MailOutboxDispatcher dispatcher;
    @Autowired
    MailDeliveryPolicy policy;
    @Autowired
    SmtpMailTransport transport;
    @Autowired
    MailOutboxRepository rows;
    @MockitoSpyBean
    MailOutboxStore store;
    @Autowired
    EmailService mail;
    @Autowired
    UserService profiles;
    @Autowired
    VerificationTokenRepository verification;
    @Autowired
    UserRepository users;
    @Autowired
    EmailChangeTokenRepository changes;
    @Autowired
    RefreshTokenService sessions;
    @Autowired
    AccountDeletionService deletion;
    @Autowired
    OAuthLinkService linking;
    @Autowired
    EntityManager em;
    @Autowired
    PlatformTransactionManager manager;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    PasswordEncoder passwords;
    @Autowired
    Clock clock;
    @Autowired
    MeterRegistry metrics;
    @Autowired
    tools.jackson.databind.ObjectMapper json;
    @MockitoBean
    DataSeeder seeder;
    @MockitoBean
    JavaMailSender sender;
    @MockitoBean
    ImageStorageService images;
    @MockitoBean
    SseService sse;
    @MockitoBean
    AssignmentExpiryScheduler expiry;
    @MockitoBean
    ChallengeScheduler challenges;
    TransactionTemplate tx;
    FakeSmtpServer smtp;
    static final String PASSWORD = "Outbox-test-password-2026";

    record Fixture(UUID id, String email, String name) {
    }

    @BeforeEach
    void setup() throws Exception {
        tx = new TransactionTemplate(manager);
        rows.deleteAllInBatch();
        smtp = new FakeSmtpServer();
        var real = new JavaMailSenderImpl();
        real.setHost("127.0.0.1");
        real.setPort(smtp.port());
        // Match the bounded production I/O budgets; a one-second fixture timeout spuriously retries on a busy
        // Windows host.
        Properties properties = new Properties();
        properties.setProperty("mail.smtp.auth", "false");
        properties.setProperty("mail.smtp.starttls.enable", "false");
        properties.setProperty("mail.smtp.connectiontimeout", "3000");
        properties.setProperty("mail.smtp.timeout", "5000");
        properties.setProperty("mail.smtp.writetimeout", "5000");
        real.setJavaMailProperties(properties);
        when(sender.createMimeMessage()).thenAnswer(call -> real.createMimeMessage());
        doAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive(),
                    "SMTP must not retain a database transaction");
            real.send((MimeMessage) call.getArgument(0));
            return null;
        }).when(sender).send(any(MimeMessage.class));
        ReflectionTestUtils.setField(transport, "from", "fixture@example.test");
    }

    @AfterEach
    void cleanup() throws Exception {
        await(() -> metrics.find("app.mail.outbox.active").gauge().value() == 0);
        smtp.close();
        rows.deleteAllInBatch();
    }

    Fixture fixture(boolean verified) {
        return tx.execute(status -> {
            String key = UUID.randomUUID().toString().substring(0, 8);
            var course = new Course();
            course.setLanguageCode(key);
            course.setLanguageName("Outbox");
            em.persist(course);
            var user = new User();
            user.setName(key);
            user.setEmail(key + "@example.test");
            user.setRole(Role.STUDENT);
            user.setVerified(verified);
            user.setActiveCourse(course);
            user.setPasswordHash(passwords.encode(PASSWORD));
            em.persist(user);
            return new Fixture(user.getUserId(), user.getEmail(), user.getName());
        });
    }

    String enqueue(Fixture f) {
        String secret = UUID.randomUUID().toString();
        tx.executeWithoutResult(status -> {
            var token = new VerificationToken();
            token.setUser(em.find(User.class, f.id()));
            token.setToken(secret);
            token.setExpiryDate(clock.instant().plusSeconds(86400));
            verification.saveAndFlush(token);
            mail.sendVerificationEmail(f.email(), f.name(), secret);
        });
        // Host JVM and Docker VM clocks can differ slightly: explicitly make fixture jobs due in the DB clock domain.
        jdbc.update(
                "update mail_outbox set next_attempt_at=CURRENT_TIMESTAMP-interval '1 second' where user_id=? and " +
                        "state='PENDING'",
                f.id());
        return secret;
    }

    MailOutboxEntry row() {
        return rows.findAll().getFirst();
    }

    MailState state(UUID id) {
        return MailState.valueOf(jdbc.queryForObject("select state from mail_outbox where id=?", String.class, id));
    }

    static void await(BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (!condition.getAsBoolean() && System.nanoTime() < end) Thread.sleep(15);
        assertTrue(condition.getAsBoolean(), "Outbox operation did not finish");
    }

    static void controlTick(MailOutboxDispatcher worker) {
        try {
            worker.tick();
        } catch (
                org.springframework.dao.QueryTimeoutException transientDatabase) {/* The production scheduler retries
                 a bounded failed control tick on its next iteration too. */}
    }

    void deliverUntil(BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!condition.getAsBoolean() && System.nanoTime() < end) {
            controlTick(dispatcher);
            Thread.sleep(20);
        }
        assertTrue(condition.getAsBoolean());
        await(() -> metrics.find("app.mail.outbox.active").gauge().value() == 0);
    }

    void due(UUID id) {
        jdbc.update("update mail_outbox set next_attempt_at=CURRENT_TIMESTAMP-interval '1 second' where id=?", id);
    }

    @Test
    void rollsBackMailIntentWithItsTokenAndNeverLeaksAnUncommittedLink() throws Exception {
        Fixture f = fixture(false);
        tx.executeWithoutResult(status -> {
            var token = new VerificationToken();
            token.setUser(em.find(User.class, f.id()));
            token.setToken(UUID.randomUUID().toString());
            token.setExpiryDate(clock.instant().plusSeconds(86400));
            verification.saveAndFlush(token);
            mail.sendVerificationEmail(f.email(), f.name(), token.getToken());
            assertTrue(store.claim().isEmpty());
            assertTrue(smtp.accepted.isEmpty());
            status.setRollbackOnly();
        });
        assertEquals(0, rows.count());
        assertEquals(0, verification.findAll().stream().filter(t -> t.getUser().getUserId().equals(f.id())).count());
        dispatcher.tick();
        assertEquals(0, smtp.accepted.size());
    }

    @Test
    void encryptedIntentIsDeduplicatedAndOnlySmtpAcceptanceClearsThePayload() throws Exception {
        Fixture f = fixture(false);
        String secret = enqueue(f);
        tx.executeWithoutResult(status -> mail.sendVerificationEmail(f.email(), f.name(), secret));
        assertEquals(1, rows.count());
        var row = row();
        String ciphertext = new String(row.getEncryptedPayload(), java.nio.charset.StandardCharsets.ISO_8859_1);
        assertFalse(ciphertext.contains(secret));
        assertFalse(ciphertext.contains(f.email()));
        assertEquals(0, smtp.accepted.size());
        deliverUntil(() -> state(row.getId()) == MailState.ACCEPTED);
        assertEquals(1, smtp.accepted.size());
        assertNull(rows.findById(row.getId()).orElseThrow().getEncryptedPayload());
        assertNotNull(rows.findById(row.getId()).orElseThrow().getCompletedAt());
    }

    @Test
    void transientSmtpFailureSchedulesBackoffAndSurvivesANewDispatcher() throws Exception {
        Fixture f = fixture(false);
        enqueue(f);
        UUID id = row().getId();
        smtp.nextDataStatus.set(451);
        deliverUntil(() -> state(id) == MailState.RETRY);
        var retry = rows.findById(id).orElseThrow();
        assertTrue(retry.getNextAttemptAt().isAfter(clock.instant().plusSeconds(10)));
        assertNotNull(retry.getEncryptedPayload());
        dispatcher.tick();
        assertEquals(1, smtp.attempts.size());
        due(id);
        var registry = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        var executor = Executors.newFixedThreadPool(2);
        var replacement = new MailOutboxDispatcher(store, crypto, policy, transport, executor, clock, registry,
                new com.languageapp.backend.observability.OperationsMetrics(registry, clock));
        try {
            replacement.tick();
            await(() -> state(id) == MailState.ACCEPTED);
            assertEquals(1, smtp.accepted.size());
            assertEquals(2, rows.findById(id).orElseThrow().getAttempts());
        } finally {
            replacement.shutdown();
            executor.shutdownNow();
            registry.close();
        }
    }

    @Test
    void crashedLeaseIsRecoveredAndTheOldOwnerCannotAcknowledgeIt() throws Exception {
        Fixture f = fixture(false);
        enqueue(f);
        var abandoned = store.claim().orElseThrow();
        assertEquals(MailState.SENDING, state(abandoned.id()));
        assertEquals(0, smtp.accepted.size());
        jdbc.update("update mail_outbox set lease_until=CURRENT_TIMESTAMP-interval '1 second' where id=?",
                abandoned.id());
        deliverUntil(() -> state(abandoned.id()) == MailState.ACCEPTED);
        assertFalse(store.finish(abandoned, MailState.FAILED, "STALE_OWNER"));
        assertEquals(MailState.ACCEPTED, state(abandoned.id()));
        assertEquals(2, rows.findById(abandoned.id()).orElseThrow().getAttempts());
        assertEquals(1, smtp.accepted.size());
    }

    @Test
    void lostSmtpAcknowledgementMayDuplicateTheMessageButNeverLosesTheIntent() throws Exception {
        Fixture f = fixture(false);
        enqueue(f);
        UUID id = row().getId();
        smtp.loseAckOnce.set(true);
        deliverUntil(() -> state(id) == MailState.RETRY);
        assertEquals(1, smtp.accepted.size());
        due(id);
        deliverUntil(() -> state(id) == MailState.ACCEPTED);
        assertEquals(2, smtp.accepted.size());
        var a = new MimeMessage(Session.getInstance(new Properties()),
                new ByteArrayInputStream(smtp.accepted.get(0).getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)));
        var b = new MimeMessage(Session.getInstance(new Properties()),
                new ByteArrayInputStream(smtp.accepted.get(1).getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)));
        assertEquals(a.getMessageID(), b.getMessageID());
    }

    @Test
    void permanentRejectionAndAttemptBudgetFailClosedAndEraseSecrets() throws Exception {
        Fixture f = fixture(false);
        enqueue(f);
        UUID id = row().getId();
        final UUID permanent = id;
        smtp.rejectRecipient.set(true);
        deliverUntil(() -> state(permanent) == MailState.FAILED);
        assertEquals(1, rows.findById(id).orElseThrow().getAttempts());
        assertNull(rows.findById(id).orElseThrow().getEncryptedPayload());
        assertEquals(0, smtp.accepted.size());
        rows.deleteAllInBatch();
        smtp.rejectRecipient.set(false);
        enqueue(f);
        id = row().getId();
        jdbc.update("update mail_outbox set attempts=5 where id=?", id);
        smtp.nextDataStatus.set(451);
        final UUID exhausted = id;
        deliverUntil(() -> state(exhausted) == MailState.FAILED);
        assertEquals(6, rows.findById(id).orElseThrow().getAttempts());
        assertNull(rows.findById(id).orElseThrow().getEncryptedPayload());
    }

    @Test
    void supersededAndExpiredSecurityChallengesCannotStartDelivery() throws Exception {
        Fixture f = fixture(false);
        String secret = enqueue(f);
        UUID id = row().getId();
        final UUID cancelled = id;
        tx.executeWithoutResult(status -> verification.delete(verification.findByToken(secret).orElseThrow()));
        deliverUntil(() -> state(cancelled) == MailState.CANCELLED);
        assertEquals(0, smtp.accepted.size());
        rows.deleteAllInBatch();
        enqueue(f);
        id = row().getId();
        jdbc.update("update mail_outbox set expires_at=CURRENT_TIMESTAMP-interval '1 second' where id=?", id);
        store.cleanup();
        assertEquals(MailState.EXPIRED, state(id));
        assertNull(rows.findById(id).orElseThrow().getEncryptedPayload());
        dispatcher.tick();
        assertEquals(0, smtp.accepted.size());
    }

    @Test
    void consumedOtpIsCancelledButItsIndependentSecurityNoticeStillArrives() throws Exception {
        Fixture f = fixture(true);
        String destination = "new-" + UUID.randomUUID() + "@example.test";
        profiles.requestEmailChange(f.email(), destination, PASSWORD, null);
        String code = changes.findByUser_UserId(f.id()).orElseThrow().getOtpCode();
        assertEquals(2, rows.count());
        profiles.verifyEmailChange(f.email(), code);
        deliverUntil(() -> rows.findAll().stream()
                .allMatch(r -> r.getState() == MailState.CANCELLED || r.getState() == MailState.ACCEPTED));
        assertEquals(1, smtp.accepted.size());
        assertEquals(1, rows.findAll().stream().filter(r -> r.getState() == MailState.CANCELLED).count());
    }

    @Test
    void realOauthLinkAndDeletionCodesCanBeDeliveredOnlyForTheirBoundSessions() throws Exception {
        Fixture local = fixture(true);
        var localSession = sessions.createSession(local.id());
        linking.request(local.email(), localSession.id(), localSession.rawToken(), "google");
        UUID first = row().getId();
        deliverUntil(() -> state(first) == MailState.ACCEPTED);
        rows.deleteAllInBatch();
        Fixture oauth = fixture(true);
        tx.executeWithoutResult(status -> {
            var u = em.find(User.class, oauth.id());
            u.setAuthProvider(AuthProvider.GOOGLE);
            u.setProviderId("test-provider-subject-" + oauth.id());
            u.setPasswordHash(null);
        });
        var oauthSession = sessions.createSession(oauth.id());
        deletion.request(oauth.email(), oauthSession.rawToken());
        UUID second = row().getId();
        deliverUntil(() -> state(second) == MailState.ACCEPTED);
        assertEquals(2, smtp.accepted.size());
    }

    @Test
    void accountExportExcludesSecretsAndAnonymizationPurgesTheOutbox() throws Exception {
        Fixture f = fixture(false);
        String secret = enqueue(f);
        String export = json.writeValueAsString(profiles.exportUserData(f.email()));
        assertTrue(export.contains("mailDeliveries"));
        assertFalse(export.contains(secret));
        assertFalse(export.contains("encryptedPayload"));
        profiles.deleteAndAnonymizeMyAccount(f.email(), PASSWORD, true);
        assertEquals(0, rows.count());
        dispatcher.tick();
        assertEquals(0, smtp.accepted.size());
    }

    @Test
    void tamperedCiphertextAndMissingOldKeysCannotReachSmtp() throws Exception {
        Fixture f = fixture(false);
        enqueue(f);
        UUID id = row().getId();
        final UUID tampered = id;
        jdbc.update("update mail_outbox set encrypted_payload=? where id=?", new byte[32], id);
        deliverUntil(() -> state(tampered) == MailState.FAILED);
        assertEquals("INVALID_PAYLOAD", rows.findById(id).orElseThrow().getLastFailure());
        assertEquals(0, smtp.accepted.size());
        rows.deleteAllInBatch();
        enqueue(f);
        id = row().getId();
        jdbc.update("update mail_outbox set key_id=? where id=?", "0".repeat(64), id);
        final UUID wrongKey = id;
        deliverUntil(() -> state(wrongKey) == MailState.FAILED);
        assertEquals("KEY_UNAVAILABLE", rows.findById(id).orElseThrow().getLastFailure());
        assertEquals(0, smtp.accepted.size());
    }

    @Test
    void expiredTerminalMetadataIsDeletedInBoundedHousekeeping() {
        Fixture f = fixture(false);
        enqueue(f);
        UUID id = row().getId();
        jdbc.update(
                "update mail_outbox set state='FAILED',encrypted_payload=null,completed_at=CURRENT_TIMESTAMP-interval" +
                        " '8 days' where id=?",
                id);
        store.cleanup();
        assertEquals(0, rows.count());
    }

    @Test
    void registrationAndResetPersistTheirActualIntentsAtomically() throws Exception {
        Fixture f = fixture(true);
        var request = new com.languageapp.backend.dto.request.RegisterRequest();
        request.setName("New outbox user");
        request.setEmail(UUID.randomUUID() + "@example.test");
        request.setPassword(PASSWORD);
        request.setRole(Role.STUDENT);
        request.setAcceptTerms(true);
        request.setCourseCode(tx.execute(status -> em.find(User.class, f.id()).getActiveCourse().getLanguageCode()));
        authentication.register(request);
        assertEquals(1, rows.count());
        UUID registered = row().getId();
        deliverUntil(() -> state(registered) == MailState.ACCEPTED);
        rows.deleteAllInBatch();
        authentication.requestPasswordReset(f.email());
        assertEquals(1, rows.count());
        UUID reset = row().getId();
        tx.executeWithoutResult(status -> resets.deleteAll(
                resets.findAll().stream().filter(t -> t.getUser().getUserId().equals(f.id())).toList()));
        deliverUntil(() -> state(reset) == MailState.CANCELLED);
        assertEquals(1, smtp.accepted.size());
    }

    @Test
    void independentWorkersClaimEachIntentOnceUnderContention() throws Exception {
        Fixture f = fixture(false);
        for (int n = 0; n < 24; n++) enqueue(f);
        var claims = ConcurrentHashMap.<UUID>newKeySet();
        var workers = Executors.newFixedThreadPool(4);
        try {
            var futures = new ArrayList<Future<?>>();
            for (int n = 0; n < 4; n++)
                futures.add(workers.submit(() -> {
                    for (; ; ) {
                        var job = store.claim();
                        if (job.isEmpty()) return;
                        assertTrue(claims.add(job.get().id()), "Duplicate live claim");
                    }
                }));
            for (var future : futures) future.get(15, TimeUnit.SECONDS);
        } finally {
            workers.shutdownNow();
        }
        assertEquals(24, claims.size());
        assertEquals(0, smtp.accepted.size());
        jdbc.update("update mail_outbox set lease_until=CURRENT_TIMESTAMP-interval '1 second'");
        var registry = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        var executor = Executors.newFixedThreadPool(2);
        var second = new MailOutboxDispatcher(store, crypto, policy, transport, executor, clock, registry,
                new com.languageapp.backend.observability.OperationsMetrics(registry, clock));
        // This checks claim fencing/exactly-once acceptance, not SMTP throughput under host scheduling contention.
        try {
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
            while (rows.findAll().stream().anyMatch(r -> r.getState() != MailState.ACCEPTED) &&
                    System.nanoTime() < end) {
                controlTick(dispatcher);
                controlTick(second);
                Thread.sleep(20);
            }
            await(() -> metrics.get("app.mail.outbox.active").gauge().value() == 0 &&
                    registry.get("app.mail.outbox.active").gauge().value() == 0);
            assertTrue(rows.findAll().stream().allMatch(r -> r.getState() == MailState.ACCEPTED));
            assertEquals(24, smtp.accepted.size());
            assertTrue(rows.findAll().stream().allMatch(r -> r.getAttempts() == 2));
        } finally {
            second.shutdown();
            executor.shutdownNow();
            registry.close();
        }
    }

    @Test
    void databaseAcknowledgementFailureRecoversAfterLeaseExpiry() throws Exception {
        Fixture f = fixture(false);
        enqueue(f);
        UUID id = row().getId();
        var once = new AtomicBoolean();
        doAnswer(call -> {
            if (call.getArgument(1) == MailState.ACCEPTED && once.compareAndSet(false, true))
                throw new org.springframework.dao.TransientDataAccessResourceException(
                        "Simulated unavailable acknowledgement");
            return call.callRealMethod();
        }).when(store).finish(any(), any(), any());
        try {
            dispatcher.tick();
            await(() -> smtp.accepted.size() == 1 && metrics.get("app.mail.outbox.active").gauge().value() == 0);
            assertEquals(MailState.SENDING, state(id));
            jdbc.update("update mail_outbox set lease_until=CURRENT_TIMESTAMP-interval '1 second' where id=?", id);
            deliverUntil(() -> state(id) == MailState.ACCEPTED);
            assertEquals(2, smtp.accepted.size());
            assertNull(rows.findById(id).orElseThrow().getEncryptedPayload());
        } finally {
            doCallRealMethod().when(store).finish(any(), any(), any());
        }
    }

    @Test
    void completedOauthSecurityNoticeSurvivesIntentCleanup() throws Exception {
        Fixture f = fixture(true);
        var session = sessions.createSession(f.id());
        linking.request(f.email(), session.id(), session.rawToken(), "google");
        rows.deleteAllInBatch();
        tx.executeWithoutResult(status -> {
            var intent = linkIntents.findById(f.id()).orElseThrow();
            intent.setConfirmedAt(clock.instant());
            linkIntents.saveAndFlush(intent);
            mail.sendOAuthLinkSecurityAlert(f.email(), "Google");
        });
        UUID id = row().getId();
        tx.executeWithoutResult(status -> linkIntents.deleteById(f.id()));
        deliverUntil(() -> state(id) == MailState.ACCEPTED);
        assertEquals(1, smtp.accepted.size());
    }

    @Test
    void rollbackOfActualRegistrationRemovesTheNewAccountTokenAndMailIntent() {
        Fixture f = fixture(true);
        String email = UUID.randomUUID() + "@example.test";
        var request = new com.languageapp.backend.dto.request.RegisterRequest();
        request.setName("Rolled back account");
        request.setEmail(email);
        request.setPassword(PASSWORD);
        request.setRole(Role.STUDENT);
        request.setAcceptTerms(true);
        request.setCourseCode(tx.execute(status -> em.find(User.class, f.id()).getActiveCourse().getLanguageCode()));
        tx.executeWithoutResult(status -> {
            authentication.register(request);
            assertEquals(1, rows.count());
            assertTrue(store.claim().isEmpty());
            status.setRollbackOnly();
        });
        assertTrue(users.findByEmail(email).isEmpty());
        assertEquals(0, rows.count());
        assertEquals(0, smtp.accepted.size());
    }

}
