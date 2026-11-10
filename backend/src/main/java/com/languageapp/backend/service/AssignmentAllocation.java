package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.ExerciseSubmission;
import com.languageapp.backend.entity.AssignmentSession;
import com.languageapp.backend.entity.Exercise;
import com.languageapp.backend.exception.BadRequestException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Immutable exercise allocation and answer scope. Caller owns the session lock and transaction. */
@Component
@RequiredArgsConstructor
class AssignmentAllocation {
    private final AssignmentJson savedJson;

    /** Persist allocation once. Reloading can never re-roll the subset or its order. */
    List<Exercise> sessionExercises(AssignmentSession s) {
        List<Exercise> pool = s.getAssignment().getExercises();
        if (s.getAllocatedExerciseIds() == null) {
            List<Exercise> chosen = new ArrayList<>(pool);
            boolean subset = com.languageapp.backend.enums.AssignmentGenerationMode.RANDOM_SUBSET.name().equals(s.getAssignment().getGenerationMode());
            if (s.getAssignment().isRandomized() || subset) java.util.Collections.shuffle(chosen);
            Integer count = s.getAssignment().getQuestionCount();
            if (subset && count != null && count > 0)
                chosen = new ArrayList<>(chosen.subList(0, Math.min(count, chosen.size())));
            s.setAllocatedExerciseIds(savedJson.write(chosen.stream().map(Exercise::getExerciseId).toList()));
            return withAudioSnapshot(s,chosen);
        }
        try {
            List<UUID> ids = savedJson.allocation(s.getAllocatedExerciseIds());
            var audio = s.getAllocatedAudioExercises()==null ? List.<Exercise>of() : savedJson.audioAllocation(s.getAllocatedAudioExercises()).stream().map(com.languageapp.backend.entity.LessonAttempt.AllocatedExercise::asExercise).toList();
            return withAudioSnapshot(s,ids.stream().map(id -> java.util.stream.Stream.concat(audio.stream(),pool.stream()).filter(e -> id.equals(e.getExerciseId())).findFirst()
                    .orElseThrow(() -> new BadRequestException("A kiosztott feladat megváltozott. Kérj segítséget a tanártól."))).toList());
        } catch (tools.jackson.core.JacksonException e) { throw new IllegalStateException("Invalid exercise allocation", e); }
    }

    private List<Exercise> withAudioSnapshot(AssignmentSession session,List<Exercise> exercises) {
        if(session.getAllocatedAudioExercises()==null) session.setAllocatedAudioExercises(savedJson.write(exercises.stream()
                .filter(e -> e.getAudioUrl()!=null).map(com.languageapp.backend.entity.LessonAttempt.AllocatedExercise::capture).toList()));
        return exercises;
    }

    void validateAnswers(List<Exercise> exercises, List<ExerciseSubmission> answers) {
        com.languageapp.backend.validation.AnswerLimits.requireSubmissions(answers,
                com.languageapp.backend.validation.AnswerLimits.MAX_ASSIGNMENT_SUBMISSIONS);
        var allowed = exercises.stream().map(Exercise::getExerciseId).collect(java.util.stream.Collectors.toSet());
        var seen = new java.util.HashSet<UUID>();
        for (ExerciseSubmission a : answers) {
            if (a == null || !allowed.contains(a.getExerciseId()) || !seen.add(a.getExerciseId()) || a.getAnswer() == null
                    || a.getAnswer().toString().length() > 10000) throw new BadRequestException("Érvénytelen vagy ismételt feladatválasz.");
        }
    }

}
