package com.languageapp.backend.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record OtherProfileResponse(
        Person person, String friendCode, int xp, int streak, List<Award> achievements,
        List<Room> commonClassrooms, Relationship relationship, List<Person> mutualFriends) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Person(UUID userId, String name, String userTag, String profilePictureUrl) { }
    public record Room(UUID classroomId, String name) { }
    public record Award(UUID achievementId, String name, String description, String iconUrl) { }

    public enum Connection { SELF, NONE, INCOMING, OUTGOING, FRIENDS }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Relationship(Connection state, UUID incomingRequestId) { }

    public record Comparison(UUID courseId, String courseName, Progress viewer, Progress other) { }
    public record Progress(long completedLessons, long vocabularyCards, long masteredLessons, long masteredTopics) { }
}
