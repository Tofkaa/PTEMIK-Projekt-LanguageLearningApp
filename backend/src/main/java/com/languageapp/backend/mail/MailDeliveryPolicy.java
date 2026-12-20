package com.languageapp.backend.mail;

import com.languageapp.backend.entity.*;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;

/**
 * Mirrors current token validity; no transport call is made inside this short read transaction.
 */
@Service
@RequiredArgsConstructor
public class MailDeliveryPolicy {
    public record Validity(Instant expires, String reference) {
    }

    private final UserRepository users;
    private final VerificationTokenRepository verification;
    private final PasswordResetTokenRepository resets;
    private final AccountDeletionTokenRepository deletions;
    private final EmailChangeTokenRepository changes;
    private final OAuthLinkIntentRepository links;
    private final RefreshTokenRepository sessions;
    private final Clock clock;

    @Transactional(readOnly = true)
    public boolean ownerUsable(UUID owner) {
        return users.findById(owner).filter(u -> u.isActive() && u.getRole() != Role.DELETED).isPresent();
    }

    @Transactional(readOnly = true)
    public Optional<Validity> resolve(UUID owner, MailKind kind, MailPayload payload) {
        User user = users.findById(owner).filter(u -> u.isActive() && u.getRole() != Role.DELETED).orElse(null);
        if (user == null) return Optional.empty();
        Instant now = clock.instant();
        String secret = payload.validationSecret();
        if (!kind.notice() && kind != MailKind.EMAIL_CHANGE_OTP &&
                !user.getEmail().equalsIgnoreCase(payload.recipient())) return Optional.empty();
        Optional<Validity> valid = switch (kind) {
            case VERIFICATION -> verification.findByToken(secret)
                    .filter(t -> !user.isVerified() && t.getUser().getUserId().equals(owner))
                    .map(t -> new Validity(t.getExpiryDate(), t.getTokenId().toString()));
            case PASSWORD_RESET -> resets.findByToken(secret).filter(t -> t.getUser().getUserId().equals(owner))
                    .map(t -> new Validity(t.getExpiryDate(), t.getTokenId().toString()));
            case ACCOUNT_DELETION -> deletions.findById(owner).filter(t -> equal(t.getTokenHash(), hash(secret)) &&
                            equal(t.getAccountFingerprint(),
                                    hash(user.getEmail() + "\n" + user.getAuthProvider() + "\n" + user.getProviderId() + "\n" +
                                            user.getPasswordHash()))
                            && sessions.findByTokenHash(t.getSessionHash())
                            .filter(s -> s.getUser().getUserId().equals(owner) && now.isBefore(s.getExpiryDate())).isPresent())
                    .map(t -> new Validity(t.getExpiresAt(), t.getTokenHash()));
            case EMAIL_CHANGE_OTP -> changes.findByUser_UserId(owner)
                    .filter(t -> t.getFailedAttempts() < 5 && equal(t.getOtpCode(), secret) &&
                            t.getNewEmail().equalsIgnoreCase(payload.recipient()))
                    .map(t -> new Validity(t.getExpiryDate(), t.getId().toString()));
            case EMAIL_CHANGE_NOTICE ->
                    changes.findByUser_UserId(owner).filter(t -> t.getNewEmail().equalsIgnoreCase(secret))
                            .map(t -> new Validity(now.plusSeconds(604800), t.getId().toString()));
            case OAUTH_LINK_OTP -> links.findById(owner)
                    .filter(t -> user.isVerified() && t.getFailedAttempts() < 5 && equal(t.getCodeHash(), hash(secret))
                            && equal(t.getFingerprint(),
                            hash(user.getEmail() + "\n" + user.getPasswordHash() + "\n" + user.getAuthProvider() +
                                    "\n" + user.getProviderId()))
                            && sessions.findById(t.getSessionId()).filter(s -> s.getUser().getUserId().equals(owner) &&
                            equal(s.getTokenHash(), t.getSessionHash()) && now.isBefore(s.getExpiryDate())).isPresent())
                    .map(t -> new Validity(t.getExpiresAt(), t.getRequestId().toString()));
            case OAUTH_LINK_NOTICE -> links.findById(owner).filter(t -> t.getConfirmedAt() != null)
                    .map(t -> new Validity(now.plusSeconds(604800), t.getRequestId().toString()));
            case TOTP_NOTICE -> Optional.of(new Validity(now.plusSeconds(86400), secret));
        };
        return valid.filter(value -> now.isBefore(value.expires()));
    }

    private static boolean equal(String a, String b) {
        return a != null && b != null &&
                MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static String hash(String value) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable.");
        }
    }
}
