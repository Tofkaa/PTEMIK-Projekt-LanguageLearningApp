package com.languageapp.backend.config;

import org.springframework.context.annotation.DependsOn;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * One participant allocation and result per challenge; preserve conflicting history for explicit resolution.
 */
@Component
@DependsOn("entityManagerFactory")
public class ChallengeAttemptSchema {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final DomainUniquenessSchema catalog;

    public ChallengeAttemptSchema(JdbcTemplate jdbc, PlatformTransactionManager manager,
            DomainUniquenessSchema catalog) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(manager);
        tx.setTimeout(60);
        this.catalog = catalog;
    }

    public Map<String, Long> inventory() {
        var counts = new LinkedHashMap<String, Long>();
        jdbc.query("""
                select 'attempts' as domain,count(*) as groups from
                 (select 1 from lesson_attempts where challenge_id is not null and challenge_guarded group by challenge_id,user_user_id having count(*)>1) a
                union all select 'results',count(*) from
                 (select 1 from results where challenge_id is not null and challenge_guarded group by challenge_id,user_id having count(*)>1) r
                """, r -> {
            counts.put(r.getString("domain"), r.getLong("groups"));
        });
        return counts;
    }

    public void install() throws java.io.IOException {
        String ddl = new ClassPathResource("db/challenge-attempt-v1.sql").getContentAsString(StandardCharsets.UTF_8);
        tx.executeWithoutResult(status -> {
            jdbc.execute("set local lock_timeout='5s'");
            jdbc.execute("set local statement_timeout='45s'");
            jdbc.execute("select pg_advisory_xact_lock(72409001)");
            Integer installed = jdbc.queryForObject(
                    "select count(*) from pg_class c join pg_namespace n on n.oid=c.relnamespace where n" +
                            ".nspname=current_schema() " +
                            "and c.relkind='i' and c.relname in ('uk_r09_attempt_participant'," +
                            "'uk_r09_result_participant')",
                    Integer.class);
            if (installed != null && installed == 2) {
                verify();
                return;
            }
            jdbc.execute("lock table lesson_attempts,results in share row exclusive mode");
            var conflicts = inventory();
            if (conflicts.values().stream().anyMatch(n -> n > 0)) throw new IllegalStateException(
                    "Challenge uniqueness preflight failed (groups): " + conflicts +
                            "; preserve backup and resolve conflicts before retrying");
            jdbc.execute(ddl);
            verify();
        });
    }

    private void verify() {
        Integer defaults = jdbc.queryForObject(
                "select count(*) from information_schema.columns where table_schema=current_schema() and table_name " +
                        "in ('lesson_attempts','results') and column_name='challenge_guarded' and data_type='boolean'" +
                        " and is_nullable='NO' and column_default='true'",
                Integer.class);
        if (defaults == null || defaults != 2)
            throw new IllegalStateException("Challenge protocol column/default mismatch");
        catalog.verifyIndex("uk_r09_attempt_participant", "lesson_attempts", false,
                List.of("challenge_id", "user_user_id"), "challenge_idisnotnullandchallenge_guarded");
        catalog.verifyIndex("uk_r09_result_participant", "results", false, List.of("challenge_id", "user_id"),
                "challenge_idisnotnullandchallenge_guarded");
    }
}
