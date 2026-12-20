package com.languageapp.backend.config.migration;

import org.flywaydb.core.Flyway;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;

import java.sql.SQLException;

/** One-shot release job. Never starts the web application, seeders or scheduled workers. */
public final class ReleaseMigration {
    private ReleaseMigration() {}

    public static void run() throws SQLException {
        var source = new DriverManagerDataSource(System.getenv("SPRING_DATASOURCE_URL"),
                System.getenv("SPRING_DATASOURCE_USERNAME"), System.getenv("SPRING_DATASOURCE_PASSWORD"));
        var flyway = Flyway.configure().dataSource(source).defaultSchema("public").schemas("public")
                .locations("classpath:db/migration").cleanDisabled(true).load();
        DatabaseMigrations.migrate(source, flyway, new SchemaContract(new ObjectMapper()));

        // Grant access only after a successful migration. History stays read-only for validation.
        try (var connection = source.getConnection(); var sql = connection.createStatement()) {
            connection.setAutoCommit(false);
            String role = sql.enquoteIdentifier(System.getenv("APP_DB_USER"), true);
            sql.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO " + role);
            sql.execute("REVOKE INSERT, UPDATE, DELETE ON public.flyway_schema_history FROM " + role);
            sql.execute("GRANT USAGE ON ALL SEQUENCES IN SCHEMA public TO " + role);
            connection.commit();
        }
    }
}
