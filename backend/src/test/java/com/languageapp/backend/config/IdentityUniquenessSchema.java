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
 * Guarded, non-destructive identity upgrade: no inferred merges or historical identity rewrites.
 */
@Component
@DependsOn("entityManagerFactory")
public class IdentityUniquenessSchema {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final DomainUniquenessSchema catalog;

    public IdentityUniquenessSchema(JdbcTemplate jdbc, PlatformTransactionManager manager,
            DomainUniquenessSchema catalog) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(manager);
        this.tx.setTimeout(60);
        this.catalog = catalog;
    }

    public Map<String, Long> inventory() {
        var result = new LinkedHashMap<String, Long>();
        jdbc.query("""
                select 'email' as domain,count(*) as groups from
                  (select 1 from users group by lower(btrim(email)) having count(*)>1) e
                union all select 'name_tag',count(*) from
                  (select 1 from users where role<>'DELETED' and password_hash is distinct from 'DELETED' and user_tag is not null
                   group by btrim(name),user_tag having count(*)>1) n
                """, r -> {
            result.put(r.getString("domain"), r.getLong("groups"));
        });
        return result;
    }

    public void install() throws java.io.IOException {
        String ddl = new ClassPathResource("db/identity-uniqueness-v1.sql").getContentAsString(StandardCharsets.UTF_8);
        tx.executeWithoutResult(status -> {
            jdbc.execute("set local lock_timeout='5s'");
            jdbc.execute("set local statement_timeout='45s'");
            jdbc.execute("select pg_advisory_xact_lock(72416001)");
            Integer installed = jdbc.queryForObject(
                    "select count(*) from pg_class c join pg_namespace n on n.oid=c.relnamespace " +
                            "where n.nspname=current_schema() and c.relkind='i' and c.relname in ('uk_r16_email_key'," +
                            "'uk_r16_name_tag')",
                    Integer.class);
            if (installed != null && installed == 2) {
                verify();
                return;
            }
            jdbc.execute("lock table users in share row exclusive mode");
            var conflicts = inventory();
            if (conflicts.values().stream().anyMatch(n -> n > 0)) throw new IllegalStateException(
                    "Identity uniqueness preflight failed (groups): " + conflicts +
                            "; preserve backup and resolve conflicts before retrying");
            jdbc.execute(ddl);
            verify();
        });
    }

    private void verify() {
        catalog.verifyIndex("uk_r16_email_key", "users", false, List.of("lower(btrim(email))"));
        var rows = jdbc.queryForList(
                "select i.indisunique,i.indisvalid,i.indisready,i.indnullsnotdistinct,i.indnatts, " +
                        "pg_get_expr(i.indpred,i.indrelid) as predicate,pg_get_indexdef(i.indexrelid,1,true) as " +
                        "firstkey," +
                        "pg_get_indexdef(i.indexrelid,2,true) as secondkey from pg_index i where i" +
                        ".indexrelid=to_regclass('uk_r16_name_tag') and i.indrelid='users'::regclass");
        if (rows.size() != 1) throw new IllegalStateException("Identity uniqueness index missing: uk_r16_name_tag");
        var r = rows.getFirst();
        if (!Boolean.TRUE.equals(r.get("indisunique")) || !Boolean.TRUE.equals(r.get("indisvalid")) ||
                !Boolean.TRUE.equals(r.get("indisready")) ||
                !Boolean.FALSE.equals(r.get("indnullsnotdistinct")) || ((Number) r.get("indnatts")).intValue() != 2 ||
                !compact(r.get("firstkey")).equals("btrimname") || !compact(r.get("secondkey")).equals("user_tag") ||
                !compact(r.get("predicate")).equals("role<>'DELETED'ANDpassword_hashISDISTINCTFROM'DELETED'"))
            throw new IllegalStateException("Identity uniqueness index definition mismatch: uk_r16_name_tag");
    }

    private String compact(Object value) {
        return Objects.toString(value, "").replaceAll("\\s+", "").replace("::text", "").replace("(", "")
                .replace(")", "");
    }
}
