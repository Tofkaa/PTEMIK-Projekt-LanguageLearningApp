package com.languageapp.backend.security;

import com.languageapp.backend.entity.User;
import com.languageapp.backend.enums.AuthProvider;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.repository.OAuthIdentityRepository;
import com.languageapp.backend.repository.UserRepository;
import com.languageapp.backend.service.AuditTrail;
import com.languageapp.backend.service.EmailService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class TotpService {
    public static final Duration DEVICE_LIFETIME = Duration.ofDays(30);
    public static final String DEVICE_COOKIE = "__Host-totpDevice";
    private static final Duration CHALLENGE_LIFETIME = Duration.ofMinutes(5);
    private static final Duration ENROLLMENT_LIFETIME = Duration.ofMinutes(10);
    private static final int MAX_DEVICES = 20;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final TotpCrypto crypto;
    private final UserRepository users;
    private final OAuthIdentityRepository identities;
    private final RefreshTokenService sessions;
    private final JwtService jwt;
    private final PasswordEncoder passwords;
    private final ApiRequestLimiter limiter;
    private final EmailService mail;
    private final AuditTrail auditTrail;

    public record Device(UUID id, Instant createdAt, Instant expiresAt, String label) {
    }

    public record Status(boolean available, boolean enabled, boolean passwordRequired,
                         int remainingRecoveryCodes, List<Device> devices) {
    }

    public record Enrollment(String secret, String uri) {
        @Override
        public String toString() {
            return "Enrollment[redacted]";
        }
    }

    public record Completion(User user, boolean rememberSession, String deviceToken, String provider, String factor) {
        @Override
        public String toString() {
            return "Completion[redacted]";
        }
    }

    public record FactorChange(List<String> codes, String accessToken, String refreshToken) {
        @Override
        public String toString() {
            return "FactorChange[redacted]";
        }
    }

    private record Factor(byte[] secret, long lastCounter) {
    }

    private record PendingEnrollment(byte[] secret, UUID sessionId, Instant expiresAt) {
    }

    private record Challenge(Instant expiresAt, int attempts, boolean rememberSession, String provider,
                             String subject) {
    }

    /**
     * Called under the account lock, after the primary credentials have been verified.
     */
    @Transactional
    public String challenge(User user, boolean rememberSession, String trustedDevice,
            AuthProvider provider, String subject) {
        UUID id = user.getUserId();
        Factor factor = factor(id);
        if (factor == null) return null;
        if (isDeviceToken(trustedDevice) && Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from totp_trusted_devices
                    where user_id=? and token_hash=? and expires_at>?)
                """, Boolean.class, id, TotpCrypto.hash(trustedDevice), now()))) {
            auditTrail.success(id, "TOTP_TRUSTED_DEVICE_ACCEPTED", "ACCOUNT", id, Map.of(), Map.of(), null);
            return null;
        }

        // Keep simultaneous tabs usable, while bounding outstanding challenges per account.
        jdbc.update("""
                delete from totp_login_challenges where user_id=? and token_hash in (
                    select token_hash from totp_login_challenges where user_id=?
                    order by expires_at desc, token_hash offset 4)
                """, id, id);
        String token = crypto.randomToken();
        jdbc.update("""
                        insert into totp_login_challenges
                        (token_hash,user_id,expires_at,attempts_left,remember_session,provider,provider_subject)
                        values (?,?,?,5,?,?,?)
                        """, TotpCrypto.hash(token), id, Timestamp.from(clock.instant().plus(CHALLENGE_LIFETIME)),
                rememberSession, provider == null ? null : provider.name(), subject);
        return token;
    }

    /**
     * A rejected code returns null so its attempt decrement commits with the transaction.
     */
    @Transactional
    public Completion complete(String token, String code, boolean rememberDevice, String priorDevice,
            String userAgent) {
        if (!isDeviceToken(token)) return null;
        String hash = TotpCrypto.hash(token);
        UUID owner = jdbc.query("select user_id from totp_login_challenges where token_hash=?",
                (rs, row) -> rs.getObject(1, UUID.class), hash).stream().findFirst().orElse(null);
        if (owner == null) return null;
        User user = users.findForSessionUpdate(owner)
                .filter(account -> account.isActive() && account.getRole() != Role.DELETED)
                .orElse(null);
        if (user == null) return null;
        Challenge challenge = jdbc.query("""
                select expires_at,attempts_left,remember_session,provider,provider_subject
                from totp_login_challenges where token_hash=?
                """, (rs, row) -> new Challenge(rs.getTimestamp(1).toInstant(), rs.getInt(2),
                rs.getBoolean(3), rs.getString(4), rs.getString(5)), hash).stream().findFirst().orElse(null);
        if (challenge == null || challenge.attempts() == 0 || !clock.instant().isBefore(challenge.expiresAt()))
            return null;
        if (challenge.provider() != null && identities.findUserId(AuthProvider.valueOf(challenge.provider()),
                challenge.subject()).filter(owner::equals).isEmpty()) return null;
        limiter.account(RequestOperation.TOTP_VERIFY, owner.toString());
        Factor factor = factor(owner);
        if (factor == null) return null;
        boolean recovery = isRecoveryCode(code);
        boolean accepted = recovery
                ? consumeRecoveryCode(owner, code)
                : consumeTotp(owner, factor, code);
        if (!accepted) {
            jdbc.update("update totp_login_challenges set attempts_left=attempts_left-1 where token_hash=?", hash);
            return null;
        }
        jdbc.update("delete from totp_login_challenges where token_hash=?", hash);
        return new Completion(user, challenge.rememberSession(),
                rememberDevice && !recovery ?
                        rememberDevice(owner, priorDevice, TrustedDeviceLabel.fromUserAgent(userAgent)) : null,
                challenge.provider() == null ? AuthProvider.LOCAL.name() : challenge.provider(),
                recovery ? "RECOVERY_CODE" : "AUTHENTICATOR");
    }

    @Transactional(readOnly = true)
    public Status status(String email) {
        User user = users.findByEmail(email).orElseThrow(TotpService::unavailable);
        UUID id = user.getUserId();
        Factor factor = factor(id);
        return new Status(crypto.available(), factor != null, user.getPasswordHash() != null,
                jdbc.queryForObject("select count(*) from totp_recovery_codes where user_id=?", Integer.class, id),
                jdbc.query("""
                        select device_id,created_at,expires_at,device_label from totp_trusted_devices
                        where user_id=? and expires_at>? order by created_at desc, device_id
                        """, (rs, row) -> new Device(rs.getObject(1, UUID.class),
                        rs.getTimestamp(2).toInstant(), rs.getTimestamp(3).toInstant(), rs.getString(4)), id, now()));
    }

    @Transactional
    public Enrollment start(String email, UUID sessionId, String sessionCookie, String password, String existingCode) {
        User user = current(email, sessionId, sessionCookie);
        UUID id = user.getUserId();
        limiter.account(RequestOperation.TOTP_SETUP, id.toString());
        requireRecentPrimary(user, sessionId, password);
        if (!crypto.available()) throw unavailable();
        Factor factor = factor(id);
        if (factor != null && !consumeExistingFactor(id, factor, existingCode)) throw invalidCode();
        byte[] secret = crypto.randomBytes(20);
        jdbc.update("""
                insert into totp_enrollments(user_id,encrypted_secret,session_id,expires_at)
                values (?,?,?,?)
                on conflict (user_id) do update set encrypted_secret=excluded.encrypted_secret,
                    session_id=excluded.session_id, expires_at=excluded.expires_at
                """, id, crypto.seal(id, secret), sessionId, Timestamp.from(clock.instant().plus(ENROLLMENT_LIFETIME)));
        String encoded = TotpCrypto.base32(secret);
        String label = java.net.URLEncoder.encode(user.getEmail(), java.nio.charset.StandardCharsets.UTF_8)
                .replace("+", "%20");
        return new Enrollment(encoded, "otpauth://totp/LanguageApp:" + label
                + "?secret=" + encoded + "&issuer=LanguageApp&algorithm=SHA1&digits=6&period=30");
    }

    @Transactional
    public void cancelEnrollment(String email, UUID sessionId, String sessionCookie) {
        UUID id = current(email, sessionId, sessionCookie).getUserId();
        jdbc.update("delete from totp_enrollments where user_id=? and session_id=?", id, sessionId);
    }

    @Transactional
    public FactorChange enable(String email, UUID sessionId, String sessionCookie, String code) {
        User user = current(email, sessionId, sessionCookie);
        UUID id = user.getUserId();
        limiter.account(RequestOperation.TOTP_VERIFY, id.toString());
        PendingEnrollment pending = jdbc.query("""
                select encrypted_secret,session_id,expires_at from totp_enrollments where user_id=?
                """, (rs, row) -> new PendingEnrollment(rs.getBytes(1), rs.getObject(2, UUID.class),
                rs.getTimestamp(3).toInstant()), id).stream().findFirst().orElse(null);
        if (pending == null || !sessionId.equals(pending.sessionId())
                || !clock.instant().isBefore(pending.expiresAt())) throw unavailable();
        Long counter = matchingCounter(id, pending.secret(), -1, code);
        if (counter == null) throw invalidCode();
        boolean replacing = factor(id) != null;
        jdbc.update("""
                insert into totp_factors(user_id,encrypted_secret,last_counter) values (?,?,?)
                on conflict (user_id) do update set encrypted_secret=excluded.encrypted_secret,last_counter=excluded.last_counter
                """, id, pending.secret(), counter);
        clearLoginState(id);
        jdbc.update("delete from email_change_tokens where user_id=?", id);
        List<String> codes = recoveryCodes(id);
        mail.sendTotpSecurityAlert(user.getEmail(),
                replacing ? "a hitelesítő alkalmazást lecserélték" : "bekapcsolták");
        auditTrail.success(id, replacing ? "TOTP_REPLACED" : "TOTP_ENABLED", "ACCOUNT", id,
                Map.of("enabled", replacing), Map.of("enabled", true), null);
        return rotateSession(user, codes);
    }

    @Transactional
    public FactorChange regenerate(String email, UUID sessionId, String sessionCookie, String password, String code) {
        User user = authorizeChange(email, sessionId, sessionCookie, password, code);
        UUID id = user.getUserId();
        List<String> codes = recoveryCodes(id);
        clearLoginState(id);
        mail.sendTotpSecurityAlert(user.getEmail(), "új mentőkódokat készítettek");
        auditTrail.success(id, "TOTP_RECOVERY_CODES_REGENERATED", "ACCOUNT", id, Map.of(), Map.of(), null);
        return rotateSession(user, codes);
    }

    @Transactional
    public FactorChange disable(String email, UUID sessionId, String sessionCookie, String password, String code) {
        User user = authorizeChange(email, sessionId, sessionCookie, password, code);
        deleteFactor(user.getUserId());
        mail.sendTotpSecurityAlert(user.getEmail(), "kikapcsolták");
        auditTrail.success(user.getUserId(), "TOTP_DISABLED", "ACCOUNT", user.getUserId(),
                Map.of("enabled", true), Map.of("enabled", false), null);
        return rotateSession(user, List.of());
    }

    private FactorChange rotateSession(User user, List<String> codes) {
        UUID id = user.getUserId();
        sessions.revokeAllForUser(id);
        var session = sessions.createSession(id);
        var details = org.springframework.security.core.userdetails.User.withUsername(user.getEmail())
                .password(user.getPasswordHash() == null ? "" : user.getPasswordHash())
                .roles(user.getRole().name()).build();
        return new FactorChange(codes, jwt.generateSessionToken(details, session.id()), session.rawToken());
    }

    private void deleteFactor(UUID id) {
        jdbc.update("delete from totp_enrollments where user_id=?", id);
        jdbc.update("delete from totp_factors where user_id=?", id);
    }

    @Transactional
    public void adminRecover(String email, UUID sessionId, String sessionCookie, UUID targetId, String password,
            String code,
            boolean identityVerified, String reason) {
        if (!identityVerified || reason == null || reason.isBlank() || reason.length() > 500)
            throw new BadRequestException("Erősítsd meg a személyazonosság ellenőrzését, és adj rövid indoklást.");
        users.lockAdminMutations();
        User actor = current(email, sessionId, sessionCookie);
        if (actor.getRole() != Role.ADMIN || actor.getUserId().equals(targetId))
            throw new com.languageapp.backend.exception.ForbiddenException(
                    "Másik adminisztrátor végezheti el a helyreállítást.");
        limiter.account(RequestOperation.TOTP_VERIFY, actor.getUserId().toString());
        requireRecentPrimary(actor, sessionId, password);
        Factor actorFactor = factor(actor.getUserId());
        if (actorFactor != null && !consumeTotp(actor.getUserId(), actorFactor, code))
            throw invalidCode();
        User target = users.findForSessionUpdate(targetId)
                .filter(user -> user.isActive() && user.getRole() != Role.DELETED)
                .orElseThrow(TotpService::unavailable);
        Factor targetFactor = factor(targetId);
        if (targetFactor == null)
            throw new BadRequestException("A kiválasztott fiókban nincs aktív kétfaktoros hitelesítés.");
        deleteFactor(targetId);
        sessions.revokeAllForUser(targetId);
        jdbc.update("""
                insert into admin_logs(log_id,admin_id,target_user_id,action_type,details,logged_at)
                values (?,?,?,'TOTP_RECOVERY',?,?)
                """, UUID.randomUUID(), actor.getUserId(), targetId, reason.strip(), now());
        auditTrail.success(actor.getUserId(), "TOTP_RECOVERY", "ACCOUNT", targetId, Map.of("enabled", true),
                Map.of("enabled", false, "identityVerified", true), "ADMIN_RECOVERY");
        mail.sendTotpSecurityAlert(target.getEmail(), "adminisztrátori helyreállítással kikapcsolták");
    }

    @Transactional
    public void revokeDevice(String email, UUID sessionId, String sessionCookie, UUID deviceId) {
        UUID id = current(email, sessionId, sessionCookie).getUserId();
        if (jdbc.update("delete from totp_trusted_devices where user_id=? and device_id=?", id, deviceId) > 0) {
            auditTrail.success(id, "TOTP_TRUSTED_DEVICE_REVOKED", "TRUSTED_DEVICE", deviceId,
                    Map.of("trusted", true), Map.of("trusted", false), null);
        }
    }

    @Transactional
    public void forgetDevice(String token) {
        if (isDeviceToken(token))
            jdbc.update("delete from totp_trusted_devices where token_hash=?", TotpCrypto.hash(token));
    }

    public boolean isEnabled(UUID userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from totp_factors where user_id=?)", Boolean.class, userId));
    }

    /**
     * The caller holds the account lock. Consuming the proof commits with the account change.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void verifyForAccountChange(UUID userId, String code) {
        Factor factor = factor(userId);
        if (factor == null) return;
        if (code == null || code.isBlank())
            throw new BadRequestException("Add meg a hitelesítő alkalmazás kódját vagy egy mentőkódot.");
        limiter.account(RequestOperation.TOTP_VERIFY, userId.toString());
        if (!consumeExistingFactor(userId, factor, code.strip())) throw invalidCode();
    }

    /**
     * Caller holds the account lock and is changing a primary credential or account status.
     */
    @Transactional
    public void clearLoginState(UUID id) {
        jdbc.update("delete from totp_login_challenges where user_id=?", id);
        jdbc.update("delete from totp_trusted_devices where user_id=?", id);
        jdbc.update("delete from totp_enrollments where user_id=?", id);
    }

    private User authorizeChange(String email, UUID sessionId, String sessionCookie, String password, String code) {
        User user = current(email, sessionId, sessionCookie);
        UUID id = user.getUserId();
        limiter.account(RequestOperation.TOTP_VERIFY, id.toString());
        requireRecentPrimary(user, sessionId, password);
        Factor factor = factor(id);
        if (factor == null || !consumeExistingFactor(id, factor, code)) throw invalidCode();
        return user;
    }

    private User current(String email, UUID sessionId, String sessionCookie) {
        return users.findByEmailForAuthentication(email)
                .filter(user -> user.isActive() && user.isVerified() && user.getRole() != Role.DELETED)
                .filter(user -> sessions.findByRawToken(sessionCookie)
                        .filter(session -> session.getRefreshTokenId().equals(sessionId)
                                && session.getUser().getUserId().equals(user.getUserId())
                                && clock.instant().isBefore(session.getExpiryDate())).isPresent())
                .orElseThrow(TotpService::unavailable);
    }

    private void requireRecentPrimary(User user, UUID sessionId, String password) {
        if (user.getPasswordHash() != null) {
            if (password == null || password.length() > 200 || !passwords.matches(password, user.getPasswordHash()))
                throw new BadRequestException("Add meg a jelenlegi jelszavadat.");
            return;
        }
        Boolean fresh = jdbc.queryForObject("""
                        select exists(select 1 from refresh_tokens where refresh_token_id=? and user_id=? and created_at>?)
                        """, Boolean.class, sessionId, user.getUserId(),
                Timestamp.from(clock.instant().minus(CHALLENGE_LIFETIME)));
        if (!Boolean.TRUE.equals(fresh)) throw new BadRequestException("Jelentkezz be újra a közösségi fiókoddal.");
    }

    private Factor factor(UUID id) {
        return jdbc.query("""
                        select encrypted_secret,last_counter from totp_factors where user_id=?
                        """, (rs, row) -> new Factor(rs.getBytes(1), rs.getLong(2)),
                id).stream().findFirst().orElse(null);
    }

    private Long matchingCounter(UUID id, byte[] encryptedSecret, long lastCounter, String code) {
        if (code == null || !code.matches("[0-9]{6}")) return null;
        byte[] secret = crypto.open(id, encryptedSecret);
        long current = clock.instant().getEpochSecond() / 30;
        try {
            for (long counter = current - 1; counter <= current + 1; counter++) {
                if (counter > lastCounter && TotpCrypto.code(secret, counter).equals(code)) return counter;
            }
            return null;
        } finally {
            java.util.Arrays.fill(secret, (byte) 0);
        }
    }

    private boolean consumeTotp(UUID id, Factor factor, String code) {
        Long counter = matchingCounter(id, factor.secret(), factor.lastCounter(), code);
        return counter != null &&
                jdbc.update("update totp_factors set last_counter=? where user_id=? and last_counter<?",
                        counter, id, counter) == 1;
    }

    private boolean consumeExistingFactor(UUID id, Factor factor, String code) {
        return isRecoveryCode(code) ? consumeRecoveryCode(id, code) : consumeTotp(id, factor, code);
    }

    private boolean consumeRecoveryCode(UUID id, String code) {
        boolean consumed = jdbc.update("delete from totp_recovery_codes where user_id=? and code_hash=?",
                id, TotpCrypto.hash(code.toUpperCase(java.util.Locale.ROOT))) == 1;
        if (consumed) {
            auditTrail.success(id, "TOTP_RECOVERY_CODE_USED", "ACCOUNT", id, Map.of(), Map.of(), null);
        }
        return consumed;
    }

    private List<String> recoveryCodes(UUID id) {
        jdbc.update("delete from totp_recovery_codes where user_id=?", id);
        var codes = new ArrayList<String>(10);
        for (int i = 0; i < 10; i++) {
            String code = TotpCrypto.base32(crypto.randomBytes(12));
            jdbc.update("insert into totp_recovery_codes(user_id,code_hash) values (?,?)", id, TotpCrypto.hash(code));
            codes.add(code);
        }
        return List.copyOf(codes);
    }

    private String rememberDevice(UUID id, String priorDevice, String label) {
        if (isDeviceToken(priorDevice))
            jdbc.update("delete from totp_trusted_devices where user_id=? and token_hash=?", id,
                    TotpCrypto.hash(priorDevice));
        jdbc.update("""
                delete from totp_trusted_devices where user_id=? and device_id in (
                    select device_id from totp_trusted_devices where user_id=?
                    order by created_at desc, device_id offset ?)
                """, id, id, MAX_DEVICES - 1);
        String token = crypto.randomToken();
        UUID deviceId = UUID.randomUUID();
        jdbc.update(
                "insert into totp_trusted_devices(device_id,user_id,token_hash,created_at,expires_at,device_label) " +
                        "values (?,?,?,?,?,?)",
                deviceId, id, TotpCrypto.hash(token), now(), Timestamp.from(clock.instant().plus(DEVICE_LIFETIME)),
                label);
        auditTrail.success(id, "TOTP_TRUSTED_DEVICE_ADDED", "TRUSTED_DEVICE", deviceId,
                Map.of("trusted", false), Map.of("trusted", true), null);
        return token;
    }

    private Timestamp now() {
        return Timestamp.from(clock.instant());
    }

    private static boolean isDeviceToken(String token) {
        return token != null && token.matches("[A-Za-z0-9_-]{43}");
    }

    private static boolean isRecoveryCode(String code) {
        return code != null && code.matches("[a-zA-Z2-7]{20}");
    }

    public static BadRequestException invalidCode() {
        return new BadRequestException(
                "A kód hibás, lejárt vagy már felhasználták. Szükség esetén kezdd újra a belépést.");
    }

    private static BadRequestException unavailable() {
        return new BadRequestException("A kétfaktoros művelet nem érhető el. Jelentkezz be újra, majd próbáld meg.");
    }
}
