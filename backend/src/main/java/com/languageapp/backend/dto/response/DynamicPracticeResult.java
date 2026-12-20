package com.languageapp.backend.dto.response;

import java.util.List;

/** Stable result returned both on the first commit and on an idempotent replay. */
public record DynamicPracticeResult(List<AchievementFeedback> newAchievements, int correctCount,
        int totalQuestions, int earnedXp, int newStreak, Rewards rewards, String streakAwardedDay, List<RewardCredit> rewardCredits) {

    /** Older stored attempts have no breakdown; their original result remains replayable. */
    public DynamicPracticeResult(List<AchievementFeedback> awards, int correct, int total, int xp, int streak) {
        this(awards, correct, total, xp, streak, null, null, null);
    }

    /** Credited XP, including any perfect-round bonus, at the time of completion. */
    public record Rewards(int automaticXp, int personalXp, int personalXpToday, int dailyPersonalXpLimit) { }
}
