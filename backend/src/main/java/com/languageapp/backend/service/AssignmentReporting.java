package com.languageapp.backend.service;

import com.languageapp.backend.dto.response.*;
import com.languageapp.backend.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Scalar classroom read models. Called only by authorized, read-only AssignmentService entry points.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class AssignmentReporting {
    private final ClassroomAssignmentRepository assignmentRepository;
    private final ClassroomMemberRepository classroomMemberRepository;
    private final AssignmentSessionRepository sessionRepository;
    private final AssignmentJson savedJson;
    private final org.springframework.jdbc.core.JdbcTemplate listJdbc;

    /**
     * Only called after the public entry point has authorized the classroom.
     */
    ClassroomStatisticsResponse statistics(UUID classroomId, boolean publishedOnly) {
        long assignmentCount = assignmentRepository.countByClassroom_ClassroomId(classroomId);
        var students = classroomMemberRepository.findAcceptedStudents(classroomId);
        Map<UUID, AssignmentSessionRepository.StudentStatistics> byStudent = new HashMap<>();
        var scoreRows = publishedOnly ? sessionRepository.aggregatePublishedClassroomStatistics(classroomId)
                : sessionRepository.aggregateClassroomStatistics(classroomId);
        scoreRows.forEach(row -> byStudent.put(row.getUserId(), row));
        List<ClassroomStatisticsResponse.StudentProgressDTO> progressList = new ArrayList<>();
        for (var student : students) {
            var row = byStudent.get(student.getUserId());
            progressList.add(new ClassroomStatisticsResponse.StudentProgressDTO(
                    student.getName(), student.getEmail(), row == null ? 0 : Math.toIntExact(row.getCompletedCount()),
                    row == null ? 0.0 : Math.round(row.getAverageScore() * 10.0) / 10.0,
                    row == null ? "Nincs adat" : row.getLastActivity().toString(),
                    student.getUserId(), student.getProfilePictureUrl()));
        }

        double totalAvg = progressList.stream()
                .mapToDouble(ClassroomStatisticsResponse.StudentProgressDTO::getAverageScore)
                .filter(a -> a > 0).average().orElse(0.0);


        return new ClassroomStatisticsResponse(
                Math.round(totalAvg * 10.0) / 10.0,
                Math.toIntExact(assignmentCount),
                progressList
        );
    }

    ClassroomAnalyticsResponse analytics(UUID classroomId) {
        var assignments = assignmentRepository.findAnalyticsHeaders(classroomId);
        var students = classroomMemberRepository.findAcceptedStudents(classroomId);
        var bestSessions = sessionRepository.findBestClassroomAnalyticsSessions(classroomId);
        Map<UUID, Map<UUID, AssignmentSessionRepository.BestAnalyticsSession>> byStudent = new HashMap<>();
        Map<UUID, List<AssignmentSessionResponse.AnswerDetail>> parsed = new HashMap<>();
        Set<UUID> fallbackIds = new HashSet<>();
        for (var session : bestSessions) {
            byStudent.computeIfAbsent(session.getUserId(), key -> new HashMap<>())
                    .put(session.getAssignmentId(), session);
            List<AssignmentSessionResponse.AnswerDetail> answers = parseAnalyticsAnswers(session);
            parsed.put(session.getSessionId(), answers);
            for (var answer : answers) {
                if (answer != null && !answer.isCorrect() && answer.getExercise() != null
                        && answer.getExercise().getExerciseId() != null && answer.getServerCorrectAnswer() == null)
                    fallbackIds.add(answer.getExercise().getExerciseId());
            }
        }
        Map<AssignmentExerciseKey, String> fallbackAnswers = loadAnalyticsFallbackAnswers(classroomId, fallbackIds);
        List<ClassroomAnalyticsResponse.AssignmentHeaderDTO> headers = assignments.stream()
                .map(a -> ClassroomAnalyticsResponse.AssignmentHeaderDTO.builder()
                        .assignmentId(a.getAssignmentId().toString()).title(a.getTitle()).build()).toList();
        List<ClassroomAnalyticsResponse.StudentHeatmapRowDTO> heatmapData = new ArrayList<>();
        Map<String, ClassroomAnalyticsResponse.FrequentMistakeDTO> globalMistakes = new HashMap<>();
        for (var student : students) {
            Map<String, Integer> scores = new HashMap<>();
            var studentSessions = byStudent.getOrDefault(student.getUserId(), Map.of());
            for (var assignment : assignments) {
                var session = studentSessions.get(assignment.getAssignmentId());
                scores.put(assignment.getAssignmentId().toString(), session == null ? null : session.getScore());
                if (session == null) continue;
                for (var answer : parsed.get(session.getSessionId())) {
                    if (answer == null || answer.isCorrect() || answer.getExercise() == null ||
                            answer.getExercise().getExerciseId() == null) continue;
                    UUID exerciseId = answer.getExercise().getExerciseId();
                    String correctAnswer = answer.getServerCorrectAnswer() != null ? answer.getServerCorrectAnswer()
                            : fallbackAnswers.get(new AssignmentExerciseKey(assignment.getAssignmentId(), exerciseId));
                    var existing = globalMistakes.get(exerciseId.toString());
                    if (existing == null) {
                        globalMistakes.put(exerciseId.toString(),
                                ClassroomAnalyticsResponse.FrequentMistakeDTO.builder()
                                        .question(answer.getQuestion()).mistakeCount(1)
                                        .assignmentTitle(assignment.getTitle())
                                        .exercise(answer.getExercise()).serverCorrectAnswer(correctAnswer).build());
                    } else {
                        existing.setMistakeCount(existing.getMistakeCount() + 1);
                        if (existing.getServerCorrectAnswer() == null && correctAnswer != null)
                            existing.setServerCorrectAnswer(correctAnswer);
                    }
                }
            }
            heatmapData.add(ClassroomAnalyticsResponse.StudentHeatmapRowDTO.builder()
                    .studentName(student.getName()).studentEmail(student.getEmail()).studentId(student.getUserId())
                    .studentPictureUrl(student.getProfilePictureUrl()).scores(scores).build());
        }

        // 4. Sort and Extract Top 5 Mistakes
        List<ClassroomAnalyticsResponse.FrequentMistakeDTO> topMistakes = globalMistakes.values().stream()
                .sorted((a, b) -> Integer.compare(b.getMistakeCount(), a.getMistakeCount()))
                .limit(5)
                .toList();

        return ClassroomAnalyticsResponse.builder()
                .assignmentHeaders(headers)
                .heatmapData(heatmapData)
                .topMistakes(topMistakes)
                .build();
    }

    private record AssignmentExerciseKey(UUID assignmentId, UUID exerciseId) {
    }

    private List<AssignmentSessionResponse.AnswerDetail> parseAnalyticsAnswers(
            AssignmentSessionRepository.BestAnalyticsSession session) {
        if (session.getRawAnswers() == null) return List.of();
        try {
            List<AssignmentSessionResponse.AnswerDetail> answers = savedJson.answers(session.getRawAnswers());
            return answers == null ? List.of() : answers;
        } catch (Exception failure) {
            // Parser messages may contain student answers: keep them out of operational logs.
            log.warn("assignment.analytics.invalid");
            return List.of();
        }
    }

    private Map<AssignmentExerciseKey, String> loadAnalyticsFallbackAnswers(UUID classroomId, Set<UUID> exerciseIds) {
        Map<AssignmentExerciseKey, String> result = new HashMap<>();
        List<UUID> ids = new ArrayList<>(exerciseIds);
        // Bound the SQL parameter list; no per-student, per-assignment, or per-answer queries.
        for (int offset = 0; offset < ids.size(); offset += 500) {
            for (var row : assignmentRepository.findAnswerReferences(classroomId,
                    ids.subList(offset, Math.min(offset + 500, ids.size())))) {
                String answer = analyticsAnswerText(row.correctAnswer());
                if (answer != null) result.put(new AssignmentExerciseKey(row.assignmentId(), row.exerciseId()), answer);
            }
        }
        return result;
    }

    private String analyticsAnswerText(Map<String, Object> values) {
        if (values == null || values.isEmpty()) return null;
        Object answer = values.containsKey("answer") ? values.get("answer")
                : values.containsKey("translation") ? values.get("translation")
                : values.containsKey("text") ? values.get("text") : values.values().iterator().next();
        return answer == null ? null : answer.toString();
    }

    AssignmentSubmissionSummary submissionSummary(UUID id) {
        var summary = listJdbc.queryForMap("""
                select count(*) as total,
                       coalesce(round(avg(coalesce(draft_teacher_score, teacher_score, final_score))), 0) as average,
                       count(*) filter (where is_graded) as published,
                       count(*) filter (where draft_teacher_score is not null) as saved,
                       count(*) filter (where not is_graded and draft_teacher_score is null and final_score is not null) as automatic
                from assignment_sessions where assignment_id = ? and finished_at is not null
                """, id);
        var hardest = listJdbc.queryForList(
                "select answer->>'question' as question,count(*) as count from assignment_sessions s cross join " +
                        "lateral jsonb_array_elements(coalesce(nullif(s.raw_answers,''),'[]')::jsonb) answer where s" +
                        ".assignment_id=? and s.finished_at is not null and answer->>'correct'='false' group by " +
                        "answer->>'question' order by count(*) desc,answer->>'question' asc limit 1",
                id);
        var item = hardest.isEmpty() ? null : hardest.getFirst();
        return new AssignmentSubmissionSummary(((Number) summary.get("total")).longValue(),
                (java.math.BigDecimal) summary.get("average"), ((Number) summary.get("published")).longValue(),
                ((Number) summary.get("saved")).longValue(), ((Number) summary.get("automatic")).longValue(),
                item == null ? null : new AssignmentSubmissionSummary.HardestQuestion((String) item.get("question"),
                        ((Number) item.get("count")).longValue()));
    }
}
