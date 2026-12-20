package com.languageapp.backend.dto.response;

import com.languageapp.backend.entity.Achievement;
import java.util.Map;
import java.util.UUID;

public record AchievementAdminView(UUID achievementId, String name, String description,
        Map<String,Object> criteria, String iconUrl, boolean active) {
    public static AchievementAdminView from(Achievement source) {
        return new AchievementAdminView(source.getAchievementId(),source.getName(),source.getDescription(),
                source.getCriteria(),source.getIconUrl(),source.isActive());
    }
}
