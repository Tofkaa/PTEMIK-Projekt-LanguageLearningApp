package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.ExerciseSubmission;
import com.languageapp.backend.dto.request.LessonSubmitRequest;
import com.languageapp.backend.dto.request.TeacherGradeRequest;
import com.languageapp.backend.dto.response.AssignmentSessionResponse;
import com.languageapp.backend.dto.response.ExerciseSnapshot;
import com.languageapp.backend.dto.response.MistakeDTO;
import com.languageapp.backend.entity.AssignmentSession;
import com.languageapp.backend.entity.Exercise;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.repository.AssignmentSessionRepository;
import com.languageapp.backend.validation.WordMatching;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Server evaluation and teacher publication. The facade authorizes and locks before these operations; no independent
 * transaction.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class AssignmentGrading {
    private final AssignmentAllocation allocation;
    private final AssignmentJson savedJson;
    private final AssignmentSessionRepository sessionRepository;
    private final EvaluationService evaluationService;
    private final StreakService streakService;
    private final AssignmentEvents events;

    void finishSession(AssignmentSession session, List<ExerciseSubmission> submitted, Instant finishedAt,
            boolean expired) {
        List<Exercise> assignmentExercises = allocation.sessionExercises(session);
        List<MistakeDTO> mistakes = new ArrayList<>();
        List<ExerciseSubmission> rawAnswers = submitted != null ? submitted : List.of();
        allocation.validateAnswers(assignmentExercises, rawAnswers);

        LessonSubmitRequest dummyRequest = new LessonSubmitRequest();
        dummyRequest.setAnswers(rawAnswers);
        dummyRequest.setTimeTakenSeconds(0);

        EvaluationService.EvaluationDetails details = evaluationService.calculateEvaluationDetails(
                assignmentExercises,
                dummyRequest,
                mistakes
        );

        // Dinamikus feladatszámítás
        int totalExercises = assignmentExercises.size();

        int correctCount = details.getCorrectCount();
        int finalScore = totalExercises == 0 ? 0 : (int) Math.round(((double) correctCount / totalExercises) * 100);

        session.setFinishedAt(finishedAt);
        session.setFinalScore(finalScore);

        List<AssignmentSessionResponse.AnswerDetail> detailedAnswers = new ArrayList<>();
        boolean hasSavedAnswer = false;

        // Hogy a tanár lássa a hiányzó kérdéseket is, végigmegyünk a kiosztott feladatokon
        List<Exercise> targetExercises = assignmentExercises;

        for (Exercise ex : targetExercises) {
            ExerciseSubmission studentSub = rawAnswers.stream()
                    .filter(sub -> sub.getExerciseId().equals(ex.getExerciseId()))
                    .findFirst()
                    .orElse(null);

            String questionText = "Ismeretlen kérdés";
            if (ex.getContent() != null) {
                if (ex.getContent().containsKey("question")) {
                    questionText = ex.getContent().get("question").toString();
                } else {
                    questionText = ex.getType();
                }
            }

            boolean isCorrect = false;
            boolean isRetried = false;
            boolean matching = WordMatching.TYPE.equals(ex.getType());
            String studentAnswerText = "Nincs válasz (Időtúllépés)";

            if (studentSub != null) {
                isRetried = studentSub.isRetried();
                studentAnswerText = studentSub.getAnswer() != null ? studentSub.getAnswer().toString() : "Nincs válasz";
                hasSavedAnswer |= !matching && !studentAnswerText.isBlank();

                isCorrect = true;
                for (MistakeDTO m : mistakes) {
                    if (m.getExerciseId() != null && m.getExerciseId().equals(ex.getExerciseId())) {
                        isCorrect = false;
                        break;
                    }
                }
            }

            String serverCorrectAnswer = null;
            if (matching) {
                var board = ex.getContent().get("matching");
                if (studentSub != null) {
                    var description = WordMatching.describe(board, studentAnswerText);
                    hasSavedAnswer |= !description.isBlank();
                    studentAnswerText = description.isEmpty() ? "Nincs válasz" : description;
                }
                var key = WordMatching.key(ex.getCorrectAnswer());
                serverCorrectAnswer = WordMatching.describe(board, WordMatching.encode(key));
            } else if (ex.getCorrectAnswer() != null) {
                java.util.Map<String, Object> ca = ex.getCorrectAnswer();
                if (ca.containsKey("answer")) {
                    serverCorrectAnswer = ca.get("answer").toString();
                } else if (ca.containsKey("translation")) {
                    serverCorrectAnswer = ca.get("translation").toString();
                } else if (ca.containsKey("text")) {
                    serverCorrectAnswer = ca.get("text").toString();
                } else {
                    serverCorrectAnswer = ca.values().iterator().next().toString();
                }
            }

            detailedAnswers.add(new AssignmentSessionResponse.AnswerDetail(
                    questionText,
                    studentAnswerText,
                    isCorrect,
                    isRetried,
                    ExerciseSnapshot.from(ex),
                    serverCorrectAnswer
            ));
        }

        try {
            session.setRawAnswers(savedJson.write(detailedAnswers));
        } catch (Exception e) {
            throw new IllegalStateException("A válaszok mentése nem sikerült.", e);
        }

        sessionRepository.save(session);
        events.notifyAfterCommit(List.of(session.getAssignment().getClassroom().getTeacher().getEmail()));

        User student = session.getUser();
        if (student.isActive() && student.getRole() != Role.DELETED
                && (!expired || hasSavedAnswer)) {
            session.setStreakAwardedDay(streakService.updateActivity(student, finishedAt));
        }

        log.info("assignment.submitted");
    }

    void validateGrade(TeacherGradeRequest request) {
        if (request.getTeacherScore() == null || request.getTeacherScore() < 0 || request.getTeacherScore() > 100
                || request.getRevision() == null || request.getRevision() < 0
                || request.getTeacherComment() != null && request.getTeacherComment().length() > 4000)
            throw new BadRequestException(
                    "A pontszám 0 és 100 közötti egész szám, a megjegyzés legfeljebb 4000 karakter, és érvényes " +
                            "mentési verzió szükséges.");
    }

    long saveGrade(AssignmentSession session, TeacherGradeRequest request) {
        if (session.getFinishedAt() == null) throw new com.languageapp.backend.exception.ConflictException(
                "Folyamatban lévő próbálkozás még nem értékelhető.");
        if (session.getDraftRevision() != request.getRevision())
            throw new com.languageapp.backend.exception.ConflictException(
                    "Az értékelés közben megváltozott. Töltsd be a legfrissebb értékelést, és vesd össze a saját " +
                            "módosításaiddal.");

        Integer previous = session.getDraftTeacherScore();
        if (previous == null) previous = session.getTeacherScore();
        if (previous == null) previous = session.getFinalScore();
        if (!java.util.Objects.equals(previous, request.getTeacherScore()) && request.getScoreChangeReason() == null) {
            throw new BadRequestException("A pontszám módosításához válassz indoklást.");
        }

        session.setDraftTeacherScore(request.getTeacherScore());
        session.setDraftTeacherComment(request.getTeacherComment());
        session.setDraftRevision(session.getDraftRevision() + 1);

        sessionRepository.save(session);
        return session.getDraftRevision();
    }

    void publishGrade(AssignmentSession session) {
        session.setTeacherScore(session.getDraftTeacherScore());
        session.setTeacherComment(session.getDraftTeacherComment());
        session.setDraftTeacherScore(null);
        session.setDraftTeacherComment(null);
        session.setGraded(true);
        session.setDraftRevision(session.getDraftRevision() + 1);
    }
}
