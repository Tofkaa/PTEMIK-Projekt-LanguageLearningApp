package com.languageapp.backend.dto.response;

import lombok.Builder;
import lombok.Data;
import java.util.List;
import java.util.UUID;

@Data
@Builder
public class TopicAdminResponse {
    private UUID topicId;
    private String topicName;
    private UUID courseId;
    private String courseName;
    private String courseCode;
    private boolean isActive;
    private List<LessonDto> lessons;

    @Data
    @Builder
    public static class LessonDto {
        private UUID lessonId;
        private String title;
        private Integer orderIndex;
        private boolean isActive;
        private List<ExerciseDto> exercises;
    }

    @Data
    @Builder
    public static class ExerciseDto {
        private UUID exerciseId;
        private String type;
        private String difficulty;
        private Object content;
        private Object correctAnswer;
        private boolean isActive;
    }
}