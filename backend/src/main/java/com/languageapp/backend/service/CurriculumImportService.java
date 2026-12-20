package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.*;
import com.languageapp.backend.exception.*;
import com.languageapp.backend.repository.CourseRepository;
import com.languageapp.backend.validation.CurriculumRules;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.*;

import java.util.*;
import java.time.Clock;
import java.nio.charset.StandardCharsets;
import java.security.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Append-only import, signed preview, shared CMS lock and transactional replay protection.
 */
@Service
@RequiredArgsConstructor
public class CurriculumImportService {
    private static final int MAX_DOCUMENT_BYTES = 2_000_000;
    private static final Limits LIMITS = new Limits(CurriculumRules.MAX_TOPICS, CurriculumRules.MAX_ITEMS,
            CurriculumRules.MAX_ITEMS, MAX_DOCUMENT_BYTES);
    private final JdbcTemplate jdbc;
    private final CourseRepository courses;
    private final CurriculumService curriculum;
    private final AdminService audit;
    private final AuditTrail auditTrail;
    private final ObjectMapper json;
    private final Clock clock;
    @Value("${jwt.secret}")
    private String secret;

    public record Request(String level, UUID courseId, UUID topicId, UUID lessonId, JsonNode document) {
    }

    public record Commit(Request request, String previewToken) {
    }

    public record Limits(int topics, int lessons, int exercises, int documentBytes) {
    }

    public Limits limits() {
        return LIMITS;
    }

    public record Preview(UUID courseId, String courseTitle, String languageCode, String level, boolean legacy,
                          int topics, int lessons, int exercises, List<String> titles,
                          List<ExerciseImportRequest> sampleExercises, String previewToken) {
    }

    private record Plan(Preview preview, List<TopicImportRequest> topics, List<LessonImportRequest> lessons,
                        List<ExerciseImportRequest> exercises, long courseVersion) {
    }

    @Transactional(timeout = 20)
    public Preview preview(Request request, String actor) {
        lock();
        var plan = plan(request);
        long expiry = clock.instant().plusSeconds(900).getEpochSecond();
        String payload = plan.courseVersion() + ":" + expiry + ":" + hash(json.writeValueAsBytes(request)) + ":" +
                hash(actor.getBytes(StandardCharsets.UTF_8));
        String encoded = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        return token(plan.preview(), encoded + "." + sign(encoded));
    }

    @Transactional(timeout = 30)
    public Preview commit(Commit commit, String actor) {
        if (commit == null || commit.request() == null || commit.previewToken() == null ||
                commit.previewToken().length() > 1024)
            throw new BadRequestException("Előbb ellenőrizd az import előnézetét.");
        lock();
        var plan = plan(commit.request());
        String receiptKey;
        try {
            String[] parts = commit.previewToken().split("\\.", -1);
            if (parts.length != 2) throw new IllegalArgumentException();
            String signature = sign(parts[0]);
            if (!MessageDigest.isEqual(signature.getBytes(StandardCharsets.US_ASCII),
                    parts[1].getBytes(StandardCharsets.US_ASCII))) throw new IllegalArgumentException();
            String[] values = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8).split(":");
            if (values.length != 4 || Long.parseLong(values[0]) != plan.courseVersion() ||
                    Long.parseLong(values[1]) <= clock.instant().getEpochSecond()
                    || !values[2].equals(hash(json.writeValueAsBytes(commit.request()))) ||
                    !values[3].equals(hash(actor.getBytes(StandardCharsets.UTF_8))))
                throw new IllegalArgumentException();
            receiptKey = hash((parts[0] + "." + signature).getBytes(StandardCharsets.US_ASCII));
        } catch (RuntimeException invalid) {
            throw new ConflictException("Az előnézet lejárt vagy az import/kurzus megváltozott. Kérj új előnézetet.");
        }
        // Store the receipt in the import transaction so a failed write does not consume the preview token.
        int inserted = jdbc.update(
                "insert into curriculum_import_receipts(token_hash,course_id) values(?,?) on conflict do nothing",
                receiptKey, plan.preview().courseId());
        if (inserted == 0)
            throw new ConflictException("Ezt az előnézetet már importáltad. Frissítsd a tananyaglistát.");
        Request request = commit.request();
        switch (request.level()) {
            case "FULL_TOPIC" -> curriculum.importCurriculum(plan.topics(), actor);
            case "LESSON" -> {
                if (!plan.preview().legacy()) appendUnnumberedLessons(request.topicId(), plan.lessons());
                curriculum.importLessonsToExistingTopic(request.topicId(), plan.lessons(), actor);
            }
            case "EXERCISE" -> curriculum.importExercisesToExistingLesson(request.lessonId(), plan.exercises(), actor);
            default -> throw new BadRequestException("Ismeretlen importszint.");
        }
        Preview result = plan.preview();
        audit.logImportAction(actor, "CURRICULUM_IMPORTED",
                "Kurzus: " + result.courseId() + ", feladatok: " + result.exercises());
        auditTrail.successForEmail(actor, "CURRICULUM_IMPORTED", "COURSE", result.courseId(), null,
                Map.of("level", request.level(), "topics", result.topics(), "lessons", result.lessons(),
                        "exercises", result.exercises()), null);
        return token(result, null);
    }

    private void lock() {
        jdbc.queryForObject("select pg_advisory_xact_lock(72426002)::text", String.class);
    }

    private void appendUnnumberedLessons(UUID topic, List<LessonImportRequest> lessons) {
        long unnumbered = lessons.stream().filter(lesson -> lesson.getOrderIndex() == null).count();
        if (unnumbered == 0) return;
        int maximum = jdbc.queryForObject("select coalesce(max(order_index),0) from lessons where topic_id=?",
                Integer.class, topic);
        for (var lesson : lessons)
            if (lesson.getOrderIndex() != null) maximum = Math.max(maximum, lesson.getOrderIndex());
        if ((long) maximum + unnumbered > Integer.MAX_VALUE) {
            throw new BadRequestException("A témakör végén nincs több használható sorszám. Adj meg sorszámot.");
        }
        for (var lesson : lessons) if (lesson.getOrderIndex() == null) lesson.setOrderIndex(++maximum);
    }

    private Plan plan(Request r) {
        if (r == null || r.level() == null || !Set.of("FULL_TOPIC", "LESSON", "EXERCISE").contains(r.level()) ||
                r.document() == null) throw new BadRequestException("Hiányzó importadat vagy ismeretlen importszint.");
        if (json.writeValueAsBytes(r.document()).length > LIMITS.documentBytes())
            throw new BadRequestException("Az import legfeljebb 2 MB lehet.");
        UUID course = courseId(r);
        if (course == null) throw new BadRequestException("Válassz célkurzust.");
        var target = courses.findById(course)
                .orElseThrow(() -> new ResourceNotFoundException("A célkurzus nem található."));
        JsonNode items = r.document();
        boolean legacy = items.isArray();
        if (!legacy) {
            requireFields(items, Set.of("schemaVersion", "level", "items"), "$");
            if (!items.path("schemaVersion").isIntegralNumber() || items.path("schemaVersion").asInt() != 1)
                throw new BadRequestException("$.schemaVersion: csak az 1-es verzió támogatott.");
            if (!r.level().equals(items.path("level").asText()))
                throw new BadRequestException("$.level: a fájl importszintje nem egyezik a kiválasztott céllal.");
            items = items.path("items");
        }
        int maxItems = switch (r.level()) {
            case "FULL_TOPIC" -> LIMITS.topics();
            case "LESSON" -> LIMITS.lessons();
            default -> LIMITS.exercises();
        };
        if (!items.isArray() || items.isEmpty() || items.size() > maxItems)
            throw new BadRequestException("$.items: nem üres, méretkorlátos lista szükséges.");
        List<TopicImportRequest> topics = new ArrayList<>();
        List<LessonImportRequest> lessons = new ArrayList<>();
        List<ExerciseImportRequest> exercises = new ArrayList<>();
        List<String> titles = new ArrayList<>();
        int ti = 0;
        for (var item : items) {
            String path = "$.items[" + ti++ + "]";
            if (r.level().equals("FULL_TOPIC")) {
                requireFields(item, Set.of("topicName", "description", "lessons", "courseId", "courseCode"), path);
                TopicImportRequest topic = convert(item, TopicImportRequest.class, path);
                if (topic.getCourseId() != null && !topic.getCourseId().equals(course) ||
                        topic.getCourseCode() != null &&
                                !topic.getCourseCode().equalsIgnoreCase(target.getLanguageCode()))
                    throw new BadRequestException(path + ": a fájlban szereplő kurzuscél eltér a kiválasztottól.");
                topic.setCourseId(course);
                topic.setCourseCode(null);
                try {
                    CurriculumRules.topic(topic);
                } catch (BadRequestException bad) {
                    throw at(path, bad);
                }
                if (topic.getLessons() == null) throw new BadRequestException(path + ".lessons: lista szükséges.");
                validateLessons(item.path("lessons"), topic.getLessons(), target.getLanguageCode(), path + ".lessons",
                        !legacy);
                topics.add(topic);
                lessons.addAll(topic.getLessons());
                titles.add(topic.getTopicName());
            } else if (r.level().equals("LESSON")) {
                var lesson = convert(item, LessonImportRequest.class, path);
                validateLesson(item, lesson, target.getLanguageCode(), path, !legacy);
                lessons.add(lesson);
                titles.add(lesson.getTitle());
            } else {
                var exercise = convert(item, ExerciseImportRequest.class, path);
                validateExercise(item, exercise, target.getLanguageCode(), path);
                exercises.add(exercise);
                titles.add(exercise.getType());
            }
        }
        if (!r.level().equals("EXERCISE")) for (var lesson : lessons) exercises.addAll(lesson.getExercises());
        if (lessons.size() > LIMITS.lessons() || exercises.size() > LIMITS.exercises())
            throw new BadRequestException("Egy import legfeljebb %d leckét és %d feladatot tartalmazhat."
                    .formatted(LIMITS.lessons(), LIMITS.exercises()));
        return new Plan(
                new Preview(course, target.getTitle(), target.getLanguageCode(), r.level(), legacy, topics.size(),
                        lessons.size(), exercises.size(), List.copyOf(titles),
                        List.copyOf(exercises.subList(0, Math.min(5, exercises.size()))), null), topics, lessons,
                exercises, target.getVersion());
    }

    private UUID courseId(Request r) {
        UUID course = r.courseId();
        if (!r.level().equals("FULL_TOPIC")) {
            String sql = r.level().equals("LESSON") ? "select course_id from lesson_topics where topic_id=?" :
                    "select t.course_id from lessons l join lesson_topics t on t.topic_id=l.topic_id where l" +
                            ".lesson_id=?";
            var found = jdbc.queryForList(sql, r.level().equals("LESSON") ? r.topicId() : r.lessonId());
            if (found.isEmpty()) throw new ResourceNotFoundException("Az import célja nem található.");
            UUID actual = (UUID) found.getFirst().get("course_id");
            if (course != null && !course.equals(actual))
                throw new BadRequestException("Az importcél másik kurzushoz tartozik.");
            course = actual;
        }
        return course;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> template(Request r) {
        if (r == null || r.level() == null || !Set.of("FULL_TOPIC", "LESSON", "EXERCISE").contains(r.level()))
            throw new BadRequestException("Válassz importszintet és célt.");
        UUID id = courseId(r);
        if (id == null) throw new BadRequestException("Válassz célkurzust.");
        var course = courses.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("A célkurzus nem található."));
        var exercise = Map.of("type", "TRANSLATION", "difficulty", "EASY", "content",
                Map.of("question", "Fordítsd le: alma", "questionLang", "hu", "answerLang", course.getLanguageCode()),
                "correctAnswer", Map.of("answer", "Célnyelvi megfelelő – írd át"));
        Object item = exercise;
        if (!r.level().equals("EXERCISE"))
            item = Map.of("title", "Minta lecke – írd át", "language", course.getLanguageCode(), "orderIndex", 1,
                    "exercises", List.of(exercise));
        if (r.level().equals("FULL_TOPIC"))
            item = Map.of("topicName", "Minta témakör – írd át", "lessons", List.of(item));
        return Map.of("schemaVersion", 1, "level", r.level(), "items", List.of(item));
    }

    private void validateLessons(JsonNode nodes, List<LessonImportRequest> lessons, String language, String path,
            boolean versioned) {
        try {
            CurriculumRules.list(lessons, LIMITS.lessons());
        } catch (BadRequestException bad) {
            throw at(path, bad);
        }
        for (int i = 0; i < lessons.size(); i++) {
            validateLesson(nodes.get(i), lessons.get(i), language, path + "[" + i + "]", versioned);
        }
    }

    private void validateLesson(JsonNode node, LessonImportRequest lesson, String language, String here,
            boolean versioned) {
        requireFields(node, Set.of("title", "description", "orderIndex", "difficulty", "language", "exercises"), here);
        try {
            CurriculumRules.lesson(lesson);
            if (lesson.getLanguage() != null && !Locale.forLanguageTag(lesson.getLanguage()).getLanguage()
                    .equals(Locale.forLanguageTag(language).getLanguage()))
                throw new BadRequestException("language: a lecke nyelve egyezzen a kurzus célnyelvével.");
            if (versioned && lesson.getLanguage() == null)
                throw new BadRequestException("language: célnyelvi nyelvkód szükséges.");
            CurriculumRules.list(lesson.getExercises(), LIMITS.exercises());
        } catch (BadRequestException bad) {
            throw at(here, bad);
        }
        for (int e = 0; e < lesson.getExercises().size(); e++)
            validateExercise(node.path("exercises").get(e), lesson.getExercises().get(e), language,
                    here + ".exercises[" + e + "]");
    }

    private void validateExercise(JsonNode node, ExerciseImportRequest exercise, String language, String path) {
        requireFields(node, Set.of("type", "difficulty", "content", "correctAnswer", "imageUrl", "audioUrl"), path);
        try {
            curriculum.validateCourseExercise(language, exercise);
        } catch (BadRequestException bad) {
            throw at(path, bad);
        }
    }

    private void requireFields(JsonNode node, Set<String> allowed, String path) {
        if (node == null || !node.isObject()) throw new BadRequestException(path + ": objektum szükséges.");
        for (String field : node.propertyNames())
            if (!allowed.contains(field)) throw new BadRequestException(path + "." + field + ": ismeretlen mező.");
    }

    private <T> T convert(JsonNode node, Class<T> type, String path) {
        try {
            return json.treeToValue(node, type);
        } catch (RuntimeException invalid) {
            throw new BadRequestException(path + ": hibás mezőtípus vagy szerkezet.");
        }
    }

    private BadRequestException at(String path, BadRequestException bad) {
        String message = bad.getMessage();
        return new BadRequestException(
                path + (message.startsWith("audioUrl:") || message.startsWith("content.") ? "." : ": ") + message);
    }

    private Preview token(Preview p, String token) {
        return new Preview(p.courseId(), p.courseTitle(), p.languageCode(), p.level(), p.legacy(), p.topics(),
                p.lessons(), p.exercises(), p.titles(), p.sampleExercises(), token);
    }

    private String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private String sign(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(value.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
