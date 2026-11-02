package com.languageapp.backend.service;
import com.languageapp.backend.entity.Exercise;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class StudentExerciseViewTest {
    @Test void copiesPromptAndMediaWithoutSolutionsOrMutatingTheManagedSource() {
        Exercise e=new Exercise();e.setExerciseId(UUID.randomUUID());e.setType("MULTIPLE_CHOICE");e.setDifficulty("EASY");e.setAudioUrl("audio");e.setImageUrl("image");e.setCorrectAnswer(Map.of("answer","secret"));
        e.setContent(new LinkedHashMap<>(Map.of("question","Prompt","answerLang","en","hintParts",List.of(Map.of("text","hint")),"options",List.of(Map.of("text","A","is_correct",true)),"answer_hash","secret")));
        var strict=StudentExerciseView.exercises(List.of(e),true).getFirst();assertNotSame(e,strict);assertNull(strict.getCorrectAnswer());assertNull(strict.getLesson());assertEquals("audio",strict.getAudioUrl());assertEquals("image",strict.getImageUrl());
        assertEquals(Map.of("question","Prompt","answerLang","en","options",List.of(Map.of("text","A"))),strict.getContent());
        assertTrue(e.getContent().containsKey("answer_hash"));assertNotNull(e.getCorrectAnswer());
        assertTrue(StudentExerciseView.exercises(List.of(e),false).getFirst().getContent().containsKey("hintParts"));
    }
    @Test void nullableLegacyContentRemainsRepresentable() {assertNull(StudentExerciseView.exercises(List.of(new Exercise()),true).getFirst().getContent());}
}
