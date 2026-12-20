package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.CourseSettingsRequest;
import com.languageapp.backend.dto.request.ExerciseImportRequest;
import com.languageapp.backend.dto.request.LessonImportRequest;
import com.languageapp.backend.dto.request.TopicImportRequest;
import com.languageapp.backend.dto.response.CourseAdminResponse;
import com.languageapp.backend.entity.Exercise;
import com.languageapp.backend.entity.Lesson;
import com.languageapp.backend.entity.LessonTopic;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.exception.ConflictException;
import com.languageapp.backend.exception.ResourceNotFoundException;
import com.languageapp.backend.repository.ExerciseRepository;
import com.languageapp.backend.repository.LessonRepository;
import com.languageapp.backend.repository.LessonTopicRepository;
import com.languageapp.backend.validation.CourseSettingsRules;
import com.languageapp.backend.validation.CurriculumRules;
import com.languageapp.backend.validation.WordMatching;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CurriculumEditorService {
    private final JdbcTemplate jdbc;
    private final LessonTopicRepository topics;
    private final LessonRepository lessons;
    private final ExerciseRepository exercises;
    private final CurriculumService curriculum;
    private final CourseAdminStore courseStore;
    private final AdminService admin;
    private final AuditTrail audit;
    private final ObjectMapper json;

    public enum Level {FULL_TOPIC, LESSON, EXERCISE}

    public record Document(int schemaVersion, Level level, List<?> items) {
    }

    public record Editable(String version, String languageCode, Document document, boolean referenced) {
    }

    public record Change(String version, JsonNode item, Boolean replace) {
        public Change(String version, JsonNode item) {
            this(version, item, null);
        }
    }

    public enum TransferMode {COPY, MOVE}

    public record Transfer(String version, UUID sourceLessonId, UUID targetLessonId, TransferMode mode) {
    }

    public record CoursePackage(int schemaVersion, String level, CourseSettingsRequest course,
                                List<TopicImportRequest> topics) {
    }

    public record CoursePreview(String title, String languageCode, int topics, int lessons, int exercises) {
    }

    private record ExerciseState(UUID lessonId, boolean active, ExerciseImportRequest definition) {
    }

    @Transactional(readOnly = true)
    public Editable get(Level level, UUID id) {
        return switch (level) {
            case FULL_TOPIC -> {
                var topic = topic(id);
                yield edit(level, CurriculumAudit.topic(topic), topic.getCourse().getLanguageCode(), definition(topic));
            }
            case LESSON -> {
                var lesson = lesson(id);
                yield edit(level, CurriculumAudit.lesson(lesson), language(lesson), definition(lesson));
            }
            case EXERCISE -> {
                var exercise = exercise(id);
                var definition = definition(exercise);
                yield new Editable(version(exerciseState(exercise, definition)), language(exercise.getLesson()),
                        new Document(1, level, List.of(definition)), hasReferences(exercise));
            }
        };
    }

    @Transactional
    public UUID save(Level level, UUID id, Change change, String actor) {
        if (change == null || change.item() == null || !change.item().isObject()) {
            throw new BadRequestException("Hiányzó szerkesztett tananyag.");
        }
        topics.lockBootstrapImports();
        return switch (level) {
            case FULL_TOPIC -> updateTopic(topic(id), change, actor);
            case LESSON -> updateLesson(lesson(id), change, actor);
            case EXERCISE -> updateExercise(exerciseForUpdate(id), change, actor);
        };
    }

    private UUID updateTopic(LessonTopic topic, Change change, String actor) {
        var before = CurriculumAudit.topic(topic);
        requireVersion(before, change.version());
        var item = json.treeToValue(change.item(), TopicImportRequest.class);
        CurriculumRules.topic(item);
        topic.setName(item.getTopicName());
        topic.setDescription(item.getDescription());
        var id = topic.getTopicId();
        recordChange(actor, "TOPIC_UPDATED", "TOPIC", id, before, CurriculumAudit.topic(topic));
        return id;
    }

    private UUID updateLesson(Lesson lesson, Change change, String actor) {
        var before = CurriculumAudit.lesson(lesson);
        requireVersion(before, change.version());
        var item = json.treeToValue(change.item(), LessonImportRequest.class);
        CurriculumRules.lesson(item);
        lesson.setTitle(item.getTitle());
        lesson.setDescription(item.getDescription());
        lesson.setOrderIndex(item.getOrderIndex());
        var id = lesson.getLessonId();
        recordChange(actor, "LESSON_UPDATED", "LESSON", id, before, CurriculumAudit.lesson(lesson));
        return id;
    }

    private UUID updateExercise(Exercise previous, Change change, String actor) {
        var stored = definition(previous);
        requireVersion(exerciseState(previous, stored), change.version());
        if (!previous.isActive() && Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from audit_events
                    where object_type='EXERCISE' and object_id=? and action='EXERCISE_REPLACED')
                """, Boolean.class, previous.getExerciseId()))) {
            throw new ConflictException("Ennek a feladatnak már van újabb verziója. Nyisd meg az új feladatot.");
        }
        var item = json.treeToValue(change.item(), ExerciseImportRequest.class);
        CurriculumRules.difficulty(item.getDifficulty());
        if (stored.equals(item)) return previous.getExerciseId();

        var before = CurriculumAudit.exercise(previous);
        stored.setDifficulty(item.getDifficulty());
        if (stored.equals(item)) {
            previous.setDifficulty(item.getDifficulty());
            recordChange(actor, "EXERCISE_DIFFICULTY_CHANGED", "EXERCISE", previous.getExerciseId(), before,
                    CurriculumAudit.exercise(previous));
            return previous.getExerciseId();
        }

        curriculum.validateCourseExercise(language(previous.getLesson()), item);
        if (!hasReferences(previous)) {
            curriculum.applyExerciseDefinition(previous, item);
            recordChange(actor, "EXERCISE_UPDATED", "EXERCISE", previous.getExerciseId(), before,
                    CurriculumAudit.exercise(previous));
            return previous.getExerciseId();
        }
        if (!Boolean.TRUE.equals(change.replace())) {
            throw new ConflictException(
                    "Ezt a feladatot már használja egy kiosztás vagy próba. A tartalmi módosításhoz válaszd az Új " +
                            "verzió mentése gombot.");
        }
        var replacement = curriculum.createExercise(previous.getLesson(), item, null, previous.isActive());
        previous.setActive(false);
        var after = new LinkedHashMap<String, Object>(CurriculumAudit.exercise(replacement));
        after.put("replacementId", replacement.getExerciseId());
        after.put("previousActive", false);
        recordChange(actor, "EXERCISE_REPLACED", "EXERCISE", previous.getExerciseId(), before, after);
        return replacement.getExerciseId();
    }

    @Transactional
    public UUID transfer(UUID id, Transfer request, String actor) {
        if (request == null || request.sourceLessonId() == null || request.targetLessonId() == null ||
                request.mode() == null) {
            throw new BadRequestException("Válassz célleckét és műveletet.");
        }
        topics.lockBootstrapImports();
        var source = exerciseForUpdate(id);
        var from = source.getLesson();
        if (!from.getLessonId().equals(request.sourceLessonId())) {
            throw new ConflictException("A feladat már másik leckében van. Jelöld ki újra a feladatot.");
        }
        var stored = definition(source);
        requireVersion(exerciseState(source, stored), request.version());
        var to = lesson(request.targetLessonId());
        if (!from.getTopic().getCourse().getCourseId().equals(to.getTopic().getCourse().getCourseId())) {
            throw new BadRequestException(
                    "A feladat a kiválasztott kurzus leckéi között helyezhető át vagy másolható.");
        }
        if (request.mode() == TransferMode.MOVE &&
                (from.getLessonId().equals(to.getLessonId()) || hasReferences(source))) {
            throw new ConflictException(from.getLessonId().equals(to.getLessonId())
                    ? "Áthelyezéshez válassz másik leckét."
                    : "A feladathoz már tartozik kiosztás vagy próba. A célleckében másolatot hozhatsz létre.");
        }
        var before = transferState(source);
        if (request.mode() == TransferMode.COPY) {
            curriculum.validateCourseExercise(language(to), stored);
            var copy = curriculum.createExercise(to, stored, null, source.isActive());
            var after = transferState(copy);
            after.put("sourceExerciseId", id);
            recordChange(actor, "EXERCISE_COPIED", "EXERCISE", copy.getExerciseId(), before, after);
            return copy.getExerciseId();
        }
        source.setLesson(to);
        recordChange(actor, "EXERCISE_MOVED", "EXERCISE", id, before, transferState(source));
        return id;
    }

    private LinkedHashMap<String, Object> transferState(Exercise exercise) {
        var state = new LinkedHashMap<String, Object>();
        state.put("exerciseId", exercise.getExerciseId());
        state.put("lessonId", exercise.getLesson().getLessonId());
        state.put("lessonTitle", exercise.getLesson().getTitle());
        state.put("difficulty", exercise.getDifficulty());
        return state;
    }

    private boolean hasReferences(Exercise exercise) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                        select exists(select 1 from assignment_exercises where exercise_id=?)
                            or exists(select 1 from lesson_attempts where lesson_lesson_id=?
                                and exercise_ids @> jsonb_build_array(cast(? as text)))
                        """, Boolean.class, exercise.getExerciseId(), exercise.getLesson().getLessonId(),
                exercise.getExerciseId()));
    }

    private void recordChange(String actor, String action, String type, UUID id, Map<String, ?> before,
            Map<String, ?> after) {
        admin.logImportAction(actor, action, id.toString());
        audit.successForEmail(actor, action, type, id, before, after, null);
    }

    @Transactional(readOnly = true)
    public CoursePackage exportCourse(UUID id) {
        var course = courseStore.get(id);
        var settings = new CourseSettingsRequest(0, course.title(), course.languageCode(), course.languageName(),
                course.flagUrl(), course.dictionaryEnabled(), course.dictionaryLanguageCode(),
                course.dictionaryProbeWord(), course.description());
        var definitions = topics.findByCourse_CourseId(id).stream()
                .filter(LessonTopic::isActive)
                .sorted(Comparator.comparing(LessonTopic::getName).thenComparing(LessonTopic::getTopicId))
                .map(this::definition).toList();
        return new CoursePackage(1, "COURSE", settings, definitions);
    }

    public CoursePreview previewCourse(CoursePackage document) {
        return validateCoursePackage(document);
    }

    @Transactional(timeout = 30)
    public CourseAdminResponse importCourse(CoursePackage document, String actor) {
        validateCoursePackage(document);
        var course = courseStore.create(CourseSettingsRules.validated(document.course()), actor);
        if (!document.topics().isEmpty()) {
            var drafts = document.topics().stream().map(item -> {
                var topic = new TopicImportRequest();
                topic.setCourseId(course.courseId());
                topic.setTopicName(item.getTopicName());
                topic.setDescription(item.getDescription());
                topic.setLessons(item.getLessons());
                return topic;
            }).toList();
            curriculum.importCurriculum(drafts, actor);
        }
        return course;
    }

    private CoursePreview validateCoursePackage(CoursePackage document) {
        if (document == null || document.schemaVersion() != 1 || !"COURSE".equals(document.level())) {
            throw new BadRequestException("1-es verziójú, COURSE szintű kurzuscsomag szükséges.");
        }
        var settings = CourseSettingsRules.validated(document.course());
        CurriculumRules.list(document.topics(), 100);
        int lessonCount = 0;
        int exerciseCount = 0;
        for (var topic : document.topics()) {
            if (topic.getCourseId() != null || topic.getCourseCode() != null) {
                throw new BadRequestException("A témakörök célja az új kurzus. Töröld a témakörök kurzushivatkozását.");
            }
            curriculum.validateTopic(topic);
            CurriculumRules.list(topic.getLessons(), 1000);
            for (var lesson : topic.getLessons()) {
                if (!Objects.equals(lesson.getLanguage(), settings.languageCode())) {
                    throw new BadRequestException("A leckék nyelvkódja egyezzen az új kurzus nyelvkódjával.");
                }
                CurriculumRules.list(lesson.getExercises(), 1000);
                for (var exercise : lesson.getExercises())
                    curriculum.validateCourseExercise(settings.languageCode(), exercise);
                lessonCount++;
                exerciseCount += lesson.getExercises().size();
            }
        }
        if (lessonCount > 1000 || exerciseCount > 1000) {
            throw new BadRequestException("Egy kurzuscsomag legfeljebb 1000 leckét és 1000 feladatot tartalmazhat.");
        }
        return new CoursePreview(settings.title(), settings.languageCode(), document.topics().size(), lessonCount,
                exerciseCount);
    }

    private Editable edit(Level level, Object state, String language, Object item) {
        return new Editable(version(state), language, new Document(1, level, List.of(item)), false);
    }

    private void requireVersion(Object current, String expected) {
        if (!version(current).equals(expected)) {
            throw new ConflictException("A tananyag időközben megváltozott. Nyisd meg újra a szerkesztőt.");
        }
    }

    private String version(Object state) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(state)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private ExerciseState exerciseState(Exercise exercise, ExerciseImportRequest item) {
        return new ExerciseState(exercise.getLesson().getLessonId(), exercise.isActive(), item);
    }

    private TopicImportRequest definition(LessonTopic topic) {
        var item = new TopicImportRequest();
        item.setTopicName(topic.getName());
        item.setDescription(topic.getDescription());
        item.setLessons(topic.getLessons().stream().filter(Lesson::isActive).sorted(Comparator
                .comparingInt((Lesson lesson) -> lesson.getOrderIndex() == null ? 0 : lesson.getOrderIndex())
                .thenComparing(Lesson::getLessonId)).map(this::definition).toList());
        return item;
    }

    private LessonImportRequest definition(Lesson lesson) {
        var item = new LessonImportRequest();
        item.setTitle(lesson.getTitle());
        item.setDescription(lesson.getDescription());
        item.setLanguage(language(lesson));
        item.setOrderIndex(lesson.getOrderIndex());
        item.setExercises(lesson.getExercises().stream().filter(Exercise::isActive)
                .sorted(Comparator.comparing(Exercise::getExerciseId)).map(this::definition).toList());
        return item;
    }

    private ExerciseImportRequest definition(Exercise exercise) {
        var item = new ExerciseImportRequest();
        item.setType(exercise.getType());
        item.setDifficulty(exercise.getDifficulty());
        var content = new LinkedHashMap<>(exercise.getContent());
        var answer = new LinkedHashMap<>(exercise.getCorrectAnswer());
        if (WordMatching.TYPE.equals(exercise.getType())) {
            content.remove("matching");
            answer.remove("key");
        }
        item.setContent(content);
        item.setCorrectAnswer(answer);
        item.setImageUrl(exercise.getImageUrl());
        item.setAudioUrl(exercise.getAudioUrl());
        return item;
    }

    private String language(Lesson lesson) {
        return lesson.getTopic().getCourse().getLanguageCode();
    }

    private LessonTopic topic(UUID id) {
        return topics.findById(id).orElseThrow(() -> new ResourceNotFoundException("A témakör nem található."));
    }

    private Lesson lesson(UUID id) {
        return lessons.findById(id).orElseThrow(() -> new ResourceNotFoundException("A lecke nem található."));
    }

    private Exercise exercise(UUID id) {
        return exercises.findById(id).orElseThrow(() -> new ResourceNotFoundException("A feladat nem található."));
    }

    private Exercise exerciseForUpdate(UUID id) {
        return exercises.findForUpdate(id).orElseThrow(() -> new ResourceNotFoundException("A feladat nem található."));
    }
}
