package com.languageapp.backend.validation;

import com.languageapp.backend.exception.BadRequestException;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class WordMatchingTest {
    private static final Map<String, String> KEY = Map.of("a", "A", "b", "B", "c", "C", "d", "D");

    @Test
    void retriesAreScopedToOneWordAndTheThirdWordHasNoErrorAllowance() {
        var first = WordMatching.move(KEY, null, new WordMatching.Move(0, "a", "B"));
        var second = WordMatching.move(KEY, first.progress(), new WordMatching.Move(1, "a", "C"));
        assertFalse(second.finished());
        assertEquals(2, second.progress().misses());
        assertEquals(second, WordMatching.move(KEY, second.progress(), new WordMatching.Move(0, "a", "B")));
        assertThrows(BadRequestException.class,
                () -> WordMatching.move(KEY, second.progress(), new WordMatching.Move(2, "b", "B")));
        var matched = WordMatching.move(KEY, second.progress(), new WordMatching.Move(2, "a", "A"));
        assertEquals(0, matched.progress().misses());
        assertEquals(1, matched.errorsAllowed());
        var next = WordMatching.move(KEY, matched.progress(), new WordMatching.Move(3, "b", "B"));
        assertEquals(0, next.errorsAllowed());
        var failed = WordMatching.move(KEY, next.progress(), new WordMatching.Move(4, "c", "D"));
        assertTrue(failed.finished());
        assertFalse(failed.correct());
        assertEquals(Map.of("a", "A", "b", "B"), failed.progress().pairs());
        assertEquals(failed, WordMatching.move(KEY, failed.progress(), new WordMatching.Move(5, "c", "C")));
    }

    @Test
    void completeStrictAnswersRequireEveryUniquePairAndIgnoreSubmissionOrder() {
        assertTrue(WordMatching.correct("d:D,b:B,c:C,a:A", KEY));
        assertFalse(WordMatching.correct("a:A,b:B,c:C", KEY));
        assertFalse(WordMatching.correct("a:A,b:B,c:C,d:C", KEY));
        assertFalse(WordMatching.correct("a:A,b:B,c:D,d:C", KEY));
    }
}
