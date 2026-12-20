package com.languageapp.backend.config;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Test-only fixture for the historical enum CHECK upgrade; production startup uses Flyway.
 */
@Component
@Order(-100)
@RequiredArgsConstructor
public class UserRoleSchema {
    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager transactions;

    public void run(ApplicationArguments ignored) {
        ensure();
    }

    public void ensure() {
        var tx = new TransactionTemplate(transactions);
        tx.setTimeout(10);
        tx.executeWithoutResult(status -> {
            jdbc.execute("set local lock_timeout='5s'");
            jdbc.execute("select pg_advisory_xact_lock(72435001)");
            var checks = jdbc.queryForList("""
                    select conname,pg_get_constraintdef(oid) as definition from pg_constraint
                    where conrelid='users'::regclass and contype='c'
                    and (select attnum from pg_attribute where attrelid='users'::regclass and attname='role')=any(conkey)
                    """);
            if (checks.size() > 1) throw new IllegalStateException("Multiple user-role checks require operator review");
            if (!checks.isEmpty()) {
                var check = checks.getFirst();
                boolean legacy = legacyDefinition((String) check.get("definition"));
                if (!legacy) return;
                if (!"users_role_check".equals(check.get("conname")))
                    throw new IllegalStateException("Unexpected user-role check requires operator review");
                jdbc.execute("alter table users drop constraint users_role_check");
            }
            jdbc.execute(
                    "alter table users add constraint users_role_check check(role in ('STUDENT','TEACHER','ADMIN'," +
                            "'DELETED'))");
        });
    }

    static boolean legacyDefinition(String definition) {
        String normalized = definition.replaceAll("::(?:character\\s+varying|text)(?:\\[\\])?", "")
                .replaceAll("[\\s()]", "").toUpperCase(Locale.ROOT);
        if (!normalized.matches("CHECKROLE=ANYARRAY\\['[A-Z_]+'(?:,'[A-Z_]+')*\\]"))
            throw new IllegalStateException("Unrecognized user-role check requires operator review");
        var matcher = Pattern.compile("'([A-Z_]+)'").matcher(normalized);
        var roles = new ArrayList<String>();
        while (matcher.find()) roles.add(matcher.group(1));
        var unique = new HashSet<>(roles);
        if (unique.size() != roles.size())
            throw new IllegalStateException("Unrecognized user-role check requires operator review");
        if (unique.equals(Set.of("STUDENT", "TEACHER", "ADMIN"))) return true;
        if (unique.equals(Set.of("STUDENT", "TEACHER", "ADMIN", "DELETED"))) return false;
        throw new IllegalStateException("Unrecognized user-role values require operator review");
    }
}
