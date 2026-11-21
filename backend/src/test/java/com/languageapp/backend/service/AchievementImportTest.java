package com.languageapp.backend.service;

import com.languageapp.backend.entity.Achievement;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.exception.ConflictException;
import com.languageapp.backend.repository.AchievementRepository;
import com.languageapp.backend.validation.AchievementImportRules;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class AchievementImportTest {
    private final ObjectMapper json = new ObjectMapper();
    private final AchievementRepository achievements = mock(AchievementRepository.class);
    private final AdminService audit = mock(AdminService.class);
    private final AuditTrail trail = mock(AuditTrail.class);
    private final AdminImportService imports = new AdminImportService(mock(CurriculumService.class), audit, trail, achievements);

    @Test
    void validatesShippedDefinitionsAndCalculatesActualRewardWithoutWrites() throws Exception {
        try (var resource = getClass().getResourceAsStream("/data/achievements-seed.json")) {
            var cards = imports.previewAchievements(json.readTree(resource));
            var milestone = cards.stream().filter(card -> card.criteria().equals(Map.of("type", "LESSON_COUNT", "target", 50)))
                    .findFirst().orElseThrow();
            assertEquals(25, milestone.rewardPoints());
            assertTrue(milestone.active());
        }
        verify(achievements, never()).saveAll(anyList());
        verify(achievements, never()).lockBootstrapImports();
        verifyNoInteractions(audit, trail);
    }

    @Test
    void bothPathsRejectInvalidRowsWithoutWritingAnyAwards() {
        var input = json.readTree("""
                [{"name":"Első","criteria":{"type":"FIRST_LESSON"}},
                 {"name":"Második","criteria":{"type":"LESSON_COUNT","target":0}}]
                """);
        var previewError = assertThrows(BadRequestException.class, () -> imports.previewAchievements(input));
        var importError = assertThrows(BadRequestException.class, () -> imports.achievements(input, "admin"));
        assertEquals(previewError.getMessage(), importError.getMessage());
        assertTrue(importError.getMessage().startsWith("$[1].criteria.target"));
        verifyNoInteractions(achievements, audit, trail);
    }

    @Test
    void saveRechecksNamesUnderTheImportLock() {
        var input = json.readTree("""
                [{"name":"Tíz lecke","criteria":{"type":"LESSON_COUNT","target":"10"},"active":false}]
                """);
        var card = imports.previewAchievements(input).getFirst();
        assertEquals(10, card.rewardPoints());
        assertEquals(10, card.criteria().get("target"));
        assertFalse(card.active());

        var existing = new Achievement();
        existing.setName("Tíz lecke");
        when(achievements.findByNameIn(List.of(existing.getName()))).thenReturn(List.of(existing));
        clearInvocations(achievements);
        assertThrows(ConflictException.class, () -> imports.achievements(input, "admin"));
        var order = inOrder(achievements);
        order.verify(achievements).lockBootstrapImports();
        order.verify(achievements).findByNameIn(List.of(existing.getName()));
        verify(achievements, never()).saveAll(anyList());
        verifyNoInteractions(audit, trail);
    }

    @Test
    void importRejectsAnExistingIdAndUnknownCriteria() {
        var update = json.readTree("""
                [{"name":"Teszt","achievementId":"5568767e-1847-4b36-8a68-37dfa588a8d9","criteria":{"type":"FIRST_LESSON"}}]
                """);
        var unknown = json.readTree("""
                [{"name":"Teszt","criteria":{"type":"UNKNOWN"}}]
                """);
        assertTrue(assertThrows(BadRequestException.class, () -> AchievementImportRules.parse(update))
                .getMessage().startsWith("$[0].achievementId"));
        assertTrue(assertThrows(BadRequestException.class, () -> AchievementImportRules.parse(unknown))
                .getMessage().startsWith("$[0].criteria.type"));
    }
}
