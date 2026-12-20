package com.languageapp.backend.dto.request;

import lombok.Data;
import java.util.UUID;

@Data
public class ChallengeCreateRequest {
    @jakarta.validation.constraints.NotNull
    private UUID opponentId;
    @jakarta.validation.constraints.NotNull
    private UUID lessonId;
    @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(7)
    private int expiresInDays;
    private String difficulty;
}