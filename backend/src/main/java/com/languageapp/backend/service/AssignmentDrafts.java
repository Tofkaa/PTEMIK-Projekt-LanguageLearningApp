package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.AssignmentDraftRequest;
import com.languageapp.backend.dto.request.ExerciseSubmission;
import com.languageapp.backend.entity.AssignmentSession;
import com.languageapp.backend.entity.Exercise;
import com.languageapp.backend.exception.BadRequestException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Draft revisions, queue validation and accepted snapshot recovery. Deadline checks remain in the caller transaction.
 */
@Component
@RequiredArgsConstructor
class AssignmentDrafts {
    private final AssignmentJson savedJson;
    private final AssignmentAllocation allocation;

    AssignmentDraftRequest draft(AssignmentSession s) {
        if (s.getDraftState() == null) return null;
        try {
            return savedJson.draft(s.getDraftState());
        } catch (tools.jackson.core.JacksonException e) {
            throw new IllegalStateException("Invalid saved draft", e);
        }
    }

    void checkRevision(AssignmentSession s, Long revision) {
        if (revision == null || revision != s.getDraftRevision())
            throw new com.languageapp.backend.exception.ConflictException(
                    "A próbálkozás egy másik ablakban megváltozott. Töltsd újra a szerveren mentett állapotot; az " +
                            "itteni nem mentett módosítások nem írják felül azt.");
    }

    String validateAndEncode(AssignmentSession s, AssignmentDraftRequest request, List<Exercise> exercises) {
        checkRevision(s, request.getRevision());
        allocation.validateAnswers(exercises, request.getAnswers());
        List<UUID> base = exercises.stream().map(Exercise::getExerciseId).toList();
        var queue = request.getQueue();
        if (queue == null || queue.size() < base.size() || queue.size() > base.size() * 2
                || !queue.subList(0, base.size()).equals(base) ||
                queue.stream().anyMatch(idValue -> !base.contains(idValue))
                || (!(s.getAssignment().isAllowRetries() && s.getAssignment().isHasFeedback()) &&
                queue.size() != base.size())
                || queue.stream().anyMatch(idValue -> java.util.Collections.frequency(queue, idValue) > 2)
                || request.getCurrentIndex() < 0 || request.getCurrentIndex() >= queue.size()
                || request.getCurrentAnswer() == null || request.getCurrentAnswer().length() > 10000)
            throw new BadRequestException("Érvénytelen folytatási állapot.");
        return savedJson.write(request);
    }

    List<ExerciseSubmission> expiryAnswers(AssignmentSession s) {
        AssignmentDraftRequest saved = draft(s);
        List<ExerciseSubmission> answers = saved == null ? new ArrayList<>() : new ArrayList<>(saved.getAnswers());
        if (saved != null && !saved.isReviewing() && !saved.getCurrentAnswer().isBlank()) {
            UUID current = saved.getQueue().get(saved.getCurrentIndex());
            boolean retried = answers.stream().anyMatch(a -> a.getExerciseId().equals(current));
            answers.removeIf(a -> a.getExerciseId().equals(current));
            ExerciseSubmission answer = new ExerciseSubmission();
            answer.setExerciseId(current);
            answer.setAnswer(saved.getCurrentAnswer());
            answer.setRetried(retried);
            answers.add(answer);
        }
        return answers;
    }
}
