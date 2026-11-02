package com.languageapp.backend.service;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;
class ChallengeRulesTest {
    @Test void serverTimeRoundsFractionsUpWithoutIntegerOverflow() {
        Instant start=Instant.parse("2026-11-02T12:00:00Z");
        assertEquals(0,ChallengeRules.elapsedSeconds(start,start));
        assertEquals(1,ChallengeRules.elapsedSeconds(start,start.plusNanos(1)));
        assertEquals(60,ChallengeRules.elapsedSeconds(start,start.plusSeconds(60)));
        assertEquals(61,ChallengeRules.elapsedSeconds(start,start.plusSeconds(60).plusNanos(1)));
        assertEquals(Integer.MAX_VALUE,ChallengeRules.elapsedSeconds(start,start.plusSeconds((long)Integer.MAX_VALUE+1)));
    }
    @Test void missingOrFutureStartsCannotCreateAFakeZeroDuration() {
        Instant end=Instant.parse("2026-11-02T12:00:00Z");
        assertThrows(com.languageapp.backend.exception.ConflictException.class,()->ChallengeRules.elapsedSeconds(null,end));
        assertThrows(com.languageapp.backend.exception.ConflictException.class,()->ChallengeRules.elapsedSeconds(end.plusSeconds(1),end));
    }
}
