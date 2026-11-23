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
 * Test-only compatibility fixture for the former guarded uniqueness upgrade; production DDL belongs to Flyway.
 */
@Component
@DependsOn("entityManagerFactory")
public class DomainUniquenessSchema {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public DomainUniquenessSchema(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(manager);
        this.tx.setTimeout(60);
    }

    /**
     * Counts only: never log user identities, word contents or historical answers. No automatic merges/deletes.
     */
    public Map<String, Long> inventory() {
        var result = new LinkedHashMap<String, Long>();
        jdbc.query("""
                select 'progress' as domain,count(*) as groups from
                  (select 1 from progress group by user_id,lesson_id,completed_difficulty having count(*)>1) p
                union all select 'awards',count(*) from
                  (select 1 from user_achievements group by user_id,achievement_id having count(*)>1) a
                union all select 'vocabulary',count(*) from
                  (select 1 from student_vocabulary group by user_id,course_id,normalize(lower(btrim(word)),NFC) having count(*)>1) v
                union all select 'friendships',count(*) from
                  (select 1 from friendships group by least(user_id,friend_id),greatest(user_id,friend_id) having count(*)>1) f
                union all select 'self_friendships',count(*) from friendships where user_id=friend_id
                """, row -> {
            result.put(row.getString("domain"), row.getLong("groups"));
        });
        return result;
    }


    public void install() throws java.io.IOException {
        String ddl = new ClassPathResource("db/domain-uniqueness-v1.sql").getContentAsString(StandardCharsets.UTF_8);
        tx.executeWithoutResult(status -> {
            jdbc.execute("set local lock_timeout='5s'");
            jdbc.execute("set local statement_timeout='45s'");
            jdbc.execute("select pg_advisory_xact_lock(72436001)");
            // Once installed, verify catalog definitions without rescanning or locking the growing history tables.
            if (installed()) {
                verify();
                return;
            }
            // Exclude inserts/updates while checking existing data and building the guards.
            jdbc.execute(
                    "lock table progress,user_achievements,student_vocabulary,friendships in share row exclusive mode");
            var violations = inventory();
            if (violations.values().stream().anyMatch(count -> count > 0))
                throw new IllegalStateException("Domain uniqueness preflight failed (groups): " + violations +
                        "; preserve backup and resolve conflicts before retrying");
            jdbc.execute(ddl);
            verify();
        });
    }

    private boolean installed() {
        return Boolean.TRUE.equals(jdbc.queryForObject("select " +
                        "(select count(*) from pg_class c join pg_namespace ns on ns.oid=c.relnamespace where ns" +
                        ".nspname=current_schema() " +
                        "and c.relkind='i' and c.relname in ('uk_r36_progress_level','uk_r36_user_achievement'," +
                        "'uk_r36_vocab_key','uk_r36_friend_pair'))=4 " +
                        "and exists(select 1 from pg_constraint where conrelid='friendships'::regclass and " +
                        "conname='ck_r36_friend_not_self')",
                Boolean.class));
    }

    private void verify() {
        verifyIndex("uk_r36_progress_level", "progress", true, List.of("user_id", "lesson_id", "completed_difficulty"));
        verifyIndex("uk_r36_user_achievement", "user_achievements", false, List.of("user_id", "achievement_id"));
        verifyIndex("uk_r36_vocab_key", "student_vocabulary", false,
                List.of("user_id", "course_id", "normalize(lower(btrim(word)),nfc)"));
        verifyIndex("uk_r36_friend_pair", "friendships", false,
                List.of("least(user_id,friend_id)", "greatest(user_id,friend_id)"));
        var check = jdbc.queryForList(
                "select convalidated,pg_get_constraintdef(oid,true) as definition from pg_constraint " +
                        "where conrelid='friendships'::regclass and conname='ck_r36_friend_not_self' and contype='c'");
        if (check.size() != 1 || !Boolean.TRUE.equals(check.getFirst().get("convalidated")) ||
                !compact(check.getFirst().get("definition").toString()).replace("(", "").replace(")", "")
                        .equals("checkuser_id<>friend_id"))
            throw new IllegalStateException("Domain uniqueness check definition mismatch: ck_r36_friend_not_self");
    }

    void verifyIndex(String name, String table, boolean nullsNotDistinct, List<String> keys) {
        verifyIndex(name, table, nullsNotDistinct, keys, null);
    }

    void verifyIndex(String name, String table, boolean nullsNotDistinct, List<String> keys, String predicate) {
        var rows = jdbc.queryForList(
                "select i.indisunique,i.indisvalid,i.indisready,i.indnullsnotdistinct,i.indnatts," +
                        " pg_get_expr(i.indpred,i.indrelid) as predicate from pg_index i join pg_class ix on ix.oid=i" +
                        ".indexrelid " +
                        "join pg_class t on t.oid=i.indrelid join pg_namespace ns on ns.oid=t.relnamespace " +
                        "where ix.relname=? and t.relname=? and ns.nspname=current_schema()", name, table);
        if (rows.size() != 1) throw new IllegalStateException("Domain uniqueness index missing: " + name);
        var row = rows.getFirst();
        if (!Boolean.TRUE.equals(row.get("indisunique")) || !Boolean.TRUE.equals(row.get("indisvalid")) ||
                !Boolean.TRUE.equals(row.get("indisready")) || !Objects.equals(predicate,
                row.get("predicate") == null ? null :
                        compact(row.get("predicate").toString()).replace("(", "").replace(")", "")) ||
                !Boolean.valueOf(nullsNotDistinct).equals(row.get("indnullsnotdistinct")) ||
                ((Number) row.get("indnatts")).intValue() != keys.size())
            throw new IllegalStateException("Domain uniqueness index definition mismatch: " + name);
        for (int index = 0; index < keys.size(); index++) {
            String actual = jdbc.queryForObject("select pg_get_indexdef(to_regclass(?),?,true)", String.class, name,
                    index + 1);
            if (actual == null || !compact(actual).replace("(word)::text", "word").replace("word::text", "word")
                    .replace("(email)::text", "email").replace("email::text", "email")
                    .replace("'nfc'::text", "nfc").equals(keys.get(index)))
                throw new IllegalStateException("Domain uniqueness index key mismatch: " + name + " (" + actual + ")");
        }
    }

    private String compact(String value) {
        return value.replaceAll("\\s+", "").replace("\"", "").toLowerCase(Locale.ROOT);
    }
}
