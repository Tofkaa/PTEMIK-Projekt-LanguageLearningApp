package com.languageapp.backend.service;

import com.languageapp.backend.exception.TooManyRequestsException;
import com.languageapp.backend.observability.RequestDiagnostics;
import com.languageapp.backend.observability.SafeDiagnostics;
import com.languageapp.backend.repository.UserRepository;
import com.languageapp.backend.security.ClientAddressResolver;
import com.languageapp.backend.security.RequestBudgetStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

@Component
@Slf4j
public class TranslationAudit {
    private static final Pattern DICTIONARY_TEXT = Pattern.compile("[\\p{L}\\p{M} '\\-’]+");
    private final UserRepository users;
    private final ClientAddressResolver addresses;
    private final RequestBudgetStore budgets;
    private final AuditTrail audit;
    private final Clock clock;
    private final SecretKeySpec networkKey;

    TranslationAudit(UserRepository users, ClientAddressResolver addresses, RequestBudgetStore budgets,
            AuditTrail audit, Clock clock, @Value("${jwt.secret}") String secret) {
        this.users = users;
        this.addresses = addresses;
        this.budgets = budgets;
        this.audit = audit;
        this.clock = clock;
        this.networkKey = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    record Origin(UUID actorId, String source, String network, String requestId) {}

    Origin capture() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) return null;
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) return null;
        var request = attributes.getRequest();
        var endpoint = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String source = switch (String.valueOf(endpoint)) {
            case "/api/vocabulary/suggest" -> "PERSONAL_CARD";
            case "/api/vocabulary/lookup" -> "WORD_LOOKUP";
            case "/api/vocabulary/known-batch" -> "KNOWN_WORDS";
            case "/api/admin/dictionary/{id}/preview" -> "ADMIN_DICTIONARY_PREVIEW";
            case "/api/admin/courses/{id}/dictionary-probe" -> "ADMIN_COURSE_PROBE";
            default -> null;
        };
        if (source == null) return null;
        try {
            return users.findByEmail(authentication.getName())
                    .map(user -> new Origin(user.getUserId(), source, fingerprint(addresses.address(request)),
                            RequestDiagnostics.currentId()))
                    .orElse(null);
        } catch (RuntimeException failure) {
            SafeDiagnostics.failure(log, "dictionary.audit.context_failed", failure);
            return null;
        }
    }

    void attempted(Origin origin, String language, String word, Instant startedAt, boolean succeeded) {
        if (origin == null) return;
        write(origin, "DICTIONARY_PROVIDER_REQUEST", language, List.of(word), startedAt, succeeded,
                succeeded ? null : "PROVIDER_UNAVAILABLE");
    }

    void denied(Origin origin, String language, List<String> words, String reason) {
        if (origin == null) return;
        try {
            // Audit at most one quota denial per account and source in a minute across app instances.
            budgets.checkWeighted(RequestBudgetStore.budget("dictionary-audit-denial", origin.source(),
                    origin.actorId().toString(), 1, 60), 1);
            write(origin, "DICTIONARY_PROVIDER_LIMITED", language, words, clock.instant(), false, reason);
        } catch (TooManyRequestsException alreadyRecorded) {
            // The first denial is sufficient for this time window.
        } catch (RuntimeException failure) {
            SafeDiagnostics.failure(log, "dictionary.audit.denial_failed", failure);
        }
    }

    private void write(Origin origin, String action, String language, List<String> words,
            Instant startedAt, boolean succeeded, String reason) {
        var details = new HashMap<String, Object>();
        details.put("source", origin.source());
        details.put("network", origin.network());
        if (origin.requestId() != null) details.put("requestId", origin.requestId());
        details.put("provider", TranslationClient.PROVIDER);
        details.put("sourceLanguage", language);
        details.put("targetLanguage", "hu");
        details.put("requestedAt", startedAt.toString());
        details.put("queries", words.stream().map(word -> DICTIONARY_TEXT.matcher(word).matches()
                ? word : "[maszkolva]").toList());
        details.put("characters", words.stream().mapToInt(word -> word.codePointCount(0, word.length())).sum());
        audit.translationOutcome(origin.actorId(), action, succeeded, details, reason);
    }

    private String fingerprint(String address) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(networkKey);
            return HexFormat.of().formatHex(mac.doFinal(("dictionary-audit-network:" + address)
                    .getBytes(StandardCharsets.UTF_8)), 0, 16);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Network fingerprint unavailable", failure);
        }
    }
}
