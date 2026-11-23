package com.languageapp.backend.security;

import com.languageapp.backend.dto.request.LoginRequest;
import com.languageapp.backend.dto.request.RegisterRequest;
import com.languageapp.backend.dto.response.AuthResponse;
import com.languageapp.backend.entity.Course;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.entity.VerificationToken;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.repository.CourseRepository;
import com.languageapp.backend.repository.PasswordResetTokenRepository;
import com.languageapp.backend.repository.UserRepository;
import com.languageapp.backend.repository.VerificationTokenRepository;
import com.languageapp.backend.service.EmailService;
import com.languageapp.backend.service.AuditTrail;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;
import java.time.Clock;
import java.time.temporal.ChronoUnit;

/**
 * Service responsible for user authentication and registration logic.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthenticationService {
    private final com.languageapp.backend.service.CourseAccess courseAccess;
    private final Clock clock;

    private final UserRepository userRepository;
    private final VerificationTokenRepository verificationTokenRepository;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;
    private final AuthenticationManager authenticationManager;
    private final EmailService emailService;
    private final CourseRepository courseRepository;
    private final TotpService totp;
    private final AuditTrail auditTrail;

    public record AuthResult(AuthResponse responseDto, String refreshToken) {
        @Override
        public String toString() {
            return "AuthResult[redacted]";
        }
    }

    public record TotpLogin(AuthResult result, boolean rememberSession, String deviceToken) {
        @Override
        public String toString() {
            return "TotpLogin[redacted]";
        }
    }

    @Transactional
    public AuthResult register(RegisterRequest request) {
        request.setEmail(IdentityKeys.email(request.getEmail()));
        PasswordPolicy.require(request.getPassword());
        log.info("auth.registration.requested");
        if (request.getRole() != null && request.getRole() != Role.STUDENT && request.getRole() != Role.TEACHER)
            throw new BadRequestException("Csak diák- vagy tanárfiók regisztrálható.");

        String encodedPassword = passwordEncoder.encode(request.getPassword());
        userRepository.lockIdentityAllocation();
        if (userRepository.findByEmail(request.getEmail()).isPresent()) {
            log.warn("auth.registration.duplicate");
            throw new BadRequestException("This email already exists!");
        }

        User user = new User();
        user.setEmail(request.getEmail());
        user.setPasswordHash(encodedPassword);
        user.setName(request.getName().trim());
        user.setVerified(false);

        if (request.getPreferredDifficulty() != null && !request.getPreferredDifficulty().isBlank()) {
            try {
                user.setPreferredDifficulty(com.languageapp.backend.enums.DifficultyLevel.valueOf(
                        request.getPreferredDifficulty().toUpperCase()));
            } catch (IllegalArgumentException e) {
                user.setPreferredDifficulty(com.languageapp.backend.enums.DifficultyLevel.DYNAMIC);
            }
        } else {
            user.setPreferredDifficulty(com.languageapp.backend.enums.DifficultyLevel.DYNAMIC);
        }

        user.setRole(request.getRole() != null ? request.getRole() : Role.STUDENT);
        log.info("auth.registration.creating");

        if (Boolean.TRUE.equals(request.getAcceptTerms())) {
            user.setTermsAcceptedAt(clock.instant());
        }

        user.setFriendCode(IdentityKeys.friendCode(userRepository));
        user.setUserTag(IdentityKeys.tag(userRepository, user.getName()));

        Course defaultCourse = com.languageapp.backend.service.CourseSelection.selectable(
                courseRepository, request.getCourseId(), request.getCourseCode());
        user.setActiveCourse(defaultCourse);

        userRepository.save(user);
        userRepository.flush();
        courseAccess.requireLearning(user.getUserId(), defaultCourse.getCourseId(), true);
        log.info("auth.registration.saved");

        String tokenStr = UUID.randomUUID().toString();
        VerificationToken verificationToken = new VerificationToken();
        verificationToken.setToken(tokenStr);
        verificationToken.setUser(user);
        verificationToken.setExpiryDate(clock.instant().plus(24, ChronoUnit.HOURS));
        verificationTokenRepository.save(verificationToken);

        String verificationRecipient = user.getEmail();
        String verificationName = user.getName();
        emailService.sendVerificationEmail(verificationRecipient, verificationName, tokenStr);


        UserDetails userDetails = org.springframework.security.core.userdetails.User.builder()
                .username(user.getEmail())
                .password(user.getPasswordHash())
                .authorities("ROLE_" + user.getRole().name())
                .build();

        user.setLastLogin(clock.instant());
        userRepository.save(user);
        auditTrail.success(user.getUserId(), "ACCOUNT_REGISTERED", "ACCOUNT", user.getUserId(),
                Map.of(), Map.of("role", user.getRole().name(), "verified", false, "provider", "LOCAL"), null);

        var session = refreshTokenService.createSession(user.getUserId());
        String jwtToken = jwtService.generateSessionToken(userDetails, session.id());
        String refreshToken = session.rawToken();

        AuthResponse response = new AuthResponse(
                jwtToken,
                user.getUserId(),
                user.getName(),
                user.getEmail(),
                user.getRole(),
                user.getUserTag(),
                user.getFriendCode(),
                user.isVerified(),
                user.getActiveCourse().getCourseId(),
                user.getActiveCourse().getLanguageCode()
        );

        log.info("auth.tokens.created");
        return new AuthResult(response, refreshToken);
    }

    /**
     * Verifies the user's email using the provided token.
     */
    @Transactional
    public void verifyEmail(String token) {
        // Resolve only the ID before the shared user lock; do not cache a stale User via the token relation.
        UUID userId = verificationTokenRepository.findUserIdByToken(token)
                .orElseThrow(() -> new BadRequestException("Érvénytelen vagy lejárt token!"));
        User user = userRepository.findForSessionUpdate(userId)
                .filter(account -> account.isActive() && account.getRole() != Role.DELETED)
                .orElseThrow(() -> new BadRequestException("Érvénytelen vagy lejárt token!"));
        // Another consumer/deletion may have committed while this request waited for the user lock.
        VerificationToken verificationToken = verificationTokenRepository.findByToken(token)
                .orElseThrow(() -> new BadRequestException("Érvénytelen vagy lejárt token!"));

        if (!clock.instant().isBefore(verificationToken.getExpiryDate())) {
            throw new BadRequestException("A megerősítő link lejárt. Kérlek, igényelj újat a profilodban.");
        }

        boolean wasVerified = user.isVerified();
        user.setVerified(true);
        userRepository.save(user);

        verificationTokenRepository.delete(verificationToken);
        if (!wasVerified) {
            auditTrail.success(userId, "ACCOUNT_EMAIL_VERIFIED", "ACCOUNT", userId,
                    Map.of("verified", false), Map.of("verified", true), null);
        }
        log.info("auth.email.verified");
    }

    /**
     * Starts the password reset process.
     */
    @Transactional
    public void requestPasswordReset(String email) {
        log.info("auth.reset.requested");

        userRepository.findByEmailForAuthentication(IdentityKeys.email(email))
                .filter(user -> user.isActive() && user.getRole() != Role.DELETED).ifPresent(user -> {
                    // Delete previous tokens
                    passwordResetTokenRepository.deleteByUser_UserId(user.getUserId());

                    // New token with 1 hour lifetime
                    String tokenStr = UUID.randomUUID().toString();
                    com.languageapp.backend.entity.PasswordResetToken resetToken =
                            new com.languageapp.backend.entity.PasswordResetToken();
                    resetToken.setToken(tokenStr);
                    resetToken.setUser(user);
                    resetToken.setExpiryDate(clock.instant().plus(1, ChronoUnit.HOURS));

                    passwordResetTokenRepository.save(resetToken);

                    // Queue the encrypted intent inside this transaction; SMTP only sees committed rows.
                    String recipient = user.getEmail();
                    emailService.sendPasswordResetEmail(recipient, tokenStr);
                    log.info("auth.reset.queued");
                });

        // No exception, if the email does not exist
    }

    /**
     * Sets the new password based on the token
     */
    @Transactional
    public void resetPassword(String token, String newPassword) {
        // Lock the user before loading mutable state; login uses the same lock before credential checks.
        // The second token lookup occurs after the lock, so concurrent consumption cannot reuse stale state.
        UUID userId = passwordResetTokenRepository.findUserIdByToken(token)
                .orElseThrow(() -> new BadRequestException("Érvénytelen vagy már felhasznált token!"));
        User user = userRepository.findForSessionUpdate(userId)
                .filter(account -> account.isActive() && account.getRole() != Role.DELETED)
                .orElseThrow(() -> new BadRequestException("Érvénytelen vagy már felhasznált token!"));
        com.languageapp.backend.entity.PasswordResetToken resetToken = passwordResetTokenRepository.findByToken(token)
                .orElseThrow(() -> new BadRequestException("Érvénytelen vagy már felhasznált token!"));

        if (!clock.instant().isBefore(resetToken.getExpiryDate())) {
            // Expired records are removed independently by the cleanup job, not this rolled-back request.
            throw new BadRequestException("A jelszóvisszaállító link lejárt. Kérlek, igényelj újat.");
        }

        PasswordPolicy.require(newPassword);
        if (passwordEncoder.matches(newPassword, user.getPasswordHash())) {
            throw new BadRequestException("Az új jelszó nem lehet azonos a jelenlegi jelszavaddal!");
        }

        user.setPasswordHash(passwordEncoder.encode(newPassword));
        userRepository.save(user);

        // Delete token to make sure it can not be used again
        passwordResetTokenRepository.delete(resetToken);

        // Security step: log out all sessions
        refreshTokenService.revokeAllForUser(user.getUserId());
        totp.clearLoginState(user.getUserId());
        auditTrail.success(userId, "PASSWORD_RESET_COMPLETED", "ACCOUNT", userId, Map.of(), Map.of(), null);
        log.info("auth.reset.completed");
    }

    @Transactional
    public AuthResult authenticate(LoginRequest request) {
        return authenticate(request, null);
    }

    @Transactional
    public AuthResult authenticate(LoginRequest request, String trustedDevice) {
        request.setEmail(IdentityKeys.email(request.getEmail()));
        log.info("auth.login.requested");

        User user = userRepository.findByEmailForAuthentication(request.getEmail()).orElse(null);

        authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(
                        request.getEmail(),
                        request.getPassword()
                )
        );

        // Unknown accounts still go through the DAO provider's password-timing protection.
        if (user == null)
            throw new org.springframework.security.authentication.BadCredentialsException("Invalid login credentials.");

        String challenge = totp.challenge(user, request.isRememberMe(), trustedDevice, null, null);
        if (challenge != null) return new AuthResult(AuthResponse.secondFactor(challenge), null);
        return issueSession(user, "LOGIN_PASSWORD", Map.of("provider", "LOCAL"));
    }

    @Transactional
    public TotpLogin completeTotp(String challenge, String code, boolean rememberDevice, String priorDevice,
            String userAgent) {
        var completion = totp.complete(challenge, code, rememberDevice, priorDevice, userAgent);
        if (completion == null) return null;
        return new TotpLogin(issueSession(completion.user(), "LOGIN_TOTP",
                Map.of("provider", completion.provider(), "factor", completion.factor())),
                completion.rememberSession(), completion.deviceToken());
    }

    private AuthResult issueSession(User user, String action, Map<String, String> method) {
        user.setLastLogin(clock.instant());
        userRepository.save(user);

        UserDetails userDetails = org.springframework.security.core.userdetails.User.withUsername(user.getEmail())
                .password(user.getPasswordHash() == null ? "" : user.getPasswordHash())
                .authorities("ROLE_" + user.getRole().name()).build();

        var session = refreshTokenService.createSession(user.getUserId());
        String jwtToken = jwtService.generateSessionToken(userDetails, session.id());
        String refreshToken = session.rawToken();
        auditTrail.success(user.getUserId(), action, "ACCOUNT", user.getUserId(), Map.of(), method, null);

        AuthResponse response = new AuthResponse(
                jwtToken,
                user.getUserId(),
                user.getName(),
                user.getEmail(),
                user.getRole(),
                user.getUserTag(),
                user.getFriendCode(),
                user.isVerified(),
                user.getActiveCourse().getCourseId(),
                user.getActiveCourse().getLanguageCode()
        );

        log.info("auth.login.completed");
        return new AuthResult(response, refreshToken);
    }

    @Transactional
    public String logout(String rawRefreshToken) {
        return refreshTokenService.deleteByRawToken(rawRefreshToken);
    }

    @Transactional
    public void logout(String rawRefreshToken, String deviceToken) {
        if (rawRefreshToken != null && !rawRefreshToken.isBlank()) logout(rawRefreshToken);
        totp.forgetDevice(deviceToken);
    }

    @Transactional(readOnly = true)
    public AuthResponse refreshToken(String rawRefreshToken) {
        log.info("Attempting to refresh access token...");

        return refreshTokenService.findByRawToken(rawRefreshToken)
                .map(refreshTokenService::verifyExpiration)
                .map(session -> {
                    User user = session.getUser();
                    if (!user.isActive() || user.getRole() == Role.DELETED)
                        throw new BadRequestException("Session unavailable, please log in again.");
                    UserDetails userDetails = org.springframework.security.core.userdetails.User.builder()
                            .username(user.getEmail())
                            .password(user.getPasswordHash())
                            .authorities("ROLE_" + user.getRole().name())
                            .build();

                    String newAccessToken = jwtService.generateSessionToken(userDetails, session.getRefreshTokenId());
                    log.info("auth.refresh.completed");

                    return new AuthResponse(
                            newAccessToken,
                            user.getUserId(),
                            user.getName(),
                            user.getEmail(),
                            user.getRole(),
                            user.getUserTag(),
                            user.getFriendCode(),
                            user.isVerified(),
                            user.getActiveCourse().getCourseId(),
                            user.getActiveCourse().getLanguageCode()
                    );
                })
                .orElseThrow(() -> {
                    log.warn("Refresh token validation failed: Token not found or invalid hash.");
                    return new BadRequestException("An error occurred, please login again.");
                });
    }

}
