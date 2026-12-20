package com.languageapp.backend;

import com.languageapp.backend.config.*;
import com.languageapp.backend.service.ImageStorageService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="USER_ROLE_SCHEMA_TEST_DATABASE_URL",
        matches ="jdbc:postgresql://[^/]+/languageapp_user_role_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties = {"spring.datasource.url=${USER_ROLE_SCHEMA_TEST_DATABASE_URL}", "spring.jpa.hibernate" +
        ".ddl-auto=validate", "spring.jpa.show-sql=false"})
class UserRoleSchemaPersistenceTest {
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    UserRoleSchema schema;
    @MockitoBean
    DataSeeder seeder;
    @MockitoBean
    ImageStorageService images;

    @Test
    void upgradesOnlyTheKnownOldCheckUnderConcurrentStartupAndRetainsCustomPolicies() throws Exception {
        jdbc.execute("alter table users drop constraint users_role_check");
        jdbc.execute("alter table users add constraint users_role_check check(role in ('STUDENT','TEACHER','ADMIN'))");
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(schema::ensure);
            var b = pool.submit(schema::ensure);
            a.get(15, TimeUnit.SECONDS);
            b.get(15, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        schema.ensure();
        String definition = jdbc.queryForObject(
                "select pg_get_constraintdef(oid) from pg_constraint where conrelid='users'::regclass and " +
                        "conname='users_role_check'",
                String.class);
        assertTrue(definition.contains("DELETED"));
        jdbc.execute("alter table users drop constraint users_role_check");
        jdbc.execute(
                "alter table users add constraint users_role_check check(role in ('STUDENT','TEACHER','ADMIN') and " +
                        "role<>'ADMIN')");
        String custom = jdbc.queryForObject(
                "select pg_get_constraintdef(oid) from pg_constraint where conrelid='users'::regclass and " +
                        "conname='users_role_check'",
                String.class);
        assertThrows(IllegalStateException.class, schema::ensure);
        assertEquals(custom, jdbc.queryForObject(
                "select pg_get_constraintdef(oid) from pg_constraint where conrelid='users'::regclass and " +
                        "conname='users_role_check'",
                String.class));
    }
}
