package com.languageapp.backend.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Data
@AllArgsConstructor
public class AssignmentSessionResponse {
    private UUID sessionId;
    private String studentName;
    private String studentEmail;
    private Instant startedAt;
    private Instant finishedAt;
    private Integer finalScore;
    private Integer teacherScore;
    private String teacherComment;
    private boolean isGraded;
    private boolean gradeSaved;

    private List<AnswerDetail> answers;
    private Integer timeLimitMinutes;
    private Instant submissionDeadline;
    private long gradingRevision;
    private boolean resultsAvailable;
    private LocalDate streakAwardedDay;
    private UUID studentId;
    private String studentPictureUrl;

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class AnswerDetail {
        private String question;
        private String studentAnswer;
        private boolean correct;
        private boolean retried;
        private ExerciseSnapshot exercise;
        private String serverCorrectAnswer;
    }
}
