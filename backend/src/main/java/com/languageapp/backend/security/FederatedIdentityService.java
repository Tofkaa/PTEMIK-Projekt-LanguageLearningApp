package com.languageapp.backend.security;

import com.languageapp.backend.entity.*;
import com.languageapp.backend.enums.*;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.service.AuditTrail;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.*;

@Service
@RequiredArgsConstructor
public class FederatedIdentityService {
    private final com.languageapp.backend.service.CourseAccess courseAccess;
    private final UserRepository users;
    private final OAuthIdentityRepository identities;
    private final CourseRepository courses;
    private final RefreshTokenService sessions;
    private final JwtService jwt;
    private final Clock clock;

    public record Binding(UUID userId, AuthProvider provider, String subject) implements java.io.Serializable {
    }

    private final TotpService totp;
    private final AuditTrail auditTrail;

    public record Login(String accessToken, String refreshToken, String totpChallenge) {
        @Override
        public String toString() {
            return "Login[redacted]";
        }
    }

    /**
     * Provider IO finishes before entering this short transaction. No email-based account linking.
     */
    @Transactional
    public Binding bind(OAuthClaims claims) {
        if (claims.provider() != AuthProvider.GOOGLE && claims.provider() != AuthProvider.DISCORD)
            throw OAuthClaims.failure("identity_unavailable");
        // One provider identity cannot be enrolled twice, including across application instances.
        identities.lockIdentity("oauth:" + claims.provider().name() + ":" + claims.subject());
        Optional<UUID> linked = identities.findUserId(claims.provider(), claims.subject());
        if (linked.isPresent()) {
            User user = active(linked.get());
            return binding(user, claims);
        }
        List<UUID> legacy = users.findLegacyOAuthIds(claims.provider(), claims.subject(), PageRequest.of(0, 2));
        if (legacy.size() > 1) throw OAuthClaims.failure("identity_unavailable");
        User user;
        if (!legacy.isEmpty()) {
            user = active(legacy.getFirst());
            // Recheck after waiting: account deletion/profile operations may have invalidated legacy evidence.
            if (user.getAuthProvider() != claims.provider() || !claims.subject().equals(user.getProviderId()))
                throw OAuthClaims.failure("identity_unavailable");
        } else {
            users.lockIdentityAllocation();
            if (users.existsByEmailIgnoreCase(IdentityKeys.email(claims.email())))
                throw OAuthClaims.failure("email_in_use");
            user = new User();
            user.setEmail(IdentityKeys.email(claims.email()));
            user.setName(claims.name().trim());
            user.setAuthProvider(claims.provider());
            user.setProviderId(claims.subject());
            user.setRole(Role.STUDENT);
            user.setPreferredDifficulty(DifficultyLevel.DYNAMIC);
            user.setVerified(true);
            user.setActiveCourse(courses.findFirstByDefaultCourseTrueAndIsActiveTrue()
                    .orElseThrow(() -> OAuthClaims.failure("identity_unavailable")));
            user.setFriendCode(IdentityKeys.friendCode(users));
            user.setUserTag(IdentityKeys.tag(users, user.getName()));
            user.setProfilePictureUrl(claims.picture());
            users.saveAndFlush(user);
            courseAccess.requireLearning(user.getUserId(), user.getActiveCourse().getCourseId(), true);
            auditTrail.success(user.getUserId(), "ACCOUNT_REGISTERED", "ACCOUNT", user.getUserId(), Map.of(),
                    Map.of("role", Role.STUDENT.name(), "verified", true, "provider", claims.provider().name()), null);
        }
        OAuthIdentity identity = new OAuthIdentity();
        identity.setProvider(claims.provider());
        identity.setSubject(claims.subject());
        identity.setUser(user);
        identities.saveAndFlush(identity);
        return binding(user, claims);
    }

    private Binding binding(User user, OAuthClaims claims) {
        return new Binding(user.getUserId(), claims.provider(), claims.subject());
    }

    private User active(UUID id) {
        return users.findForSessionUpdate(id).filter(u -> u.isActive() && u.isVerified() && u.getRole() != Role.DELETED)
                .orElseThrow(() -> OAuthClaims.failure("identity_unavailable"));
    }

    /**
     * Resolve the binding again under the account lock immediately before issuing credentials.
     */
    @Transactional
    public Login issueSession(FederatedOAuth2User principal) {
        return issueSession(new Binding(principal.userId(), principal.provider(), principal.subject()));
    }

    @Transactional
    public Login issueSession(Binding principal) {
        return issueSession(principal, null);
    }

    @Transactional
    public Login issueSession(Binding principal, String trustedDevice) {
        User user = active(principal.userId());
        UUID linked = identities.findUserId(principal.provider(), principal.subject())
                .orElseThrow(() -> OAuthClaims.failure("identity_unavailable"));
        if (!user.getUserId().equals(linked)) throw OAuthClaims.failure("identity_unavailable");
        String challenge = totp.challenge(user, true, trustedDevice, principal.provider(), principal.subject());
        if (challenge != null) return new Login(null, null, challenge);
        user.setLastLogin(clock.instant());
        var session = sessions.createSession(user.getUserId());
        var details = org.springframework.security.core.userdetails.User.withUsername(user.getEmail())
                .password(user.getPasswordHash() != null ? user.getPasswordHash() : "")
                .authorities("ROLE_" + user.getRole().name()).build();
        auditTrail.success(user.getUserId(), "LOGIN_OAUTH", "ACCOUNT", user.getUserId(), Map.of(),
                Map.of("provider", principal.provider().name()), null);
        return new Login(jwt.generateSessionToken(details, session.id()), session.rawToken(), null);
    }
}
