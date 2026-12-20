package com.languageapp.backend.service;

import com.languageapp.backend.repository.UserRepository;
import com.languageapp.backend.observability.SafeDiagnostics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Slf4j
@Service
public class AuditTrail {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final UserRepository users;
    private final Counter writeFailures;
    private final TransactionTemplate independent;

    public AuditTrail(JdbcTemplate jdbc, ObjectMapper json, UserRepository users,
                      MeterRegistry meters, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.json = json;
        this.users = users;
        writeFailures = meters.counter("app.audit.write.failures");
        independent = new TransactionTemplate(transactions);
        independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        independent.setTimeout(5);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void success(UUID actorId, String action, String objectType, UUID objectId,
                        Map<String, ?> before, Map<String, ?> after, String reason) {
        successForSubject(actorId, action, objectType, objectId, null, before, after, reason);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void successForSubject(UUID actorId, String action, String objectType, UUID objectId, UUID subjectId,
                                  Map<String, ?> before, Map<String, ?> after, String reason) {
        append(Objects.requireNonNull(actorId), null, action, objectType, objectId, subjectId, "SUCCEEDED", before, after, reason);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void successForEmail(String email, String action, String objectType, UUID objectId,
                                Map<String, ?> before, Map<String, ?> after, String reason) {
        UUID actorId = users.findByEmail(email).orElseThrow().getUserId();
        success(actorId, action, objectType, objectId, before, after, reason);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void systemSuccess(String process, String action, String objectType, UUID objectId,
                              Map<String, ?> before, Map<String, ?> after, String reason) {
        systemSuccessForSubject(process, action, objectType, objectId, null, before, after, reason);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void systemSuccessForSubject(String process, String action, String objectType, UUID objectId, UUID subjectId,
                                        Map<String, ?> before, Map<String, ?> after, String reason) {
        append(null, Objects.requireNonNull(process), action, objectType, objectId, subjectId, "SUCCEEDED", before, after, reason);
    }

    /** Authentication observations survive a rejected request and carry no submitted credentials. */
    public void securityOutcome(UUID actorId, String action, UUID accountId, boolean succeeded) {
        try {
            independent.executeWithoutResult(status ->
                    insert(actorId, null, action, "ACCOUNT", accountId, null, succeeded ? "SUCCEEDED" : "FAILED", null, null, null));
        } catch (RuntimeException failure) {
            signalFailure(failure);
        }
    }

    public void translationOutcome(UUID actorId, String action, boolean succeeded, Map<String, ?> details,
                                   String reason) {
        try {
            independent.executeWithoutResult(status -> insert(actorId, null, action, "EXTERNAL_TRANSLATION",
                    null, null, succeeded ? "SUCCEEDED" : "FAILED", null, details, reason));
        } catch (RuntimeException failure) {
            signalFailure(failure);
        }
    }

    private void append(UUID actorId, String process, String action, String objectType, UUID objectId, UUID subjectId,
                        String outcome, Map<String, ?> before, Map<String, ?> after, String reason) {
        try {
            insert(actorId, process, action, objectType, objectId, subjectId, outcome, before, after, reason);
        } catch (RuntimeException failure) {
            signalFailure(failure);
            // SQL exception messages may contain data from the rejected row.
            throw new IllegalStateException("Audit event could not be recorded");
        }
    }

    private void insert(UUID actorId, String process, String action, String objectType, UUID objectId, UUID subjectId,
                        String outcome, Map<String, ?> before, Map<String, ?> after, String reason) {
        jdbc.update("""
                insert into public.audit_events
                    (actor_id, actor_system, action, object_type, object_id, subject_id, outcome, before_state, after_state, reason)
                values (?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb), ?)
                """, actorId, process, action, objectType, objectId, subjectId, outcome,
                before == null ? null : json.writeValueAsString(before),
                after == null ? null : json.writeValueAsString(after), reason);
    }

    private void signalFailure(RuntimeException failure) {
        writeFailures.increment();
        SafeDiagnostics.failure(log, "audit.write.failed", failure);
    }
}
