package com.languageapp.backend.dto.response;

import com.languageapp.backend.validation.WordMatching;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import java.util.List;
import java.util.UUID;

@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
@Data
@Builder
@lombok.NoArgsConstructor
@AllArgsConstructor
public class DynamicExerciseDTO {
    private UUID exerciseId;
    private String type;
    private String question;
    private String targetWord;
    private String correctAnswer;
    private List<String> options;
    private String hint;
    private String questionLang;
    private String answerLang;
    private String provider;
    private List<LanguagePart> questionParts;
    private WordMatching.Board matching;

    public record LanguagePart(String text, String lang) {}
}
