package com.languageapp.backend.mail;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.*;
import java.time.Instant;
import java.util.*;

/**
 * Every lease/ack is a short independent transaction. No connection is held across SMTP.
 */
@Repository
public class MailOutboxStore {
    public record Job(UUID id, UUID owner, MailKind kind, String dedupKey, String keyId, byte[] encrypted,
                      Instant expires, int attempts, UUID lease) {
    }

    public record Stats(long pending, double oldestSeconds) {
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public MailOutboxStore(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = new JdbcTemplate(Objects.requireNonNull(jdbc.getDataSource()));
        this.jdbc.setQueryTimeout(3);
        tx = new TransactionTemplate(manager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public Optional<Job> claim() {
        return tx.execute(status -> {
            UUID lease = UUID.randomUUID();
            var found = jdbc.query("""
                    with picked as (
                      select id from mail_outbox
                      where attempts<6 and expires_at>CURRENT_TIMESTAMP and
                        ((state in ('PENDING','RETRY') and next_attempt_at<=CURRENT_TIMESTAMP) or (state='SENDING' and lease_until<=CURRENT_TIMESTAMP))
                      order by next_attempt_at,id for update skip locked limit 1
                    )
                    update mail_outbox m set state='SENDING',attempts=m.attempts+1,lease_token=?,lease_until=clock_timestamp()+interval '90 seconds',last_failure=null
                    from picked where m.id=picked.id returning m.*
                    """, (rs, index) -> new Job(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
                    MailKind.valueOf(rs.getString("kind")), rs.getString("dedup_key"), rs.getString("key_id"),
                    rs.getBytes("encrypted_payload"), rs.getTimestamp("expires_at").toInstant(), rs.getInt("attempts"),
                    lease), lease);
            return found.stream().findFirst();
        });
    }

    public boolean renew(Job job) {
        return Boolean.TRUE.equals(tx.execute(status -> jdbc.update(
                "update mail_outbox set lease_until=clock_timestamp()+interval '90 seconds' where id=? and " +
                        "lease_token=? and state='SENDING'",
                job.id(), job.lease()) == 1));
    }

    public boolean finish(Job job, MailState state, String failure) {
        if (state == MailState.PENDING || state == MailState.RETRY || state == MailState.SENDING)
            throw new IllegalArgumentException("Terminal mail state required.");
        return Boolean.TRUE.equals(tx.execute(status -> jdbc.update(
                "update mail_outbox set state=?,last_failure=?,encrypted_payload=null,lease_token=null," +
                        "lease_until=null,completed_at=clock_timestamp() where id=? and lease_token=? and " +
                        "state='SENDING'",
                state.name(), failure, job.id(), job.lease()) == 1));
    }

    public boolean retry(Job job, String failure, int delaySeconds) {
        return Boolean.TRUE.equals(tx.execute(status -> jdbc.update(
                "update mail_outbox set state='RETRY',last_failure=?,next_attempt_at=clock_timestamp()+(? * interval " +
                        "'1 second'),lease_token=null,lease_until=null where id=? and lease_token=? and " +
                        "state='SENDING'",
                failure, delaySeconds, job.id(), job.lease()) == 1));
    }

    public void cleanup() {
        tx.executeWithoutResult(status -> {
            jdbc.update("""
                    update mail_outbox m set state=case when expires_at<=CURRENT_TIMESTAMP then 'EXPIRED' else 'FAILED' end,
                      last_failure=case when expires_at<=CURRENT_TIMESTAMP then 'EXPIRED' else 'ATTEMPTS_EXHAUSTED' end,
                      encrypted_payload=null,lease_token=null,lease_until=null,completed_at=clock_timestamp()
                    where m.id in (select id from mail_outbox where
                      ((state in ('PENDING','RETRY')) or (state='SENDING' and lease_until<=CURRENT_TIMESTAMP))
                      and (expires_at<=CURRENT_TIMESTAMP or attempts>=6)
                      order by expires_at,id for update skip locked limit 500)
                    """);
            jdbc.update(
                    "delete from mail_outbox where id in (select id from mail_outbox where " +
                            "completed_at<CURRENT_TIMESTAMP-interval '7 days' order by completed_at,id for update " +
                            "skip locked limit 500)");
        });
    }

    public Stats stats() {
        return jdbc.queryForObject(
                "select count(*),coalesce(extract(epoch from clock_timestamp()-min(created_at)),0) from mail_outbox " +
                        "where state in ('PENDING','RETRY','SENDING')",
                (rs, index) -> new Stats(rs.getLong(1), Math.max(0, rs.getDouble(2))));
    }
}
