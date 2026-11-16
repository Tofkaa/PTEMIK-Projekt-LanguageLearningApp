package com.languageapp.backend.validation;

import com.languageapp.backend.dto.request.ExerciseImportRequest;
import com.languageapp.backend.exception.BadRequestException;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class CurriculumRulesImageSelectTest {
    private ExerciseImportRequest valid() {
        var request = new ExerciseImportRequest();
        request.setType("IMAGE_SELECT");
        request.setDifficulty("EASY");
        request.setContent(new HashMap<>(Map.of("question", "Melyik képen van alma?", "questionLang", "hu",
                "imageOptions", new ArrayList<>(List.of(
                        Map.of("id", "1", "url", "/images/apple.png", "alt", "Alma"),
                        Map.of("id", "2", "url", "/images/pear.png", "alt", "Körte"),
                        Map.of("id", "3", "url", "/images/peach.png", "alt", "Barack"),
                        Map.of("id", "4", "url", "/images/plum.png", "alt", "Szilva"))))));
        request.setCorrectAnswer(Map.of("answer", "1"));
        return request;
    }
    @Test void acceptsFourImagesAndTheirMatchingAnswerId() {
        assertDoesNotThrow(() -> CurriculumRules.exercise(valid()));
    }
    @Test void rejectsMissingImagesDuplicateSourceAndWrongAnswer() {
        var shortList = valid();
        shortList.getContent().put("imageOptions", ((List<?>) shortList.getContent().get("imageOptions")).subList(0, 3));
        assertThrows(BadRequestException.class, () -> CurriculumRules.exercise(shortList));
        var wrongAnswer = valid(); wrongAnswer.setCorrectAnswer(Map.of("answer", "5"));
        assertThrows(BadRequestException.class, () -> CurriculumRules.exercise(wrongAnswer));
        var duplicate = valid();
        var options = (List<Object>) duplicate.getContent().get("imageOptions");
        options.set(1, Map.of("id", "2", "url", "/images/apple.png", "alt", "Körte"));
        assertThrows(BadRequestException.class, () -> CurriculumRules.exercise(duplicate));
        var external = valid();
        ((List<Object>) external.getContent().get("imageOptions")).set(0,
                Map.of("id", "1", "url", "https://evil.test/pixel", "alt", "Alma"));
        assertThrows(BadRequestException.class, () -> CurriculumRules.exercise(external));
    }
}
