package com.languageapp.backend.service;

import com.languageapp.backend.dto.response.VocabularyResponse;
import com.languageapp.backend.entity.Course;
import com.languageapp.backend.entity.StudentVocabulary;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.exception.ResourceNotFoundException;
import com.languageapp.backend.repository.StudentVocabularyRepository;
import com.languageapp.backend.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.Spy;

import java.time.Instant;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class VocabularyServiceTest {
    @org.mockito.Mock
    private com.languageapp.backend.service.CourseAccess courseAccess;
    @Spy
    private Clock clock = Clock.fixed(Instant.parse("2026-10-16T16:00:00Z"), ZoneOffset.UTC);

    @Mock
    private StudentVocabularyRepository vocabularyRepository;

    @InjectMocks
    private VocabularyService vocabularyService;

    @Mock
    private UserRepository userRepository;

    private User testUser;
    private Course testCourse;
    private StudentVocabulary testVocabulary;
    private final UUID VOCAB_ID = UUID.randomUUID();
    private final UUID COURSE_ID = UUID.randomUUID();
    private final String USER_EMAIL = "vau@gmail.com";

    @BeforeEach
    void setUp() {
        // ÚJ: Kurzus beállítása a teszteléshez a többnyelvűség miatt
        testCourse = new Course();
        testCourse.setCourseId(COURSE_ID);
        testCourse.setLanguageCode("en");

        testUser = new User();
        testUser.setEmail(USER_EMAIL);
        testUser.setUserId(UUID.randomUUID());
        testUser.setActiveCourse(testCourse); // A felhasználóhoz kötjük az aktív kurzust

        testVocabulary = new StudentVocabulary();
        testVocabulary.setVocabularyId(VOCAB_ID);
        testVocabulary.setUser(testUser);
        testVocabulary.setCourse(testCourse); // A szó is kap kurzust
        testVocabulary.setWord("apple");
        testVocabulary.setTranslation("alma");
        testVocabulary.setSrsLevel(0);
        testVocabulary.setNextPracticeAt(clock.instant());
    }

    @Test
    void getDueVocabularyForToday_ShouldReturnDueItems() {
        // Arrange
        when(userRepository.findByEmail(USER_EMAIL)).thenReturn(Optional.of(testUser));

        // A Mockito any() és eq() paramétereivel jelezzük az új kurzus alapú lekérdezést
        when(vocabularyRepository.findAllByUser_UserIdAndCourse_CourseIdAndNextPracticeAtLessThanEqualOrderByNextPracticeAtAsc(
                eq(testUser.getUserId()), eq(testCourse.getCourseId()), any(Instant.class)))
                .thenReturn(List.of(testVocabulary));

        // Act
        List<VocabularyResponse> result = vocabularyService.getDueVocabularyForToday(USER_EMAIL);

        // Assert
        assertNotNull(result, "A visszaadott lista nem lehet null");
        assertEquals(1, result.size(), "Pontosan 1 elemnek kell a listában lennie");
        assertEquals("apple", result.get(0).getWord(), "A szónak 'apple'-nek kell lennie");
        assertEquals(0, result.get(0).getSrsLevel(), "Az SRS szintnek egyeznie kell");
        assertFalse(result.get(0).isNewAddition(), "A lekérdezett szavaknál ez a flag false kell legyen");
    }

    @Test
    void getDueVocabularyForToday_UserNotFound_ShouldThrowException() {
        // Arrange
        String unknownEmail = "ghost@gmail.com";
        when(userRepository.findByEmail(unknownEmail)).thenReturn(Optional.empty());

        // Act & Assert
        assertThrows(ResourceNotFoundException.class, () -> {
            vocabularyService.getDueVocabularyForToday(unknownEmail);
        }, "Kivételt kell dobnia, ha a felhasználó nem létezik");

        // Ellenőrizzük, hogy ilyenkor biztosan nem futott-e le az adatbázis lekérdezés a szavakra (az új metódusnévvel)
        verify(vocabularyRepository, never())
                .findAllByUser_UserIdAndCourse_CourseIdAndNextPracticeAtLessThanEqualOrderByNextPracticeAtAsc(any(),
                        any(), any());
    }

    @Test
    void getVocabularyMap_ShouldReturnOnlyWordsWithSrsLevelThreeOrHigher() {
        // Arrange
        when(userRepository.findByEmail(USER_EMAIL)).thenReturn(Optional.of(testUser));

        // Készítünk egy 0-s és egy 3-as szintű szót a teszthez
        StudentVocabulary lowLevelVocab = new StudentVocabulary();
        lowLevelVocab.setWord("apple");
        lowLevelVocab.setSrsLevel(0);
        lowLevelVocab.setCourse(testCourse); // Új

        StudentVocabulary highLevelVocab = new StudentVocabulary();
        highLevelVocab.setWord("banana");
        highLevelVocab.setSrsLevel(3);
        highLevelVocab.setCourse(testCourse); // Új

        // Frissített metódushívás a courseId-val
        when(vocabularyRepository.findAllByUser_UserIdAndCourse_CourseIdOrderByFirstSeenAtDesc(testUser.getUserId(),
                testCourse.getCourseId()))
                .thenReturn(List.of(lowLevelVocab, highLevelVocab));

        // Act
        Map<String, Integer> result = vocabularyService.getVocabularyMap(USER_EMAIL);

        // Assert
        assertNotNull(result, "A visszaadott Map nem lehet null");
        assertEquals(1, result.size(), "Csak a 3-as vagy annál nagyobb szintű szavak kerülhetnek a Map-be");
        assertFalse(result.containsKey("apple"), "A 0-s szintű 'apple' nem lehet benne a szűrés miatt");
        assertTrue(result.containsKey("banana"), "A 3-as szintű 'banana' benne kell legyen");
        assertEquals(3, result.get("banana"));
    }

    @Test
    void getVocabularyMap_UserNotFound_ShouldThrowException() {
        // Arrange
        String unknownEmail = "ghost@gmail.com";
        when(userRepository.findByEmail(unknownEmail)).thenReturn(Optional.empty());

        // Act & Assert
        assertThrows(ResourceNotFoundException.class, () -> {
            vocabularyService.getVocabularyMap(unknownEmail);
        }, "Kivételt kell dobnia, ha a felhasználó nem létezik");

        // Frissített verify hívás
        verify(vocabularyRepository, never()).findAllByUser_UserIdAndCourse_CourseIdOrderByFirstSeenAtDesc(any(),
                any());
    }

}
