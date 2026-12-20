package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.AssignmentDraftRequest;
import com.languageapp.backend.dto.response.AssignmentSessionResponse.AnswerDetail;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.DeserializationFeature;

import java.util.List;
import java.util.UUID;

/**
 * Typed readers for persisted assignments, derived from the application's configured mapper.
 * Old snapshots may omit primitive flags; preserve their Jackson 2 defaults without relaxing HTTP input.
 */
@Component
class AssignmentJson {
    private final ObjectMapper mapper;
    private final ObjectReader answers;
    private final ObjectReader allocation;
    private final ObjectReader draft;

    AssignmentJson(ObjectMapper mapper) {
        this.mapper = mapper;
        answers = legacy(mapper.readerFor(new TypeReference<List<AnswerDetail>>() {
        }));
        allocation = legacy(mapper.readerFor(new TypeReference<List<UUID>>() {
        }));
        draft = legacy(mapper.readerFor(AssignmentDraftRequest.class));
    }

    private static ObjectReader legacy(ObjectReader reader) {
        return reader.without(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    String write(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (tools.jackson.core.JacksonException failure) {
            throw new IllegalStateException("A mentés nem sikerült.", failure);
        }
    }

    List<AnswerDetail> answers(String value) {
        return answers.readValue(value);
    }

    List<UUID> allocation(String value) {
        return allocation.readValue(value);
    }

    List<com.languageapp.backend.entity.LessonAttempt.AllocatedExercise> audioAllocation(String value) {
        return legacy(mapper.readerFor(
                new TypeReference<List<com.languageapp.backend.entity.LessonAttempt.AllocatedExercise>>() {
                })).readValue(value);
    }

    AssignmentDraftRequest draft(String value) {
        return draft.readValue(value);
    }
}
