package com.languageapp.backend.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.*;
import java.util.UUID;

/**
 * Call mutations only while holding the existing account learning lock. One row per account.
 */
@Component
@RequiredArgsConstructor
public class VocabularyBudgets {
    public static final int CARD_LIMIT = 1000, DAILY_CARDS = 100, DAILY_XP = 50;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public record Limits(int cards, int cardLimit, int createdToday, int dailyCardLimit, int personalXpToday,
                         int dailyXpLimit, Instant resetsAt) {
    }

    private LocalDate day() {
        return clock.instant().atZone(ZoneOffset.UTC).toLocalDate();
    }

    private void initialize(UUID user, LocalDate today) {
        jdbc.update(
                "insert into vocabulary_daily_budgets(user_id,budget_day) values (?,?) on conflict(user_id) do update" +
                        " set budget_day=excluded.budget_day,cards_created=0,personal_xp=0 where " +
                        "vocabulary_daily_budgets.budget_day<>excluded.budget_day",
                user, today);
    }

    public Limits limits(UUID user) {
        return limits(user, day());
    }

    private Limits limits(UUID user, LocalDate today) {
        int cards = jdbc.queryForObject("select count(*) from student_vocabulary where user_id=? and manually_added",
                Integer.class, user);
        var rows = jdbc.queryForList(
                "select cards_created,personal_xp from vocabulary_daily_budgets where user_id=? and budget_day=?", user,
                today);
        return new Limits(cards, CARD_LIMIT,
                rows.isEmpty() ? 0 : ((Number) rows.getFirst().get("cards_created")).intValue(), DAILY_CARDS,
                rows.isEmpty() ? 0 : ((Number) rows.getFirst().get("personal_xp")).intValue(), DAILY_XP,
                today.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant());
    }

    public void createCard(UUID user) {
        LocalDate today = day();
        initialize(user, today);
        var limits = limits(user, today);
        if (limits.cards() >= CARD_LIMIT) throw new com.languageapp.backend.exception.BadRequestException(
                "Elérted az 1000 kézzel felvett szó keretét. Új szóhoz törölj egy korábbi saját kártyát.");
        if (limits.createdToday() >= DAILY_CARDS) throw new com.languageapp.backend.exception.BadRequestException(
                "Elérted a napi 100 új saját szó keretét. A keret UTC éjfélkor újul meg.");
        jdbc.update("update vocabulary_daily_budgets set cards_created=cards_created+1 where user_id=?", user);
    }

    public int award(UUID user, int requested) {
        if (requested <= 0) return 0;
        initialize(user, day());
        int used = jdbc.queryForObject("select personal_xp from vocabulary_daily_budgets where user_id=?",
                Integer.class, user);
        int awarded = Math.min(requested, DAILY_XP - used);
        jdbc.update("update vocabulary_daily_budgets set personal_xp=personal_xp+? where user_id=?", awarded, user);
        return awarded;
    }
}
