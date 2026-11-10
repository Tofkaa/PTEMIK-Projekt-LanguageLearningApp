package com.languageapp.backend.dto.response;

import lombok.Data;

import java.util.UUID;

@Data
@lombok.NoArgsConstructor
public class MistakeDTO {
    private UUID exerciseId;
    private String question;
    private String submittedAnswer;
    private String correctAnswer;
    private ExerciseSnapshot exercise;
    public MistakeDTO(UUID exerciseId, String question, String submittedAnswer, String correctAnswer) {
        this.exerciseId=exerciseId;this.question=question;this.submittedAnswer=submittedAnswer;this.correctAnswer=correctAnswer;
    }
}
