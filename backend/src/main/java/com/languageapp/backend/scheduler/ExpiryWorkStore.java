package com.languageapp.backend.scheduler;

import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/**
 * Short leases are committed before acquiring any domain locks. A crashed worker is retried.
 */
@Repository
@DependsOn("flywayInitializer")
public class ExpiryWorkStore {
    public enum Kind {
        ASSIGNMENT("assignment_sessions", "session_id", "expiry_due_at", "expiry_due_at is not null"),
        CHALLENGE("challenges", "challenge_id", "end_time", "status in ('DRAFT','PENDING') and end_time is not null");
        final String table, id, due, predicate;

        Kind(String table, String id, String due, String predicate) {
            this.table = table;
            this.id = id;
            this.due = due;
            this.predicate = predicate;
        }
    }

    public record Claim(UUID id, UUID token) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public ExpiryWorkStore(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = new JdbcTemplate(Objects.requireNonNull(jdbc.getDataSource()));
        this.jdbc.setQueryTimeout(5);
        tx = new TransactionTemplate(manager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public Optional<Claim> claim(Kind kind, Instant cutoff, Instant now) {
        // Identifiers come exclusively from the fixed enum; parameters are always bound.
        String sql = "with picked as (select " + kind.id + " from " + kind.table + " where " + kind.predicate +
                " and greatest(" + kind.due + ",expiry_retry_at)<=? order by greatest(" + kind.due +
                ",expiry_retry_at)," + kind.id +
                " for update skip locked limit 1) update " + kind.table +
                " s set expiry_token=?,expiry_retry_at=? from picked where s." + kind.id +
                "=picked." + kind.id + " returning s." + kind.id;
        UUID token = UUID.randomUUID();
        return tx.execute(status -> jdbc.query(sql, (rs, index) -> new Claim(rs.getObject(1, UUID.class), token),
                Timestamp.from(cutoff), token, Timestamp.from(now.plusSeconds(120))).stream().findFirst());
    }

    public void release(Kind kind, Claim claim, Instant now) {
        // A failed row gets a cooldown, letting later work progress, even across process restarts.
        tx.executeWithoutResult(status -> jdbc.update("update " + kind.table +
                        " set expiry_token=null,expiry_retry_at=? where " + kind.id + "=? and expiry_token=?",
                Timestamp.from(now.plusSeconds(60)), claim.id(), claim.token()));
    }

    public double lagSeconds(Kind kind, Instant now) {
        Timestamp oldest = jdbc.queryForObject(
                "select min(" + kind.due + ") from " + kind.table + " where " + kind.predicate, Timestamp.class);
        return oldest == null ? 0 : Math.max(0, Duration.between(oldest.toInstant(), now).toMillis() / 1000.0);
    }
}
