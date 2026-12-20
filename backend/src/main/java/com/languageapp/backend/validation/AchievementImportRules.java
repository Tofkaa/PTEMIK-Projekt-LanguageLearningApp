package com.languageapp.backend.validation;

import com.languageapp.backend.entity.Achievement;
import com.languageapp.backend.exception.BadRequestException;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class AchievementImportRules {
    private static final Set<String> WITHOUT_TARGET = Set.of("FIRST_LESSON", "PERFECT_SCORE");
    private static final Set<String> WITH_TARGET = Set.of("LESSON_COUNT", "LESSON_MASTERY", "TOPIC_MASTERY",
            "XP_MILESTONE", "SOCIAL_FRIENDS", "SOCIAL_DUELS", "STREAK_DAYS", "VOCAB_COUNT", "MASTERED_VOCAB_COUNT");
    private static final Set<String> ICONS = Set.of("trophy", "medal", "star", "book", "target", "flame", "sprout", "people", "diamond");

    private AchievementImportRules() { }

    public record Appearance(String name, String description, String iconUrl) { }

    public static Appearance appearance(Appearance input) {
        if (input == null) throw invalid("$", "adj meg kitüntetésadatokat.");
        return appearance(input, "$");
    }

    public static List<Achievement> parse(JsonNode document) {
        if (document == null || !document.isArray() || document.isEmpty() || document.size() > 1000) {
            throw invalid("$", "1–1000 kitüntetést tartalmazó lista szükséges.");
        }
        List<Achievement> items = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (int index = 0; index < document.size(); index++) {
            String path = "$[" + index + "]";
            JsonNode item = document.get(index);
            if (!item.isObject()) throw invalid(path, "kitüntetésobjektum szükséges.");
            if (!item.path("achievementId").isMissingNode() && !item.path("achievementId").isNull()) {
                throw invalid(path + ".achievementId", "az új kitüntetés azonosítóját a rendszer adja.");
            }
            var appearance = appearance(new Appearance(
                    text(item.path("name"), path + ".name", 255),
                    text(item.path("description"), path + ".description", 10_000),
                    text(item.path("iconUrl"), path + ".iconUrl", 512)), path);
            if (!names.add(appearance.name())) throw invalid(path + ".name", "ez a név már szerepel a csomagban.");

            Achievement achievement = new Achievement();
            achievement.setName(appearance.name());
            achievement.setDescription(appearance.description());
            achievement.setIconUrl(appearance.iconUrl());
            achievement.setCriteria(criteria(item.path("criteria"), path + ".criteria"));
            JsonNode active = item.path("active");
            if (!active.isMissingNode()) {
                if (!active.isBoolean()) throw invalid(path + ".active", "logikai érték szükséges.");
                achievement.setActive(active.asBoolean());
            }
            items.add(achievement);
        }
        return items;
    }

    private static Appearance appearance(Appearance input, String path) {
        String name = text(input.name(), path + ".name", 255);
        if (name == null || name.isBlank()) throw invalid(path + ".name", "adj meg nevet.");
        String description = text(input.description(), path + ".description", 10_000);
        String icon = text(input.iconUrl(), path + ".iconUrl", 512);
        if (icon != null && icon.startsWith("svg:") && !ICONS.contains(icon.substring(4))) {
            throw invalid(path + ".iconUrl", "ismeretlen SVG-ikon.");
        }
        return new Appearance(name, description, icon);
    }

    private static Map<String, Object> criteria(JsonNode value, String path) {
        if (!value.isObject()) throw invalid(path, "adj meg megszerzési feltételt.");
        String type = text(value.path("type"), path + ".type", 64);
        if (type == null || (!WITHOUT_TARGET.contains(type) && !WITH_TARGET.contains(type))) {
            throw invalid(path + ".type", "ismeretlen feltétel.");
        }
        JsonNode target = value.path("target");
        if (WITHOUT_TARGET.contains(type)) {
            if (!target.isMissingNode()) throw invalid(path + ".target", "ehhez a feltételhez nincs küszöbérték.");
            return Map.of("type", type);
        }
        try {
            if (target.isIntegralNumber() || target.isTextual()) {
                int parsed = Integer.parseInt(target.asText());
                if (parsed >= 1) return Map.of("type", type, "target", parsed);
            }
        } catch (NumberFormatException ignored) {
            // Older files may represent the threshold as a numeric string.
        }
        throw invalid(path + ".target", "1 és 2 147 483 647 közötti egész szám szükséges.");
    }

    private static String text(JsonNode value, String path, int maximum) {
        if (value.isMissingNode() || value.isNull()) return null;
        if (!value.isTextual()) throw invalid(path, "szöveges érték szükséges.");
        return text(value.asText(), path, maximum);
    }

    private static String text(String value, String path, int maximum) {
        if (value == null) return null;
        if (value.length() > maximum || value.indexOf('\0') >= 0) {
            throw invalid(path, "legfeljebb " + maximum + " karakteres szöveg szükséges.");
        }
        return value.strip();
    }

    private static BadRequestException invalid(String path, String message) {
        return new BadRequestException(path + ": " + message);
    }
}
