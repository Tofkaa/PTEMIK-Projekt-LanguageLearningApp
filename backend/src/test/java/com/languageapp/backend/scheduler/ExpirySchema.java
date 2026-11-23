package com.languageapp.backend.scheduler;

import org.springframework.context.annotation.DependsOn;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;

/**
 * Test-only fixture for the former expiry schema installer; production DDL belongs to Flyway.
 */
@Component
@DependsOn("entityManagerFactory")
public class ExpirySchema {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public ExpirySchema(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(manager);
    }

    void migrate() throws java.io.IOException {
        String sql = new ClassPathResource("db/expiry-v1.sql").getContentAsString(StandardCharsets.UTF_8);
        tx.executeWithoutResult(status -> {
            jdbc.execute("select pg_advisory_xact_lock(72422001)");
            // ddl-auto=create recreates the source tables in isolated tests too.
            Boolean installed = jdbc.queryForObject(
                    "select exists(select 1 from pg_trigger where tgname='expiry_session_v1' and " +
                            "tgrelid='assignment_sessions'::regclass)",
                    Boolean.class);
            if (!Boolean.TRUE.equals(installed)) jdbc.execute(sql);
        });
    }
}
