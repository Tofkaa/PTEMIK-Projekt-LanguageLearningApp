package com.languageapp.backend.config;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RuntimeCapacityTest {
    @Test
    void rejectsPoolSizesThatConsumeTheListenAndRecoveryReserve() {
        try (var pool = new HikariDataSource()) {
            pool.setMaximumPoolSize(12);
            new RuntimeCapacity(pool, 16).verify();
            assertThrows(IllegalStateException.class, () -> new RuntimeCapacity(pool, 14).verify());
            pool.setMaximumPoolSize(2);
            new RuntimeCapacity(pool, 5).verify();
            assertThrows(IllegalStateException.class, () -> new RuntimeCapacity(pool, 33).verify());
        }
    }
}
