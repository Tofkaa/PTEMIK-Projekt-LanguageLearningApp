package com.languageapp.backend.config;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PostConstruct;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * One pool plus one LISTEN socket and two spare role connections must fit the configured role cap.
 */
@Component
public class RuntimeCapacity {
    private final DataSource source;
    private final int roleLimit;

    public RuntimeCapacity(DataSource source, @Value("${APP_DB_CONNECTION_LIMIT:16}") int roleLimit) {
        this.source = source;
        this.roleLimit = roleLimit;
    }

    @PostConstruct
    public void verify() {
        if (!(source instanceof HikariDataSource pool))
            throw new IllegalStateException("The bounded Hikari pool is required");
        if (roleLimit < 4 || roleLimit > 32 || pool.getMaximumPoolSize() < 1 ||
                pool.getMaximumPoolSize() + 3 > roleLimit)
            throw new IllegalStateException(
                    "Database connection budget requires pool + LISTEN + 2 spare connections within the role limit (4" +
                            "..32)");
    }
}
