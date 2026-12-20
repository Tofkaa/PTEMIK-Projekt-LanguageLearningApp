package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.AssignmentCreateRequest;
import com.languageapp.backend.dto.response.ListViews;
import com.languageapp.backend.enums.AssignmentGenerationMode;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class RefactoredJsonContractTest {
    private final JsonMapper json=JsonMapper.builder().build();

    @Test void challengeTurnNameAndStatusKeepTheirWireContract() {
        var row=json.readValue("{\"isMyTurn\":true,\"status\":\"PENDING\"}",ListViews.ChallengeRow.class);
        var tree=json.readTree(json.writeValueAsString(row));
        assertTrue(tree.path("isMyTurn").asBoolean());
        assertFalse(tree.has("myTurn"));
        assertEquals("PENDING",tree.path("status").asText());
        assertTrue(tree.path("winnerName").isNull());
    }

    @Test void nullableLegacyVocabularyFieldsRemainNull() {
        var row=json.readValue("{\"srsLevel\":null,\"mastered\":null}",ListViews.VocabularyRow.class);
        var tree=json.readTree(json.writeValueAsString(row));
        assertTrue(tree.path("mastered").isNull());
        assertTrue(tree.path("srsLevel").isNull());
    }

    @Test void generationModeUsesTheExistingNamesAndRejectsUnknownValues() {
        assertNull(json.readValue("{}",AssignmentCreateRequest.class).getGenerationMode());
        for(var mode:AssignmentGenerationMode.values())
            assertEquals(mode,json.readValue("{\"generationMode\":\""+mode.name()+"\"}",AssignmentCreateRequest.class).getGenerationMode());
        assertThrows(tools.jackson.core.JacksonException.class,
                ()->json.readValue("{\"generationMode\":\"TYPO\"}",AssignmentCreateRequest.class));
    }
}
