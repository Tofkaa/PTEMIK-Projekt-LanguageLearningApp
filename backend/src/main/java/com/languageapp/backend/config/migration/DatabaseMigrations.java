package com.languageapp.backend.config.migration;

import org.flywaydb.core.Flyway;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.sql.Connection;
import java.time.Duration;

@Configuration(proxyBeanMethods = false)
public class DatabaseMigrations {
    @Bean
    FlywayMigrationStrategy guardedMigrations(DataSource source, ObjectMapper json, Environment environment) {
        if (!"validate".equals(environment.getProperty("spring.jpa.hibernate.ddl-auto")) ||
                !environment.getProperty("spring.flyway.enabled", Boolean.class, true))
            throw new IllegalStateException(
                    "Application startup requires Flyway and Hibernate validate; runtime schema creation/update is " +
                            "disabled.");
        var contract = new SchemaContract(json);
        if (environment.getProperty("app.database.validate-only", Boolean.class, false)) {
            return flyway -> {
                try (var connection = source.getConnection()) {
                    if (flag(connection, """
                            SELECT rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls
                                OR has_database_privilege(current_database(), 'CREATE')
                                OR has_schema_privilege('public', 'CREATE')
                                OR has_table_privilege('public.flyway_schema_history', 'INSERT,UPDATE,DELETE,TRUNCATE')
                                OR EXISTS (SELECT FROM pg_tables WHERE schemaname='public' AND tableowner=current_user)
                            FROM pg_roles WHERE rolname=current_user
                            """))
                        throw new IllegalStateException("Overprivileged release database role");
                    Flyway.configure().configuration(flyway.getConfiguration())
                            .ignoreMigrationPatterns(new String[0]).load().validate();
                    contract.verify(connection, false);
                } catch (java.sql.SQLException failure) {
                    throw new IllegalStateException("Release schema verification failed", failure);
                }
            };
        }
        // Startup DDL must not consume the application's small request pool (Flyway can need two connections itself).
        var migrationSource = new org.springframework.jdbc.datasource.DriverManagerDataSource(
                environment.getRequiredProperty("spring.datasource.url"),
                environment.getRequiredProperty("spring.datasource.username"),
                environment.getRequiredProperty("spring.datasource.password"));
        return flyway -> {
            try (var app = source.getConnection(); var migration = migrationSource.getConnection()) {
                if (!database(app).equals(database(migration))) throw new IllegalStateException(
                        "Migration and application datasource configuration differs; startup is refused.");
            } catch (java.sql.SQLException failure) {
                throw new IllegalStateException("Unable to verify the migration datasource", failure);
            }
            migrate(migrationSource,
                    Flyway.configure().configuration(flyway.getConfiguration()).dataSource(migrationSource).load(),
                    contract);
        };
    }

    /**
     * Separate session lock covers the decision to adopt a legacy schema as well as Flyway's own locking.
     */
    public static void migrate(DataSource source, Flyway flyway, SchemaContract contract) {
        if (flyway.getConfiguration().isBaselineOnMigrate() || !flyway.getConfiguration().isCleanDisabled() ||
                flyway.getConfiguration().isOutOfOrder())
            throw new IllegalStateException("Unsafe Flyway baseline/clean/out-of-order configuration is refused.");
        if (!"public".equals(flyway.getConfiguration().getDefaultSchema()) ||
                !java.util.Arrays.equals(new String[]{"public"}, flyway.getConfiguration().getSchemas()))
            throw new IllegalStateException("Application migrations require the public schema.");
        // Flyway otherwise ignores future migrations by default; an older binary must refuse an unknown history.
        flyway = Flyway.configure().configuration(flyway.getConfiguration()).ignoreMigrationPatterns(new String[0])
                .load();
        try (Connection connection = source.getConnection()) {
            if (source != flyway.getConfiguration().getDataSource()) {
                try (Connection migration = flyway.getConfiguration().getDataSource().getConnection()) {
                    if (!database(connection).equals(database(migration))) throw new IllegalStateException(
                            "Flyway and the application point at different databases; migration is refused.");
                }
            }
            boolean locked = false;
            try {
                long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
                while (!(locked = flag(connection, "select pg_try_advisory_lock(72426001)"))) {
                    if (System.nanoTime() >= deadline) throw new IllegalStateException(
                            "Another schema migration is still running; retry startup after it completes.");
                    Thread.sleep(50);
                }
                boolean history = flag(connection, "select to_regclass('public.flyway_schema_history') is not null");
                if (!history && flag(connection,
                        "select exists(select 1 from pg_class c join pg_namespace n on n.oid=c.relnamespace where n" +
                                ".nspname='public' and c.relkind in ('r','p','v','m','S'))")) {
                    contract.verify(connection, true);
                    Flyway.configure().configuration(flyway.getConfiguration()).baselineVersion("1")
                            .baselineDescription(contract.baselineDescription()).load().baseline();
                }
                if (flag(connection, "select to_regclass('public.flyway_schema_history') is not null")) {
                    try (var statement = connection.createStatement(); var rows = statement.executeQuery(
                            "select description from public.flyway_schema_history where type='BASELINE' and " +
                                    "version='1'")) {
                        if (rows.next() && !contract.baselineDescription().equals(rows.getString(1)))
                            throw new IllegalStateException(
                                    "Legacy baseline signature changed; restore the reviewed immutable V1 files. " +
                                            "Automatic repair is refused.");
                    }
                }
                flyway.migrate();
                contract.verify(connection, false);
            } finally {
                if (locked) try (var statement = connection.createStatement()) {
                    statement.execute("select pg_advisory_unlock(72426001)");
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Migration startup interrupted", interrupted);
        } catch (java.sql.SQLException failure) {
            throw new IllegalStateException("Database migration failed; keep the backup and review the database",
                    failure);
        }
    }

    private static boolean flag(Connection connection, String sql) throws java.sql.SQLException {
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(10);
            try (var result = statement.executeQuery(sql)) {
                result.next();
                return result.getBoolean(1);
            }
        }
    }

    private static java.util.List<String> database(Connection connection) throws java.sql.SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(
                "select current_database(),inet_server_addr()::text,inet_server_port()::text")) {
            rows.next();
            return java.util.Arrays.asList(rows.getString(1), rows.getString(2), rows.getString(3));
        }
    }
}
