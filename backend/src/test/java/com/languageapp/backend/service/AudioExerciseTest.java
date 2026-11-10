package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.ExerciseImportRequest;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.validation.AudioRules;
import com.languageapp.backend.exception.BadRequestException;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AudioExerciseTest {
    Exercise audio() {
        var e=new Exercise();e.setExerciseId(UUID.randomUUID());e.setType("TRANSLATION");e.setDifficulty("EASY");
        e.setAudioUrl("https://res.cloudinary.com/demo/video/upload/audio.mp3");
        e.setContent(new LinkedHashMap<>(Map.of("question","Hallgasd meg!","audioTranscript","The apple is red.",
                "audioLang","en","audioAlternative","Fordítsd le: az alma piros.","audioAlternativeLang","hu","audioAlternativeInAssignments",false)));
        e.setCorrectAnswer(Map.of("answer","The apple is red."));return e;
    }
    @Test void transcriptNeverAppearsInStartPayloadAndAlternativeHasIndependentAssignmentPolicy() {
        var e=audio();
        for(boolean strict:List.of(false,true)) {
            var prompt=StudentExerciseView.responses(List.of(e),strict).getFirst();
            assertFalse(prompt.getContent().containsKey("audioTranscript"));
            assertFalse(prompt.getContent().containsKey("audioAlternative"));
        }
        assertTrue(StudentExerciseView.exercises(List.of(e),false).getFirst().getContent().containsKey("audioAlternative"));
        e.getContent().put("audioAlternativeInAssignments",true);
        assertTrue(StudentExerciseView.responses(List.of(e),true).getFirst().getContent().containsKey("audioAlternative"));
        assertEquals("The apple is red.",e.getContent().get("audioTranscript"));
    }
    @Test void audioAllocationKeepsOriginalPromptMediaAndSolutionAfterCurriculumChanges() {
        var e=audio();var assignment=new ClassroomAssignment();assignment.setExercises(new ArrayList<>(List.of(e)));
        var s=new AssignmentSession();s.setAssignment(assignment);
        var allocation=new AssignmentAllocation(new AssignmentJson(tools.jackson.databind.json.JsonMapper.builder().build()));
        allocation.sessionExercises(s);
        e.setAudioUrl("/media/audio/changed.mp3");e.getContent().put("audioTranscript","Changed");e.setCorrectAnswer(Map.of("answer","Changed"));
        var restored=allocation.sessionExercises(s).getFirst();
        assertTrue(restored.getAudioUrl().contains("cloudinary"));assertEquals("The apple is red.",restored.getContent().get("audioTranscript"));
        assertEquals("The apple is red.",restored.getCorrectAnswer().get("answer"));
        assignment.setExercises(List.of());assertEquals(restored.getExerciseId(),allocation.sessionExercises(s).getFirst().getExerciseId());
    }
    @Test void mediaValidationRejectsDangerousUrlsAndRequiresExplicitAlternativePolicy() {
        for(String url:List.of("http://res.cloudinary.com/a.mp3","https://evil.test/a.mp3","//evil.test/a.mp3",
                "https://res.cloudinary.com@evil.test/a.mp3","/media/audio/../secret.mp3","/media/audio/%2e%2e/a.mp3",
                "data:audio/mp3;base64,AAA","https://res.cloudinary.com/a.svg","https://res.cloudinary.com/a.mp3#secret"))
            assertFalse(AudioRules.safeUrl(url),url);
        for(String url:List.of("/media/audio/lesson.mp3","https://res.cloudinary.com/demo/video/upload/a.m4a")) assertTrue(AudioRules.safeUrl(url),url);
        var e=audio();var request=new ExerciseImportRequest();request.setAudioUrl(e.getAudioUrl());request.setContent(e.getContent());
        assertDoesNotThrow(()->AudioRules.validate(request));
        request.getContent().remove("audioAlternativeInAssignments");
        assertTrue(assertThrows(BadRequestException.class,()->AudioRules.validate(request)).getMessage().contains("content.audioAlternativeInAssignments"));
    }
}
