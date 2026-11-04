package com.languageapp.backend.dto.response;

import java.util.List;

/** Stable result returned both on the first commit and on an idempotent replay. */
public record DynamicPracticeResult(List<AchievementFeedback> newAchievements, int correctCount,
        int totalQuestions, int earnedXp, int newStreak) { }
