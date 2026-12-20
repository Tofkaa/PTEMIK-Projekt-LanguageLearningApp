package com.languageapp.backend.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
class RewardLedger {
    private final JdbcTemplate jdbc;

    void initialize(UUID userId) {
        jdbc.update("insert into reward_accounts(user_id) values (?) on conflict do nothing", userId);
    }

    boolean record(UUID userId, String kind, String source, int amount, Instant occurredAt) {
        int inserted = jdbc.update("""
                insert into reward_ledger(user_id, kind, source, amount, occurred_at)
                values (?, ?, ?, ?, ?) on conflict do nothing
                """, userId, kind, source, amount, OffsetDateTime.ofInstant(occurredAt, ZoneOffset.UTC));
        if (inserted == 0) return false;
        jdbc.update("update reward_accounts set balance = balance + ? where user_id = ?", amount, userId);
        return true;
    }

    Map<UUID, Integer> achievementCredits(UUID userId) {
        return jdbc.query("select source, amount from reward_ledger where user_id = ? and kind = 'ACHIEVEMENT'", rs -> {
            var credits = new HashMap<UUID, Integer>();
            while (rs.next()) credits.put(UUID.fromString(rs.getString(1)), rs.getInt(2));
            return credits;
        }, userId);
    }

    long balance(UUID userId) {
        return jdbc.query("""
                select balance from reward_accounts where user_id = ?
                """, rs -> rs.next() ? rs.getLong(1) : 0L, userId);
    }
}
