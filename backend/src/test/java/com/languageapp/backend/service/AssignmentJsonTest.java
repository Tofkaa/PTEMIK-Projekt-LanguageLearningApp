package com.languageapp.backend.service;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class AssignmentJsonTest {
    @ParameterizedTest
    @ValueSource(strings={"",",\"correct\":null,\"retried\":null"})
    void legacyAnswerFlagsDefaultToFalseWithoutRelaxingTheApplicationMapper(String flags) {
        String raw="[{\"question\":\"Question\",\"serverCorrectAnswer\":\"Historical answer\""+flags+"}]";
        var mapper=JsonMapper.builder().build();
        var answers=new AssignmentJson(mapper).answers(raw);
        assertEquals("Historical answer",answers.getFirst().getServerCorrectAnswer());
        assertFalse(answers.getFirst().isCorrect());
        assertFalse(answers.getFirst().isRetried());
        assertTrue(mapper.isEnabled(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES));
    }
}
