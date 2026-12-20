package com.languageapp.backend.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.languageapp.backend.service.RewardShop.Presentation;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record OtherProfileResponse(
        Person person, String friendCode, int xp, int streak, List<Award> achievements,
        List<Room> commonClassrooms, Relationship relationship, List<Person> mutualFriends, ViewerStats viewerStats,
        String registeredEmail, Presentation cosmetics) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Person(UUID userId, String name, String userTag, String profilePictureUrl) { }
    public record Room(UUID classroomId, String name) { }
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Award(UUID achievementId, String name, String description, String iconUrl,
                        Instant viewerAchievedAt, Instant otherAchievedAt) {
        @JsonProperty("first")
        public String first() {
            if (viewerAchievedAt == null || otherAchievedAt == null) return null;
            int order = viewerAchievedAt.compareTo(otherAchievedAt);
            if (order == 0) return "TIE";
            return order < 0 ? "VIEWER" : "OTHER";
        }
    }

    public enum Connection { SELF, NONE, INCOMING, OUTGOING, FRIENDS }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Relationship(Connection state, UUID incomingRequestId) { }

    public record ViewerStats(int xp, int streak) { }
    public record Comparison(UUID courseId, String courseName, Progress viewer, Progress other) { }
    public record Progress(long completedLessons, long vocabularyCards, long masteredLessons, long masteredTopics) { }
}
