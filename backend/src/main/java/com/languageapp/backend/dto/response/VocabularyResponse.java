package com.languageapp.backend.dto.response;

import lombok.Builder;
import lombok.Data;
import java.time.Instant;
import java.util.UUID;
import java.util.List;

@Data
@Builder
public class VocabularyResponse {
    private UUID vocabularyId;
    private String word;
    private String translation;
    private String provider;
    private List<String> acceptedMeanings;
    private int srsLevel;
    private Instant nextPracticeAt;
    private boolean isNewAddition;
}
