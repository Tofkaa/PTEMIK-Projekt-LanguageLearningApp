package com.languageapp.backend.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Response DTO provided when a student initiates or resumes an assignment session.
 * Includes the session ID and server-side start time for synchronized timing.
 */
@Data
@AllArgsConstructor
public class AssignmentStartResponse {
    private UUID sessionId;
    private Instant startedAt;
    private Integer timeLimitMinutes;
    private boolean allowRetries;
    private boolean hasFeedback;
    private List<ExerciseSnapshot> exercises;
    private UUID classroomId;
    private AssignmentTimingResponse timing;
    private UUID courseId;
    private String courseCode;
    private boolean dictionaryEnabled;

    public AssignmentStartResponse(UUID sessionId,Instant startedAt,Integer limit,boolean retries,boolean feedback,
            List<ExerciseSnapshot> exercises,UUID classroomId,AssignmentTimingResponse timing,UUID course,String code) {
        this(sessionId,startedAt,limit,retries,feedback,exercises,classroomId,timing,course,code,true);
    }
}
