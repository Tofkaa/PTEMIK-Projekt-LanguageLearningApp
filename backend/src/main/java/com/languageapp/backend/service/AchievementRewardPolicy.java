package com.languageapp.backend.service;

import com.languageapp.backend.entity.Achievement;

final class AchievementRewardPolicy {
    private AchievementRewardPolicy() { }

    static int points(Achievement achievement) {
        var criteria = achievement.getCriteria();
        if (criteria == null) return 5;
        String type = String.valueOf(criteria.get("type"));
        int target;
        try {
            target = Integer.parseInt(String.valueOf(criteria.get("target")));
        } catch (NumberFormatException ignored) {
            target = 0;
        }
        return switch (type) {
            case "LESSON_COUNT" -> target >= 100 ? 40 : target >= 50 ? 25 : 10;
            case "XP_MILESTONE" -> target >= 25_000 ? 40 : target >= 5_000 ? 20 : 10;
            case "VOCAB_COUNT" -> target >= 500 ? 25 : target >= 250 ? 15 : 5;
            case "STREAK_DAYS" -> target >= 30 ? 25 : 10;
            case "MASTERED_VOCAB_COUNT" -> 30;
            case "LESSON_MASTERY" -> target >= 3 ? 20 : 10;
            case "TOPIC_MASTERY" -> 15;
            case "PERFECT_SCORE" -> 10;
            default -> 5;
        };
    }
}
