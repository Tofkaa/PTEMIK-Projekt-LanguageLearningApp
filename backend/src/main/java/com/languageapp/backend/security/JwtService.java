package com.languageapp.backend.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;

import jakarta.annotation.PostConstruct;

import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.time.Clock;
import java.time.Instant;

/**
 * Service responsible for JSON Web Token (JWT) operations.
 * <p>
 * Handles the creation, parsing, validation, and cryptographic
 * signing of stateless access tokens used for API authentication.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JwtService {
    private final Clock clock;

    @Value("${jwt.secret}")
    private String secretKey;

    private SecretKey signingKey;

    @Value("${jwt.expiration}")
    private String configuredExpiration;

    private long jwtExpiration;

    /**
     * Validate once at startup; never include the supplied secret in an exception.
     */
    @PostConstruct
    void initializeSigningKey() {
        if (configuredExpiration == null || !configuredExpiration.matches("[0-9]+")) {
            throw new IllegalStateException("JWT_ACCESS_TOKEN_TTL_MS must be a positive integer in milliseconds.");
        }
        try {
            jwtExpiration = Long.parseLong(configuredExpiration);
        } catch (NumberFormatException invalid) {
            throw new IllegalStateException("JWT_ACCESS_TOKEN_TTL_MS must be a positive integer in milliseconds.");
        }
        if (jwtExpiration <= 0) {
            throw new IllegalStateException("JWT_ACCESS_TOKEN_TTL_MS must be a positive integer in milliseconds.");
        }
        if (secretKey == null || secretKey.isBlank()) {
            throw new IllegalStateException(
                    "JWT_SECRET is required: provide a Base64-encoded random key of at least 32 bytes.");
        }
        byte[] bytes;
        try {
            bytes = java.util.Base64.getDecoder().decode(secretKey.strip());
        } catch (IllegalArgumentException invalidEncoding) {
            throw new IllegalStateException("JWT_SECRET must be valid Base64 encoding of at least 32 random bytes.");
        }
        if (bytes.length < 32) {
            throw new IllegalStateException("JWT_SECRET must decode to at least 32 random bytes.");
        }
        signingKey = Keys.hmacShaKeyFor(bytes);
    }

    /**
     * Generates a JWT access token for the given user.
     *
     * @param userDetails the authenticated user details
     * @return a signed JWT token string
     */
    public String generateToken(UserDetails userDetails) {
        return generateToken(new HashMap<>(), userDetails);
    }

    public String generateSessionToken(UserDetails userDetails, UUID sessionId) {
        if (sessionId == null) throw new IllegalArgumentException("A persisted session ID is required.");
        return generateToken(new HashMap<>(Map.of("sid", sessionId.toString())), userDetails);
    }

    /**
     * Legacy sid-less tokens deliberately cannot authenticate protected APIs.
     */
    public UUID extractSessionId(String token) {
        String sid = extractClaim(token, claims -> claims.get("sid", String.class));
        try {
            if (sid == null) return null;
            UUID id = UUID.fromString(sid);
            return id.toString().equals(sid) ? id : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    /**
     * Generates a JWT access token with additional custom claims.
     * Automatically injects the user's primary role into the claims.
     *
     * @param extraClaims additional claims to include in the token payload
     * @param userDetails the authenticated user details
     * @return a signed JWT token string
     */
    public String generateToken(Map<String, Object> extraClaims, UserDetails userDetails) {
        log.debug("Generating JWT access token.");

        // Add the user's primary authority (role) to the token payload
        extraClaims.put("role", userDetails.getAuthorities().iterator().next().getAuthority());

        Instant now = clock.instant();
        String token = Jwts.builder()
                .claims(extraClaims)
                .subject(userDetails.getUsername())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusMillis(jwtExpiration)))
                .signWith(getSigningKey())
                .compact();

        log.debug("JWT access token generated.");
        return token;
    }

    /**
     * Extracts the subject (username/email) from the token payload.
     *
     * @param token the JWT string
     * @return the extracted username
     */
    public String extractUsername(String token) {
        return extractClaim(token, Claims::getSubject);
    }

    /**
     * Validates the token against the user details and checks its expiration.
     *
     * @param token       the JWT string
     * @param userDetails the expected user details
     * @return true if the token is valid and belongs to the user, false otherwise
     */
    public boolean isTokenValid(String token, UserDetails userDetails) {
        try {
            final String username = extractUsername(token);
            boolean isValid = username.equals(userDetails.getUsername()) && !isTokenExpired(token);

            if (!isValid) {
                log.warn("JWT subject validation failed.");
            }
            return isValid;
        } catch (Exception e) {
            log.error("JWT validation could not complete.");
            return false;
        }
    }

    /**
     * Checks if the given token has expired.
     *
     * @param token the JWT string
     * @return true once the expiration instant is reached
     */
    private boolean isTokenExpired(String token) {
        return !clock.instant().isBefore(extractExpiration(token).toInstant());
    }

    /**
     * Extracts the expiration date from the token.
     *
     * @param token the JWT string
     * @return the expiration {@link Date}
     */
    public java.time.Instant expiresAt(String token) {
        return extractExpiration(token).toInstant();
    }

    private Date extractExpiration(String token) {
        return extractClaim(token, Claims::getExpiration);
    }

    /**
     * Generic method to extract a specific claim from the token payload.
     *
     * @param token          the JWT string
     * @param claimsResolver a function to extract the desired claim type
     * @param <T>            the type of the claim
     * @return the extracted claim value
     */
    private <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        final Claims claims = extractAllClaims(token);
        return claimsResolver.apply(claims);
    }

    /**
     * Parses the token and extracts all claims.
     * Cryptographically verifies the signature before parsing.
     *
     * @param token the JWT string
     * @return the verified {@link Claims} payload
     * @throws JwtException if the token is invalid, tampered with, or expired
     */
    private Claims extractAllClaims(String token) {
        try {
            return Jwts.parser()
                    .clock(() -> Date.from(clock.instant()))
                    .verifyWith(getSigningKey())
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
        } catch (ExpiredJwtException e) {
            log.warn("JWT token expired.");
            throw e; // Rethrow to be handled by the security filter
        } catch (JwtException e) {
            log.warn("JWT token rejected.");
            throw e; // Rethrow to be handled by the security filter
        }
    }

    /**
     * Returns the signing key validated during startup.
     *
     * @return the HMAC SHA signing key
     */
    private SecretKey getSigningKey() {
        // Standalone unit tests may construct this service without Spring lifecycle callbacks.
        if (signingKey == null) initializeSigningKey();
        return signingKey;
    }
}
