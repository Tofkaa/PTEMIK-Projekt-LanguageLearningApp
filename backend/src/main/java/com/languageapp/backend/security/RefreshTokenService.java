package com.languageapp.backend.security;

import com.languageapp.backend.entity.RefreshToken;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.exception.ResourceNotFoundException;
import com.languageapp.backend.repository.RefreshTokenRepository;
import com.languageapp.backend.repository.UserRepository;
import com.languageapp.backend.service.AuditTrail;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.temporal.ChronoUnit;
import java.time.Clock;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Service responsible for managing the lifecycle of refresh tokens.
 * <p>
 * Handles secure token generation, cryptographic hashing (SHA-256),
 * validation, and revocation of sessions.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RefreshTokenService {
    private final Clock clock;

    private final RefreshTokenRepository refreshTokenRepository;
    private final UserRepository userRepository;
    private final AuditTrail auditTrail;

    @Value("${jwt.refresh.expiration}")
    private Long refreshTokenDurationMs;

    /**
     * Creates a cryptographically secure refresh token for the specified user.
     * Each login creates an independent session; other devices remain signed in.
     *
     * @param userId the UUID of the user
     * @return the raw, unhashed refresh token (to be sent via HTTP-only cookie)
     * @throws ResourceNotFoundException if the user does not exist in the database
     */
    @Transactional
    public String createRefreshToken(UUID userId) {
        return createSession(userId).rawToken();
    }

    public record Session(UUID id, String rawToken) {
    }

    /**
     * The persisted token ID is stable across refreshes and safe to include in signed JWTs.
     */
    @Transactional
    public Session createSession(UUID userId) {
        log.debug("auth.session.creating");

        User user = userRepository.findForSessionUpdate(userId)
                .orElseThrow(() -> {
                    log.error("auth.session.account_missing");
                    return new ResourceNotFoundException("No user found for token generation.");
                });

        if (!user.isActive() || user.getRole() == com.languageapp.backend.enums.Role.DELETED)
            throw new BadRequestException("Session unavailable, please log in again.");

        String rawToken = UUID.randomUUID().toString() + "-" + UUID.randomUUID().toString();

        RefreshToken refreshToken = new RefreshToken();
        refreshToken.setUser(user);
        refreshToken.setExpiryDate(clock.instant().plus(refreshTokenDurationMs, ChronoUnit.MILLIS));

        // Csak a hash-t mentjük!
        refreshToken.setTokenHash(hashToken(rawToken));

        refreshTokenRepository.save(refreshToken);

        log.info("auth.session.created");
        return new Session(refreshToken.getRefreshTokenId(), rawToken);
    }

    /**
     * Verifies if the provided refresh token is still valid (not expired).
     * Expired records are rejected without writing from a read-only refresh transaction.
     *
     * @param token the {@link RefreshToken} entity to check
     * @return the valid {@link RefreshToken}
     * @throws BadRequestException if the token has expired
     */
    @Transactional(readOnly = true)
    public RefreshToken verifyExpiration(RefreshToken token) {
        if (!clock.instant().isBefore(token.getExpiryDate())) {
            log.warn("auth.session.expired");

            throw new BadRequestException("Session expired, please log in again.");
        }
        return token;
    }

    /**
     * Finds a refresh token in the database by its raw string value.
     * The raw token is hashed before querying the database to ensure security.
     *
     * @param rawToken the raw token string provided by the client
     * @return an {@link Optional} containing the token entity if found
     */
    public Optional<RefreshToken> findByRawToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > 256) return Optional.empty();
        log.debug("Searching for refresh token by hash in database.");
        return refreshTokenRepository.findByTokenHash(hashToken(rawToken));
    }

    /**
     * Indexed primary-key lookup; never trust a JWT subject without its live session.
     */
    @Transactional(readOnly = true)
    public boolean isSessionActive(UUID sessionId, String email) {
        return sessionId != null && refreshTokenRepository.isSessionActive(sessionId, email, clock.instant());
    }

    /**
     * Deletes the refresh token from the DataBase.
     *
     * @param rawToken the token to be deleted
     */
    @Transactional
    public String deleteByRawToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > 256)
            return "Unknown user (deleted/expired token)";
        String hash = hashToken(rawToken);
        // Use the same lock order as factor changes, which also remove session-bound enrollments.
        return refreshTokenRepository.findOwnerByTokenHash(hash).flatMap(userRepository::findForSessionUpdate)
                .map(user -> {
                    if (refreshTokenRepository.revokeByTokenHash(hash) > 0) {
                        auditTrail.success(user.getUserId(), "LOGOUT", "ACCOUNT", user.getUserId(), Map.of(), Map.of(),
                                null);
                    }
                    log.debug("auth.session.deleted");
                    return user.getEmail();
                }).orElse("Unknown user (deleted/expired token)");
    }

    /**
     * Revoke every refresh session atomically with a password-reset transaction.
     */
    @Transactional
    public void revokeAllForUser(UUID userId) {
        refreshTokenRepository.deleteByUserUserId(userId);
    }

    /**
     * Generates a one-way SHA-256 hash of the provided token string.
     *
     * @param token the raw token string
     * @return the Base64 encoded SHA-256 hash
     */
    private String hashToken(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] encodedhash = digest.digest(token.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(encodedhash);
        } catch (NoSuchAlgorithmException e) {
            com.languageapp.backend.observability.SafeDiagnostics.failure(log, "crypto.digest.unavailable", e);
            throw new IllegalStateException("Critical server error while securing the token.", e);
        }
    }
}
