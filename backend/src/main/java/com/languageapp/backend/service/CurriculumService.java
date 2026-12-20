package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.ExerciseImportRequest;
import com.languageapp.backend.dto.request.LessonImportRequest;
import com.languageapp.backend.dto.request.TopicImportRequest;
import com.languageapp.backend.entity.Course;
import com.languageapp.backend.entity.Exercise;
import com.languageapp.backend.entity.Lesson;
import com.languageapp.backend.entity.LessonTopic;
import com.languageapp.backend.exception.ResourceNotFoundException;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.repository.CourseRepository;
import com.languageapp.backend.repository.ExerciseRepository;
import com.languageapp.backend.repository.LessonRepository;
import com.languageapp.backend.repository.LessonTopicRepository;
import com.languageapp.backend.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/**
 * Service responsible for managing curriculum data (Topics, Lessons, Exercises).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CurriculumService {
    private static final int IMPORT_LIMIT = com.languageapp.backend.validation.CurriculumRules.MAX_ITEMS;

    private final LessonTopicRepository topicRepository;
    private final LessonRepository lessonRepository;
    private final ExerciseRepository exerciseRepository;
    private final CourseRepository courseRepository;
    private final UserRepository users;
    private final AuditTrail auditTrail;

    @Transactional
    public void importCurriculum(List<TopicImportRequest> requests) {
        importCurriculumForActor(requests, null);
    }

    @Transactional
    public void importCurriculum(List<TopicImportRequest> requests, String email) {
        importCurriculumForActor(requests, actor(email));
    }

    private void importCurriculumForActor(List<TopicImportRequest> requests, UUID actor) {
        com.languageapp.backend.validation.CurriculumRules.list(requests,
                com.languageapp.backend.validation.CurriculumRules.MAX_TOPICS);
        int total = 0;
        int totalLessons = 0;
        for (var request : requests) {
            validateTopic(request);
            totalLessons += request.getLessons() == null ? 0 : request.getLessons().size();
            if (totalLessons > IMPORT_LIMIT)
                throw new BadRequestException("Egy import legfeljebb 1000 leckét tartalmazhat.");
            if (request.getLessons() != null) for (var lesson : request.getLessons())
                if (lesson.getExercises() != null) total += lesson.getExercises().size();
        }
        if (total > IMPORT_LIMIT) throw new BadRequestException("Egy import legfeljebb 1000 feladatot tartalmazhat.");
        for (var request : requests) importTopicAndLessons(request, actor);
    }

    @Transactional
    public void importTopicAndLessons(TopicImportRequest request) {
        importTopicAndLessons(request, null);
    }

    private void importTopicAndLessons(TopicImportRequest request, UUID actor) {
        validateTopic(request);
        topicRepository.lockBootstrapImports();
        log.info("curriculum.import.started");
        Course course = CourseSelection.resolve(courseRepository, request.getCourseId(), request.getCourseCode());
        if (request.getLessons() != null) for (var lesson : request.getLessons())
            if (lesson.getExercises() != null)
                for (var exercise : lesson.getExercises()) validateCourseExercise(course.getLanguageCode(), exercise);

        LessonTopic topic = new LessonTopic();
        topic.setName(request.getTopicName());
        topic.setDescription(request.getDescription());
        topic.setCourse(course);

        LessonTopic savedTopic = topicRepository.save(topic);
        if (actor != null) {
            auditTrail.success(actor, "TOPIC_IMPORTED", "TOPIC", savedTopic.getTopicId(),
                    null, CurriculumAudit.topic(savedTopic), null);
        }
        log.info("curriculum.topic.saved");

        if (request.getLessons() != null) {
            importLessonsInternal(savedTopic, request.getLessons(), actor);
        }
        log.info("Curriculum import completed successfully.");
    }

    @Transactional
    public void importLessonsToExistingTopic(UUID topicId, List<LessonImportRequest> lessonRequests) {
        importLessonsToExistingTopicForActor(topicId, lessonRequests, null);
    }

    @Transactional
    public void importLessonsToExistingTopic(UUID topicId, List<LessonImportRequest> lessonRequests, String email) {
        importLessonsToExistingTopicForActor(topicId, lessonRequests, actor(email));
    }

    private void importLessonsToExistingTopicForActor(UUID topicId, List<LessonImportRequest> lessonRequests,
            UUID actor) {
        com.languageapp.backend.validation.CurriculumRules.list(lessonRequests, IMPORT_LIMIT);
        log.info("curriculum.lessons.importing");

        LessonTopic existingTopic = topicRepository.findById(topicId)
                .orElseThrow(() -> new ResourceNotFoundException("Topic nem található az importáláshoz!"));

        validateLessons(lessonRequests);
        for (var lesson : lessonRequests)
            if (lesson.getExercises() != null) for (var exercise : lesson.getExercises())
                validateCourseExercise(existingTopic.getCourse().getLanguageCode(), exercise);

        importLessonsInternal(existingTopic, lessonRequests, actor);
    }

    @Transactional
    public void importExercisesToExistingLesson(UUID lessonId, List<ExerciseImportRequest> exerciseRequests) {
        importExercisesToExistingLessonForActor(lessonId, exerciseRequests, null);
    }

    @Transactional
    public void importExercisesToExistingLesson(UUID lessonId, List<ExerciseImportRequest> exerciseRequests,
            String email) {
        importExercisesToExistingLessonForActor(lessonId, exerciseRequests, actor(email));
    }

    private void importExercisesToExistingLessonForActor(UUID lessonId, List<ExerciseImportRequest> exerciseRequests,
            UUID actor) {
        com.languageapp.backend.validation.CurriculumRules.list(exerciseRequests, IMPORT_LIMIT);
        log.info("curriculum.exercises.importing");

        Lesson lesson = lessonRepository.findById(lessonId)
                .orElseThrow(() -> new ResourceNotFoundException("Lecke nem található az importáláshoz!"));

        validateExercises(exerciseRequests);
        for (var exercise : exerciseRequests)
            validateCourseExercise(lesson.getTopic().getCourse().getLanguageCode(), exercise);

        importExercisesInternal(lesson, exerciseRequests, actor);
    }

    private UUID actor(String email) {
        return users.findByEmail(email).orElseThrow().getUserId();
    }

    private void importLessonsInternal(LessonTopic parentTopic, List<LessonImportRequest> lessonRequests, UUID actor) {
        for (LessonImportRequest lessonReq : lessonRequests) {
            Lesson lesson = new Lesson();
            lesson.setTopic(parentTopic);
            lesson.setTitle(lessonReq.getTitle());
            lesson.setOrderIndex(lessonReq.getOrderIndex());
            lesson.setDescription(lessonReq.getDescription());
            lesson.setLanguage(lessonReq.getLanguage());

            Lesson savedLesson = lessonRepository.save(lesson);
            if (actor != null) {
                auditTrail.success(actor, "LESSON_IMPORTED", "LESSON", savedLesson.getLessonId(),
                        null, CurriculumAudit.lesson(savedLesson), null);
            }

            if (lessonReq.getExercises() != null) {
                importExercisesInternal(savedLesson, lessonReq.getExercises(), actor);
            }
        }
    }

    private void importExercisesInternal(Lesson parentLesson, List<ExerciseImportRequest> exerciseRequests,
            UUID actor) {
        for (ExerciseImportRequest exerciseReq : exerciseRequests) {
            createExercise(parentLesson, exerciseReq, actor, true);
        }
    }

    Exercise createExercise(Lesson parentLesson, ExerciseImportRequest exerciseReq, UUID actor, boolean active) {
        Exercise exercise = new Exercise();
        exercise.setLesson(parentLesson);
        exercise.setActive(active);
        applyExerciseDefinition(exercise, exerciseReq);
        Exercise savedExercise = exerciseRepository.save(exercise);
        if (actor != null) {
            auditTrail.success(actor, "EXERCISE_IMPORTED", "EXERCISE", savedExercise.getExerciseId(),
                    null, CurriculumAudit.exercise(savedExercise), null);
        }
        return savedExercise;
    }

    void applyExerciseDefinition(Exercise exercise, ExerciseImportRequest exerciseReq) {
        exercise.setType(exerciseReq.getType());
        exercise.setDifficulty(exerciseReq.getDifficulty());
        var content = new LinkedHashMap<>(exerciseReq.getContent());
        content.remove("audioAlternativeInAssignments");
        exercise.setCorrectAnswer(exerciseReq.getCorrectAnswer());
        if (com.languageapp.backend.validation.WordMatching.TYPE.equals(exercise.getType())) {
            var matching = com.languageapp.backend.validation.WordMatching.create(
                    com.languageapp.backend.validation.WordMatching.authored(
                            exerciseReq.getCorrectAnswer().get("pairs")),
                    exercise.getLesson().getTopic().getCourse().getLanguageCode());
            content.put("matching", matching.board());
            var solution = new java.util.LinkedHashMap<>(exercise.getCorrectAnswer());
            solution.put("key", matching.key());
            exercise.setCorrectAnswer(solution);
        }
        exercise.setContent(content);
        exercise.setAudioUrl(exerciseReq.getAudioUrl());

        exercise.setImageUrl(exerciseReq.getImageUrl());
    }

    public void validateTopic(TopicImportRequest request) {
        com.languageapp.backend.validation.CurriculumRules.topic(request);
        if (request.getLessons() != null) validateLessons(request.getLessons());
    }

    private void validateLessons(List<LessonImportRequest> requests) {
        com.languageapp.backend.validation.CurriculumRules.list(requests, IMPORT_LIMIT);
        int total = 0;
        for (var lesson : requests) {
            com.languageapp.backend.validation.CurriculumRules.lesson(lesson);
            if (lesson.getExercises() != null) {
                validateExercises(lesson.getExercises());
                total += lesson.getExercises().size();
            }
        }
        if (total > IMPORT_LIMIT) throw new BadRequestException("Egy import legfeljebb 1000 feladatot tartalmazhat.");
    }

    private void validateExercises(List<ExerciseImportRequest> requests) {
        com.languageapp.backend.validation.CurriculumRules.list(requests, IMPORT_LIMIT);
        for (var request : requests) {
            com.languageapp.backend.validation.CurriculumRules.exercise(request);
            validateAccessibilityMetadata(request);
        }
    }

    private void validateAccessibilityMetadata(ExerciseImportRequest request) {
        var content = request.getContent();
        if (content == null) throw new BadRequestException("A feladat content mezője kötelező.");
        requireLanguage(content.get("questionLang"));
        if (!"IMAGE_SELECT".equals(request.getType())) requireLanguage(content.get("answerLang"));
        if (content.get("hint") instanceof String hint && !hint.isBlank()) {
            if (!"hu-to-target".equals(content.get("hintDirection")) || !content.containsKey("hintParts")) {
                throw new BadRequestException(
                        "Tipphez hintDirection: hu-to-target és nyelvjelölt hintParts szükséges.");
            }
        }
        for (String field : List.of("question", "hint")) {
            String partsField = field + "Parts";
            if (!content.containsKey(partsField)) continue;
            if (!(content.get(partsField) instanceof List<?> parts) || parts.isEmpty()) {
                throw new BadRequestException("A " + partsField + " nem üres szövegrészlista kell legyen.");
            }
            StringBuilder textValue = new StringBuilder();
            for (var part : parts) {
                if (!(part instanceof java.util.Map<?, ?> segment) || !(segment.get("text") instanceof String text)) {
                    throw new BadRequestException("Minden " + partsField + " elemhez text és lang szükséges.");
                }
                requireLanguage(segment.get("lang"));
                if (textValue.length() + text.length() > 10_000)
                    throw new BadRequestException("Túl hosszú nyelvjelölt szöveg.");
                textValue.append(text);
            }
            if (!textValue.toString().equals(content.get(field))) {
                throw new BadRequestException(
                        "A " + partsField + " szövege pontosan egyezzen a " + field + " értékével.");
            }
        }
        boolean hasImage = request.getImageUrl() != null && !request.getImageUrl().isBlank()
                || content.get("imageUrl") instanceof String image && !image.isBlank();
        if ("IMAGE_CHOICE".equals(request.getType()) && !hasImage)
            throw new BadRequestException("A képes feladathoz kép szükséges.");
        if (hasImage) {
            if (!(content.get("imageAlt") instanceof String alt) || alt.isBlank()
                    || !(content.get("imagePurpose") instanceof String purpose)
                    || !List.of("informative", "visual-assessment").contains(purpose)) {
                throw new BadRequestException(
                        "Képhez imageAlt és imagePurpose (informative vagy visual-assessment) szükséges.");
            }
            requireLanguage(content.get("imageAltLang"));
        }
    }

    public void validateCourseExercise(String courseCode, ExerciseImportRequest exercise) {
        com.languageapp.backend.validation.CurriculumRules.exercise(exercise);
        validateAccessibilityMetadata(exercise);
        String target = java.util.Locale.forLanguageTag(courseCode).getLanguage();
        if (exercise.getAudioUrl() != null &&
                !java.util.Locale.forLanguageTag((String) exercise.getContent().get("audioLang")).getLanguage()
                        .equals(target))
            throw new BadRequestException("content.audioLang: a hang nyelve egyezzen a kurzus célnyelvével.");
        var content = exercise.getContent();
        for (String field : List.of("questionLang", "answerLang", "imageAltLang", "audioLang", "audioAlternativeLang"))
            if (content.get(field) != null)
                requireCourseLanguage(content.get(field), target);
        for (String field : List.of("questionParts", "hintParts"))
            if (content.get(field) instanceof List<?> parts)
                for (var part : parts)
                    if (part instanceof java.util.Map<?, ?> segment) requireCourseLanguage(segment.get("lang"), target);
        for (String field : List.of("question", "hint", "imageAlt", "audioTranscript", "audioAlternative"))
            if (content.get(field) instanceof String text)
                com.languageapp.backend.validation.CourseSettingsRules.requireLatin(text);
        if (content.get("options") instanceof List<?> options) for (var option : options)
            if (option instanceof String text)
                com.languageapp.backend.validation.CourseSettingsRules.requireLatin(text);
        if (exercise.getCorrectAnswer().get("answer") instanceof String text)
            com.languageapp.backend.validation.CourseSettingsRules.requireLatin(text);
        if (exercise.getCorrectAnswer().get("acceptedAnswers") instanceof List<?> accepted)
            for (var value : accepted)
                com.languageapp.backend.validation.CourseSettingsRules.requireLatin((String) value);
    }

    private void requireCourseLanguage(Object value, String target) {
        com.languageapp.backend.validation.CurriculumRules.language(value);
        String language = java.util.Locale.forLanguageTag(
                com.languageapp.backend.validation.CourseSettingsRules.language((String) value)).getLanguage();
        if (!language.equals("hu") && !language.equals(target))
            throw new BadRequestException("A feladat nyelvjelölése csak magyar vagy a kurzus célnyelve lehet.");
    }

    private void requireLanguage(Object value) {
        com.languageapp.backend.validation.CurriculumRules.language(value);
    }
}
