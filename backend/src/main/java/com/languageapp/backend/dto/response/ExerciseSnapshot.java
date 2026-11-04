package com.languageapp.backend.dto.response;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.languageapp.backend.entity.Exercise;
import lombok.Getter;
import lombok.Setter;
import lombok.NoArgsConstructor;
import java.util.Map;
import java.util.UUID;

/** Stable exercise transport fields. Persistence relationships and model solutions are never part of this type. */
@Getter @Setter @NoArgsConstructor
@JsonIgnoreProperties({"lesson", "correctAnswer"})
public class ExerciseSnapshot {
    private UUID exerciseId;
    private String difficulty;
    private String type;
    private Map<String,Object> content;
    private String audioUrl;
    private String imageUrl;
    private boolean active = true;

    public static ExerciseSnapshot from(Exercise source) {
        var result=new ExerciseSnapshot();
        result.setExerciseId(source.getExerciseId());result.setDifficulty(source.getDifficulty());result.setType(source.getType());
        result.setContent(source.getContent());result.setAudioUrl(source.getAudioUrl());result.setImageUrl(source.getImageUrl());
        result.setActive(source.isActive());return result;
    }
}
