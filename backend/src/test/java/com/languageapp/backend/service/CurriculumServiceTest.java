package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.ExerciseImportRequest;
import com.languageapp.backend.dto.request.LessonImportRequest;
import com.languageapp.backend.dto.request.TopicImportRequest;
import com.languageapp.backend.entity.Exercise;
import com.languageapp.backend.entity.Lesson;
import com.languageapp.backend.entity.LessonTopic;
import com.languageapp.backend.exception.ResourceNotFoundException;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.repository.ExerciseRepository;
import com.languageapp.backend.repository.LessonRepository;
import com.languageapp.backend.repository.LessonTopicRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CurriculumServiceTest {
    @Mock
    private com.languageapp.backend.repository.CourseRepository courseRepository;

    @Test
    void allBundledCurriculaPassTheSameSchemaAndAccessibilityChecksAsImports() throws Exception {
        var course = new com.languageapp.backend.entity.Course();
        course.setCourseId(UUID.randomUUID());
        when(courseRepository.findByLanguageCode(anyString())).thenAnswer(call -> {
            var selected = new com.languageapp.backend.entity.Course();
            selected.setCourseId(course.getCourseId());
            selected.setLanguageCode(call.getArgument(0));
            return Optional.of(selected);
        });
        when(topicRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        when(lessonRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        var mapper = tools.jackson.databind.json.JsonMapper.builder().build();
        int count = 0;
        for (String language : List.of("en", "de", "es")) {
            try (var input = getClass().getResourceAsStream("/data/curriculum-" + language + ".json")) {
                List<TopicImportRequest> topics = mapper.readValue(input,
                        new tools.jackson.core.type.TypeReference<List<TopicImportRequest>>() {
                        });
                curriculumService.importCurriculum(topics);
                count += topics.stream().flatMap(t -> t.getLessons().stream()).mapToInt(l -> l.getExercises().size())
                        .sum();
            }
        }
        verify(exerciseRepository, times(count)).save(any());
        assertTrue(count > 0);
    }

    private ExerciseImportRequest validChoice() {
        var request = new ExerciseImportRequest();
        request.setType("MULTIPLE_CHOICE");
        request.setDifficulty("EASY");
        request.setContent(new java.util.HashMap<>(
                java.util.Map.of("question", "Kérdés", "questionLang", "hu", "answerLang", "en", "options",
                        List.of("Apple", "Banana"))));
        request.setCorrectAnswer(java.util.Map.of("answer", "Apple"));
        return request;
    }

    @Test
    void translationAcceptsOnlyDistinctAuthorApprovedAlternatives() {
        var valid = validChoice();
        valid.setType("TRANSLATION");
        valid.setCorrectAnswer(Map.of("answer", "Apple", "acceptedAnswers", List.of("an apple", "the apple")));
        assertDoesNotThrow(() -> com.languageapp.backend.validation.CurriculumRules.exercise(valid));
        var duplicate = validChoice();
        duplicate.setType("TRANSLATION");
        duplicate.setCorrectAnswer(Map.of("answer", "Apple", "acceptedAnswers", List.of("apple!")));
        assertThrows(BadRequestException.class,
                () -> com.languageapp.backend.validation.CurriculumRules.exercise(duplicate));
        var otherType = validChoice();
        otherType.setCorrectAnswer(Map.of("answer", "Apple", "acceptedAnswers", List.of("an apple")));
        assertThrows(BadRequestException.class,
                () -> com.languageapp.backend.validation.CurriculumRules.exercise(otherType));
    }

    private ExerciseImportRequest validImageSelection() {
        var request = validChoice();
        request.setType("IMAGE_SELECT");
        request.getContent().remove("options");
        request.getContent().remove("answerLang");
        request.getContent().put("imageOptions", java.util.stream.IntStream.rangeClosed(1, 4)
                .mapToObj(index -> java.util.Map.of("id", String.valueOf(index),
                        "url", "/images/choice-" + index + ".png", "alt", index + ". képleírás"))
                .toList());
        request.setCorrectAnswer(java.util.Map.of("answer", "2"));
        return request;
    }

    @Test
    void imageSelectionRequiresFourDistinctAccessibleImagesAndOneMatchingAnswer() {
        when(lessonRepository.findById(mockLesson.getLessonId())).thenReturn(Optional.of(mockLesson));
        var valid = validImageSelection();
        curriculumService.importExercisesToExistingLesson(mockLesson.getLessonId(), List.of(valid));
        verify(exerciseRepository).save(argThat(exercise -> "IMAGE_SELECT".equals(exercise.getType())));

        var tooFew = validImageSelection();
        tooFew.getContent().put("imageOptions", ((List<?>) tooFew.getContent().get("imageOptions")).subList(0, 3));
        var wrongAnswer = validImageSelection();
        wrongAnswer.setCorrectAnswer(java.util.Map.of("answer", "5"));
        var unsupportedUrl = validImageSelection();
        var images = new java.util.ArrayList<Object>((List<?>) unsupportedUrl.getContent().get("imageOptions"));
        images.set(0, java.util.Map.of("id", "1", "url", "https://evil.test/pixel", "alt", "Első kép"));
        unsupportedUrl.getContent().put("imageOptions", images);
        for (var invalid : List.of(tooFew, wrongAnswer, unsupportedUrl))
            assertThrows(BadRequestException.class,
                    () -> curriculumService.importExercisesToExistingLesson(mockLesson.getLessonId(),
                            List.of(invalid)));
    }

    @Test
    void audioImportPersistsIndependentMediaForExistingAnswerTypes() {
        when(lessonRepository.findById(mockLesson.getLessonId())).thenReturn(Optional.of(mockLesson));
        for (String type : List.of("TRANSLATION", "MULTIPLE_CHOICE", "WORD_BANK", "IMAGE_CHOICE")) {
            var request = validChoice();
            request.setType(type);
            request.setAudioUrl("https://res.cloudinary.com/demo/video/upload/apple.mp3");
            request.getContent()
                    .putAll(java.util.Map.of("audioLang", "en", "audioTranscript", "Apple", "audioAlternative",
                            "Válaszd az alma megfelelőjét.", "audioAlternativeLang", "hu"));
            if (type.equals("TRANSLATION")) request.getContent().put("audioAlternativeInAssignments", false);
            if (type.equals("IMAGE_CHOICE")) {
                request.setImageUrl("/apple.png");
                request.getContent()
                        .putAll(java.util.Map.of("imageAlt", "Gyümölcs", "imageAltLang", "hu", "imagePurpose",
                                "informative"));
            }
            curriculumService.importExercisesToExistingLesson(mockLesson.getLessonId(), List.of(request));
        }
        var saved = ArgumentCaptor.forClass(Exercise.class);
        verify(exerciseRepository, times(4)).save(saved.capture());
        for (var exercise : saved.getAllValues()) {
            assertTrue(exercise.getAudioUrl().endsWith("apple.mp3"));
            assertEquals("Apple", exercise.getContent().get("audioTranscript"));
            assertFalse(exercise.getContent().containsKey("audioAlternativeInAssignments"));
        }
    }

    @Test
    void rejectsInvalidSchemaVariantsBeforeSavingAnyExercise() {
        when(lessonRepository.findById(mockLesson.getLessonId())).thenReturn(Optional.of(mockLesson));
        List<java.util.function.Consumer<ExerciseImportRequest>> mutations = List.of(
                r -> r.setType("UNSUPPORTED"), r -> r.setDifficulty("DYNAMIC"), r -> r.setCorrectAnswer(null),
                r -> r.setCorrectAnswer(java.util.Map.of("answer", 42)),
                r -> r.setCorrectAnswer(java.util.Map.of("answer", "...")),
                r -> r.setCorrectAnswer(java.util.Map.of("answer", "Pear")),
                r -> r.getContent().put("options", List.of("Apple", "apple")),
                r -> r.getContent().put("options", List.of(42, "Apple")), r -> r.getContent().remove("question"));
        for (var mutation : mutations) {
            var invalid = validChoice();
            mutation.accept(invalid);
            assertThrows(BadRequestException.class,
                    () -> curriculumService.importExercisesToExistingLesson(mockLesson.getLessonId(),
                            List.of(validChoice(), invalid)));
        }
        verifyNoInteractions(exerciseRepository);
    }

    @Test
    void wordBankChecksAvailableOccurrencesRatherThanOnlyDistinctWords() {
        when(lessonRepository.findById(mockLesson.getLessonId())).thenReturn(Optional.of(mockLesson));
        var request = validChoice();
        request.setType("WORD_BANK");
        request.setCorrectAnswer(java.util.Map.of("answer", "The the"));
        request.getContent().put("options", List.of("The"));
        assertThrows(BadRequestException.class,
                () -> curriculumService.importExercisesToExistingLesson(mockLesson.getLessonId(), List.of(request)));
        verifyNoInteractions(exerciseRepository);
        request.getContent().put("options", List.of("The", "the"));
        curriculumService.importExercisesToExistingLesson(mockLesson.getLessonId(), List.of(request));
        verify(exerciseRepository).save(any());
    }

    @Test
    void validatesTheEntireTopicBatchBeforePersistingItsFirstTopic() {
        var lesson = new LessonImportRequest();
        lesson.setTitle("Title");
        lesson.setExercises(List.of(validChoice()));
        var first = new TopicImportRequest();
        first.setTopicName("Valid");
        first.setLessons(List.of(lesson));
        var invalid = new TopicImportRequest();
        invalid.setTopicName(" ");
        assertThrows(BadRequestException.class, () -> curriculumService.importCurriculum(List.of(first, invalid)));
        verifyNoInteractions(courseRepository, topicRepository, lessonRepository, exerciseRepository);
    }

    @Test
    void boundsTheTotalLessonCountAcrossTopicsBeforeAnyDatabaseWork() {
        var lesson = new LessonImportRequest();
        lesson.setTitle("Empty lesson");
        var topic = new TopicImportRequest();
        topic.setTopicName("Topic");
        topic.setLessons(Collections.nCopies(11, lesson));
        assertThrows(BadRequestException.class,
                () -> curriculumService.importCurriculum(Collections.nCopies(100, topic)));
        verifyNoInteractions(courseRepository, topicRepository, lessonRepository, exerciseRepository);
    }

    @Mock
    private LessonTopicRepository topicRepository;

    @Mock
    private LessonRepository lessonRepository;

    @Mock
    private ExerciseRepository exerciseRepository;

    @InjectMocks
    private CurriculumService curriculumService;

    private LessonTopic mockTopic;
    private Lesson mockLesson;

    @BeforeEach
    void setUp() {
        mockTopic = new LessonTopic();
        mockTopic.setTopicId(UUID.randomUUID());
        mockTopic.setName("Test Topic");
        var course = new com.languageapp.backend.entity.Course();
        course.setCourseId(UUID.randomUUID());
        course.setLanguageCode("en");
        mockTopic.setCourse(course);

        mockLesson = new Lesson();
        mockLesson.setLessonId(UUID.randomUUID());
        mockLesson.setTitle("Test Lesson");
        mockLesson.setTopic(mockTopic);
    }

    @Test
    void importLessonsToExistingTopic_Success() {
        // Arrange
        UUID topicId = mockTopic.getTopicId();
        when(topicRepository.findById(topicId)).thenReturn(Optional.of(mockTopic));

        LessonImportRequest lessonReq = new LessonImportRequest();
        lessonReq.setTitle("New Lesson");
        lessonReq.setDifficulty("EASY");

        when(lessonRepository.save(any(Lesson.class))).thenAnswer(i -> i.getArguments()[0]);

        // Act
        curriculumService.importLessonsToExistingTopic(topicId, List.of(lessonReq));

        // Assert
        ArgumentCaptor<Lesson> lessonCaptor = ArgumentCaptor.forClass(Lesson.class);
        verify(lessonRepository, times(1)).save(lessonCaptor.capture());

        Lesson savedLesson = lessonCaptor.getValue();
        assertEquals("New Lesson", savedLesson.getTitle());
        assertEquals(mockTopic, savedLesson.getTopic(), "A leckének hozzá kell kapcsolódnia a témakörhöz");
    }

    @Test
    void importLessonsToExistingTopic_ThrowsExceptionWhenTopicNotFound() {
        // Arrange
        UUID fakeId = UUID.randomUUID();
        when(topicRepository.findById(fakeId)).thenReturn(Optional.empty());

        // Act & Assert
        assertThrows(ResourceNotFoundException.class, () ->
                curriculumService.importLessonsToExistingTopic(fakeId, Collections.emptyList())
        );
    }

    @Test
    void importExercisesToExistingLesson_Success() {
        // Arrange
        UUID lessonId = mockLesson.getLessonId();
        when(lessonRepository.findById(lessonId)).thenReturn(Optional.of(mockLesson));

        ExerciseImportRequest exerciseReq = new ExerciseImportRequest();
        exerciseReq.setType("MULTIPLE_CHOICE");
        exerciseReq.setDifficulty("EASY");
        exerciseReq.setCorrectAnswer(java.util.Map.of("answer", "Apple"));
        exerciseReq.setContent(
                java.util.Map.of("questionLang", "hu", "answerLang", "en", "question", "Kérdés", "options",
                        List.of("Apple", "Banana")));

        when(exerciseRepository.save(any(Exercise.class))).thenAnswer(i -> i.getArguments()[0]);

        // Act
        curriculumService.importExercisesToExistingLesson(lessonId, List.of(exerciseReq));

        // Assert
        ArgumentCaptor<Exercise> exerciseCaptor = ArgumentCaptor.forClass(Exercise.class);
        verify(exerciseRepository, times(1)).save(exerciseCaptor.capture());

        Exercise savedExercise = exerciseCaptor.getValue();
        assertEquals("MULTIPLE_CHOICE", savedExercise.getType());
        assertEquals(mockLesson, savedExercise.getLesson(), "A feladatnak hozzá kell kapcsolódnia a leckéhez");
    }

    private ExerciseImportRequest imageRequest() {
        var request = new ExerciseImportRequest();
        request.setType("IMAGE_CHOICE");
        request.setImageUrl("/images/test.png");
        request.setDifficulty("EASY");
        request.setCorrectAnswer(java.util.Map.of("answer", "Apfel"));
        request.setContent(new java.util.HashMap<>(java.util.Map.of("questionLang", "hu", "answerLang", "de",
                "imagePurpose", "visual-assessment", "imageAlt", "Képfelismerési szókincsfeladat", "imageAltLang", "hu",
                "question", "Képes kérdés", "options", List.of("Apfel", "Birne"))));
        return request;
    }

    @Test
    void importsVisualAssessmentWithoutDerivingAltFromAnswer() {
        when(lessonRepository.findById(mockLesson.getLessonId())).thenReturn(Optional.of(mockLesson));
        mockTopic.getCourse().setLanguageCode("de");
        var request = imageRequest();
        request.setCorrectAnswer(java.util.Map.of("answer", "Apfel"));
        curriculumService.importExercisesToExistingLesson(mockLesson.getLessonId(), List.of(request));
        verify(exerciseRepository).save(
                argThat(e -> e.getContent().get("imageAlt").equals("Képfelismerési szókincsfeladat")));
    }

    @Test
    void rejectsMissingImageAlternativeBeforeSavingAnyExercise() {
        when(lessonRepository.findById(mockLesson.getLessonId())).thenReturn(Optional.of(mockLesson));
        var invalid = imageRequest();
        invalid.getContent().remove("imageAlt");
        assertThrows(BadRequestException.class,
                () -> curriculumService.importExercisesToExistingLesson(mockLesson.getLessonId(),
                        List.of(imageRequest(), invalid)));
        verifyNoInteractions(exerciseRepository);
    }

    @Test
    void rejectsInconsistentMixedLanguageParts() {
        when(lessonRepository.findById(mockLesson.getLessonId())).thenReturn(Optional.of(mockLesson));
        var invalid = imageRequest();
        invalid.getContent().put("question", "Question");
        invalid.getContent().put("questionParts", List.of(java.util.Map.of("text", "Different", "lang", "en")));
        assertThrows(BadRequestException.class,
                () -> curriculumService.importExercisesToExistingLesson(mockLesson.getLessonId(), List.of(invalid)));
        verifyNoInteractions(exerciseRepository);
    }

    @Test
    void rejectsMissingImagePurposeWithReadableValidationError() {
        when(lessonRepository.findById(mockLesson.getLessonId())).thenReturn(Optional.of(mockLesson));
        var invalid = imageRequest();
        invalid.getContent().remove("imagePurpose");
        assertThrows(BadRequestException.class,
                () -> curriculumService.importExercisesToExistingLesson(mockLesson.getLessonId(), List.of(invalid)));
        verifyNoInteractions(exerciseRepository);
    }

    @Test
    void rejectsInvalidLanguageTag() {
        when(lessonRepository.findById(mockLesson.getLessonId())).thenReturn(Optional.of(mockLesson));
        var invalid = imageRequest();
        invalid.getContent().put("answerLang", "en_US");
        assertThrows(BadRequestException.class,
                () -> curriculumService.importExercisesToExistingLesson(mockLesson.getLessonId(), List.of(invalid)));
        verifyNoInteractions(exerciseRepository);
    }

    private ExerciseImportRequest hintRequest() {
        var request = imageRequest();
        request.getContent().put("hint", "alma = Apfel");
        request.getContent().put("hintDirection", "hu-to-target");
        request.getContent().put("hintParts", List.of(java.util.Map.of("text", "alma = ", "lang", "hu"),
                java.util.Map.of("text", "Apfel", "lang", "de")));
        return request;
    }

    @Test
    void importsExplicitHintLanguagesWithoutReversingOrChangingTheText() {
        when(lessonRepository.findById(mockLesson.getLessonId())).thenReturn(Optional.of(mockLesson));
        mockTopic.getCourse().setLanguageCode("de");
        var request = hintRequest();
        curriculumService.importExercisesToExistingLesson(mockLesson.getLessonId(), List.of(request));
        verify(exerciseRepository).save(argThat(e -> e.getContent().equals(request.getContent())));
    }

    @Test
    void rejectsHintWithoutDirectionOrLanguagePartsBeforeSaving() {
        when(lessonRepository.findById(mockLesson.getLessonId())).thenReturn(Optional.of(mockLesson));
        mockTopic.getCourse().setLanguageCode("de");
        var request = hintRequest();
        request.getContent().remove("hintDirection");
        assertThrows(BadRequestException.class,
                () -> curriculumService.importExercisesToExistingLesson(mockLesson.getLessonId(), List.of(request)));
        request.getContent().put("hintDirection", "hu-to-target");
        request.getContent().remove("hintParts");
        assertThrows(BadRequestException.class,
                () -> curriculumService.importExercisesToExistingLesson(mockLesson.getLessonId(), List.of(request)));
        verifyNoInteractions(exerciseRepository);
    }

    @Test
    void rejectsHintPartsThatChangeTheDisplayedTextOrUseInvalidLanguage() {
        when(lessonRepository.findById(mockLesson.getLessonId())).thenReturn(Optional.of(mockLesson));
        mockTopic.getCourse().setLanguageCode("de");
        var request = hintRequest();
        request.getContent().put("hintParts", List.of(java.util.Map.of("text", "Other", "lang", "de")));
        assertThrows(BadRequestException.class,
                () -> curriculumService.importExercisesToExistingLesson(mockLesson.getLessonId(), List.of(request)));
        request.getContent().put("hintParts", List.of(java.util.Map.of("text", "alma = Apfel", "lang", "de_DE")));
        assertThrows(BadRequestException.class,
                () -> curriculumService.importExercisesToExistingLesson(mockLesson.getLessonId(), List.of(request)));
        verifyNoInteractions(exerciseRepository);
    }
}
