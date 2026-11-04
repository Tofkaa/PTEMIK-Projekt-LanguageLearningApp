package com.languageapp.backend.service;

import com.languageapp.backend.repository.*;
import java.time.Clock;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/** Real internal policies around the existing repository/clock/transport test doubles. */
final class AssignmentTestModules {
    private AssignmentTestModules() { }

    static void wire(AssignmentService facade, AssignmentAccommodationRepository accommodations,
            AssignmentSessionRepository sessions, Clock clock, EvaluationService evaluation,
            StreakService streak, SseService sse) {
        var mapper = JsonMapper.builder().build();
        var json = new AssignmentJson(mapper);
        var allocation = new AssignmentAllocation(json);
        var events = new AssignmentEvents(sse);
        ReflectionTestUtils.setField(facade, "objectMapper", mapper);
        ReflectionTestUtils.setField(facade, "savedJson", json);
        ReflectionTestUtils.setField(facade, "allocation", allocation);
        ReflectionTestUtils.setField(facade, "timing", new AssignmentTiming(accommodations, sessions, clock));
        ReflectionTestUtils.setField(facade, "drafts", new AssignmentDrafts(json, allocation));
        ReflectionTestUtils.setField(facade, "events", events);
        ReflectionTestUtils.setField(facade, "grading", new AssignmentGrading(allocation, json, sessions, evaluation, streak, events));
    }
}
