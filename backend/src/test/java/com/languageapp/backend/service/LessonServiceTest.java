package com.languageapp.backend.service;

import com.languageapp.backend.dto.response.ExerciseResponse;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.exception.ForbiddenException;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LessonServiceTest {
    @org.mockito.Mock
    private com.languageapp.backend.service.CourseAccess courseAccess;

    @Mock
    private LessonRepository lessonRepository;
    @Mock
    private MasteryService masteryService;
    @Mock
    private UserRepository userRepository;
    @Mock
    private ChallengeRepository challengeRepository;
    @Mock
    private CourseRepository courseRepository;
    @Mock
    private UserDifficultyCalculator userDifficultyCalculator;
    @Mock
    private ProgressRepository progressRepository;

    @InjectMocks
    private LessonService lessonService;

    private User student;
    private Lesson lesson;
    private Exercise exercise;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(lessonService, "exerciseSalt", "titkos_teszt_so");

        Course course = new Course();
        course.setCourseId(UUID.randomUUID());
        course.setLanguageCode("en");

        student = new User();
        student.setUserId(UUID.randomUUID());
        student.setEmail("diak@test.com");
        student.setVerified(true);
        student.setRole(Role.STUDENT); // Enum kezelés stringgé alakításhoz ha szükséges!
        student.setActiveCourse(course);

        LessonTopic topic = new LessonTopic();
        topic.setActive(true);
        topic.setCourse(course);

        lesson = new Lesson();
        lesson.setLessonId(UUID.randomUUID());
        lesson.setActive(true);
        lesson.setTopic(topic);

        exercise = new Exercise();
        exercise.setExerciseId(UUID.randomUUID());
        exercise.setType("TYPING");
        exercise.setActive(true);
        exercise.setLesson(lesson);
        exercise.setCorrectAnswer(Map.of("answer", "alma"));
        exercise.setDifficulty("EASY");

        lesson.setExercises(List.of(exercise));
    }

    @Test
    void getExercisesByLessonId_ShouldHashTheEvaluationForm() throws Exception {
        exercise.setCorrectAnswer(Map.of("answer", " ÁR-TŰRŐ,   TÜKÖRFÚRÓGÉP! "));
        // Alapértelmezett nehézség (EASY) visszaadása a kalkulátortól
        when(userDifficultyCalculator.determineTargetDifficulty(any())).thenReturn("EASY");

        when(userRepository.findByEmail(student.getEmail())).thenReturn(Optional.of(student));
        when(lessonRepository.findById(lesson.getLessonId())).thenReturn(Optional.of(lesson));

        List<ExerciseResponse> responses = lessonService.getExercisesByLessonId(lesson.getLessonId(),
                student.getEmail(), null);

        assertEquals(1, responses.size(), "A megfelelő nehézségű feladatnak be kell kerülnie a válaszba.");
        ExerciseResponse response = responses.get(0);

        String canonical = "ártűrő tükörfúrógéptitkos_teszt_so";
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(java.util.HexFormat.of().formatHex(digest), response.getAnswerHash());
    }

    @Test
    void imageSelectionDoesNotExposeAnEasyToReverseAnswerHash() {
        exercise.setType("IMAGE_SELECT");
        exercise.setContent(Map.of("question", "Melyik kép az alma?", "imageOptions", List.of(
                Map.of("id", "1", "url", "/images/apple.png", "alt", "Alma"),
                Map.of("id", "2", "url", "/images/pear.png", "alt", "Körte"),
                Map.of("id", "3", "url", "/images/peach.png", "alt", "Barack"),
                Map.of("id", "4", "url", "/images/plum.png", "alt", "Szilva"))));
        exercise.setCorrectAnswer(Map.of("answer", "1"));
        when(userDifficultyCalculator.determineTargetDifficulty(any())).thenReturn("EASY");
        when(userRepository.findByEmail(student.getEmail())).thenReturn(Optional.of(student));
        when(lessonRepository.findById(lesson.getLessonId())).thenReturn(Optional.of(lesson));
        var response = lessonService.getExercisesByLessonId(lesson.getLessonId(), student.getEmail(), null).getFirst();
        assertNull(response.getAnswerHash());
        assertEquals(4, ((List<?>) response.getContent().get("imageOptions")).size());
    }

    @Test
    void challengeExercisePreviewRequiresARecordedStart() {
        when(userRepository.findByEmail(student.getEmail())).thenReturn(Optional.of(student));
        when(lessonRepository.findById(lesson.getLessonId())).thenReturn(Optional.of(lesson));
        assertThrows(com.languageapp.backend.exception.ConflictException.class, () ->
                lessonService.getExercisesByLessonId(lesson.getLessonId(), student.getEmail(), UUID.randomUUID()));
        verifyNoInteractions(challengeRepository);
    }

    @Test
    void dashboardUsesOneSnapshotAndKeepsHungarianTopicOrderingAndAllMasteryFields() {
        var first = mock(LessonRepository.CourseLesson.class);
        var second = mock(LessonRepository.CourseLesson.class);
        UUID firstId = UUID.randomUUID(), secondId = UUID.randomUUID(), firstTopic = UUID.randomUUID(), secondTopic =
                UUID.randomUUID();
        when(first.getLessonId()).thenReturn(firstId);
        when(first.getTopicId()).thenReturn(firstTopic);
        when(first.getTopicName()).thenReturn("Alapok");
        when(second.getLessonId()).thenReturn(secondId);
        when(second.getTopicId()).thenReturn(secondTopic);
        when(second.getTopicName()).thenReturn("Ételek");
        var state = new MasteryService.LessonMastery(List.of("EASY", "MEDIUM"), List.of("EASY"), true, "EASY", false);
        var complete = new MasteryService.LessonMastery(List.of("EASY"), List.of("EASY"), true, "EASY", true);
        when(userRepository.findByEmail(student.getEmail())).thenReturn(Optional.of(student));
        when(userDifficultyCalculator.determineTargetDifficulty(student)).thenReturn("HARD");
        when(masteryService.getCourseSnapshot(student)).thenReturn(
                new MasteryService.CourseSnapshot(List.of(second, first), Map.of(firstId, state, secondId, complete),
                        java.util.Set.of(secondTopic)));
        var result = lessonService.getAllLessonsForUser(student.getEmail());
        assertEquals(List.of(firstId, secondId),
                result.stream().map(com.languageapp.backend.dto.response.LessonResponse::getLessonId).toList());
        assertEquals(List.of("EASY", "MEDIUM"), result.getFirst().getAvailableDifficulties());
        assertEquals(List.of("EASY"), result.getFirst().getCompletedDifficulties());
        assertFalse(result.getFirst().isMastered());
        assertTrue(result.getLast().isMastered());
        assertTrue(result.getLast().isTopicMastered());
        assertEquals("HARD", result.getFirst().getDifficulty());
        verify(masteryService).getCourseSnapshot(student);
        verifyNoMoreInteractions(masteryService);
        verifyNoInteractions(progressRepository, lessonRepository);
    }
}
