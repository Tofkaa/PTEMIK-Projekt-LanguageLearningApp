package com.languageapp.backend.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class DailyStreakCreditRepository {
    private final JdbcTemplate jdbc;

    public boolean insert(UUID userId, LocalDate day) {
        return jdbc.update("""
                insert into daily_streak_credits (user_id, activity_day)
                values (?, ?) on conflict (user_id, activity_day) do nothing
                """, userId, day) == 1;
    }

    /** Follow the latest run backwards, stopping at the first missing day. */
    public int countConsecutiveThrough(UUID userId, LocalDate lastDay) {
        return jdbc.queryForObject("""
                with recursive consecutive(activity_day) as (
                    select cast(? as date)
                    union all
                    select c.activity_day
                    from consecutive previous
                    join daily_streak_credits c on c.user_id = ? and c.activity_day = previous.activity_day - 1
                )
                select count(*) from consecutive
                """, Integer.class, lastDay, userId);
    }
}
