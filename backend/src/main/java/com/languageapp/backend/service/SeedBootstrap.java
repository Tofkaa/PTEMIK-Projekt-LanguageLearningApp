package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.TopicImportRequest;
import com.languageapp.backend.entity.Achievement;
import com.languageapp.backend.repository.AchievementRepository;
import com.languageapp.backend.repository.LessonTopicRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.security.MessageDigest;
import java.util.*;
import java.util.function.Supplier;

/**
 * Immutable seed versions; atomic topic/achievement/course transactions are shared across replicas.
 */
@Service
@Slf4j
public class SeedBootstrap {
    public record CourseSeed(String code, String name) {
    }

    public record Source(String path, String kind, String sha256) {
    }

    public record Manifest(int version, List<CourseSeed> courses, List<Source> resources) {
    }

    private record TopicUnit(String key, String checksum, TopicImportRequest topic) {
    }

    private record AwardUnit(String key, String checksum, Achievement award) {
    }

    private record Plan(String prefix, String checksum, Manifest manifest, List<TopicUnit> topics,
                        List<AwardUnit> awards) {
    }

    private record Applied(UUID id, String outcome) {
    }

    public record Result(int created, int adopted, int skipped) {
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final CurriculumService curriculum;
    private final LessonTopicRepository topics;
    private final AchievementRepository awards;
    private final TransactionTemplate tx;

    public SeedBootstrap(JdbcTemplate jdbc, ObjectMapper json, CurriculumService curriculum,
            LessonTopicRepository topics, AchievementRepository awards, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.json = json;
        this.curriculum = curriculum;
        this.topics = topics;
        this.awards = awards;
        tx = new TransactionTemplate(manager);
        tx.setTimeout(60);
    }

    public Result initialize() {
        return initialize(1);
    }

    public Result initialize(int version) {
        // Validate the whole immutable bundle before registering or writing any seed unit.
        Plan plan = load(version);
        locked(() -> {
            if (Boolean.TRUE.equals(jdbc.queryForObject(
                    "select exists(select 1 from bootstrap_seed_history where seed_key in ('v1/manifest','v2/manifest') " +
                            "and seed_key <> ?)", Boolean.class, plan.prefix + "/manifest"))) {
                throw new IllegalStateException("This database already uses a different seed version.");
            }
            if (version == 2 && !complete(plan.prefix + "/manifest", plan.checksum) && Boolean.TRUE.equals(
                    jdbc.queryForObject("select exists(select 1 from courses)", Boolean.class))) {
                throw new IllegalStateException("Seed version 2 requires a fresh database.");
            }
            register(plan.prefix + "/manifest", plan.checksum);
            for (Source source : plan.manifest.resources())
                register(plan.prefix + "/resource/" + source.path(), source.sha256());
            return null;
        });
        int created = 0, adopted = 0, skipped = 0;
        Map<String, UUID> courseIds = new LinkedHashMap<>();
        for (CourseSeed course : plan.manifest.courses()) {
            String outcome = unit(plan.prefix + "/course/" + course.code(), plan.checksum, () -> {
                var existing = jdbc.queryForList("select course_id from courses where language_code=?", UUID.class,
                        course.code());
                if (existing.size() > 1) throw new IllegalStateException(
                        "Ambiguous legacy seed course; choose its UUID before bootstrapping.");
                if (!existing.isEmpty()) return new Applied(existing.getFirst(), "ADOPTED");
                UUID id = UUID.randomUUID();
                jdbc.update(
                        "insert into courses(course_id,language_code,language_name,title,is_active) values(?,?,?,?," +
                                "true)",
                        id, course.code(), course.name(), course.name());
                return new Applied(id, "CREATED");
            });
            if (outcome.equals("CREATED")) created++;
            else if (outcome.equals("ADOPTED")) adopted++;
            else skipped++;
            courseIds.put(course.code(),
                    jdbc.queryForObject("select entity_id from bootstrap_seed_history where seed_key=?", UUID.class,
                            plan.prefix + "/course/" + course.code()));
        }
        locked(() -> {
            if (!Boolean.TRUE.equals(
                    jdbc.queryForObject("select exists(select 1 from courses where is_default)", Boolean.class))) {
                for (UUID id : courseIds.values())
                    if (jdbc.update("update courses set is_default=true where course_id=? and is_active", id) > 0)
                        break;
            }
            return null;
        });
        for (TopicUnit topic : plan.topics) {
            UUID courseId = courseIds.get(topic.topic.getCourseCode());
            topic.topic.setCourseId(courseId);
            String outcome = unit(topic.key, topic.checksum, () -> {
                var existing = jdbc.queryForList(
                        "select t.topic_id from lesson_topics t where t.course_id=? and t.name=? order by t.topic_id " +
                                "limit 2",
                        UUID.class, courseId, topic.topic.getTopicName());
                // Previous imports were atomic per topic too. Preserve historic edits and inactive topics.
                if (!existing.isEmpty()) return adopt(existing);
                curriculum.importTopicAndLessons(topic.topic);
                topics.flush();
                UUID id = jdbc.queryForObject("select t.topic_id from lesson_topics t where t.course_id=? and t.name=?",
                        UUID.class, courseId, topic.topic.getTopicName());
                return new Applied(id, "CREATED");
            });
            if (outcome.equals("CREATED")) created++;
            else if (outcome.equals("ADOPTED")) adopted++;
            else skipped++;
        }
        for (AwardUnit award : plan.awards) {
            String outcome = unit(award.key, award.checksum, () -> {
                var existing = jdbc.queryForList(
                        "select achievement_id from achievements where name=? order by achievement_id limit 2",
                        UUID.class, award.award.getName());
                if (!existing.isEmpty()) return adopt(existing);
                return new Applied(awards.saveAndFlush(award.award).getAchievementId(), "CREATED");
            });
            if (outcome.equals("CREATED")) created++;
            else if (outcome.equals("ADOPTED")) adopted++;
            else skipped++;
        }
        log.info("seed.bootstrap.complete");
        return new Result(created, adopted, skipped);
    }

    private Applied adopt(List<UUID> existing) {
        if (existing.size() > 1) log.warn("seed.bootstrap.legacy_group_preserved");
        return new Applied(existing.size() == 1 ? existing.getFirst() : null, "ADOPTED");
    }

    private String unit(String key, String checksum, Supplier<Applied> action) {
        return locked(() -> {
            if (complete(key, checksum)) return "SKIPPED";
            Applied applied = action.get();
            jdbc.update("insert into bootstrap_seed_history(seed_key,checksum,entity_id,outcome) values(?,?,?,?)", key,
                    checksum, applied.id, applied.outcome);
            return applied.outcome;
        });
    }

    private <T> T locked(Supplier<T> action) {
        return tx.execute(status -> {
            jdbc.execute("set local statement_timeout='45s'");
            jdbc.execute("set local lock_timeout='30s'");
            jdbc.execute("select pg_advisory_xact_lock(72426002)");
            return action.get();
        });
    }

    private boolean complete(String key, String checksum) {
        var found = jdbc.queryForList("select checksum from bootstrap_seed_history where seed_key=?", String.class,
                key);
        if (found.isEmpty()) return false;
        if (!checksum.equals(found.getFirst())) throw new IllegalStateException(
                "Applied seed version changed. Restore its immutable resource and add a new version; automatic seed " +
                        "repair is refused.");
        return true;
    }

    private void register(String key, String checksum) {
        if (!complete(key, checksum))
            jdbc.update("insert into bootstrap_seed_history(seed_key,checksum,outcome) values(?,?,'REGISTERED')", key,
                    checksum);
    }

    private Plan load(int version) {
        if (version != 1 && version != 2) throw new IllegalArgumentException("Unsupported bootstrap seed version");
        try {
            byte[] header = read("data/bootstrap-v" + version + ".json");
            Manifest manifest = json.readValue(header, Manifest.class);
            if (manifest.version() != version || manifest.courses() == null || manifest.courses().isEmpty() ||
                    manifest.courses().size() > 20 || manifest.resources() == null || manifest.resources().isEmpty() ||
                    manifest.resources().size() > 20)
                throw new IllegalStateException("Unsupported bootstrap manifest");
            String prefix = "v" + manifest.version();
            var topicUnits = new ArrayList<TopicUnit>();
            var awardUnits = new ArrayList<AwardUnit>();
            Set<String> courses = new HashSet<>(), paths = new HashSet<>(), topicNames = new HashSet<>(), awardNames
                    = new HashSet<>();
            for (var course : manifest.courses())
                if (course.code() == null || !course.code().matches("[a-z]{2,10}") || course.name() == null ||
                        course.name().isBlank() || course.name().length() > 50 || !courses.add(course.code()))
                    throw new IllegalStateException("Invalid bootstrap course");
            for (var source : manifest.resources()) {
                if (source.path() == null || !source.path().matches("data/[a-z-]+\\.json") || !paths.add(source.path()))
                    throw new IllegalStateException("Invalid bootstrap resource path");
                byte[] bytes = read(source.path());
                if (!sha(bytes).equals(source.sha256()))
                    throw new IllegalStateException("Bootstrap resource checksum mismatch: " + source.path());
                if ("curriculum".equals(source.kind())) {
                    var imported = json.readValue(bytes, new TypeReference<List<TopicImportRequest>>() {
                    });
                    int position = 0;
                    for (var topic : imported) {
                        curriculum.validateTopic(topic);
                        if (!courses.contains(topic.getCourseCode()) ||
                                !topicNames.add(topic.getCourseCode() + "\n" + topic.getTopicName()))
                            throw new IllegalStateException("Duplicate or unknown bootstrap topic identity");
                        topicUnits.add(new TopicUnit(prefix + "/topic/" + topic.getCourseCode() + "/" + position++,
                                source.sha256(), topic));
                    }
                } else if ("achievements".equals(source.kind())) {
                    var imported = json.readValue(bytes, new TypeReference<List<Achievement>>() {
                    });
                    int position = 0;
                    for (var award : imported) {
                        if (award.getName() == null || award.getName().isBlank() || award.getName().length() > 255 ||
                                award.getCriteria() == null || !awardNames.add(award.getName()))
                            throw new IllegalStateException("Invalid bootstrap achievement");
                        awardUnits.add(new AwardUnit(prefix + "/award/" + position++, source.sha256(), award));
                    }
                } else throw new IllegalStateException("Unknown bootstrap resource type");
            }
            if (topicUnits.isEmpty() || awardUnits.isEmpty() || !courses.equals(
                    topicUnits.stream().map(t -> t.topic.getCourseCode()).collect(java.util.stream.Collectors.toSet())))
                throw new IllegalStateException("Incomplete bootstrap resource set");
            return new Plan(prefix, sha(header), manifest, List.copyOf(topicUnits), List.copyOf(awardUnits));
        } catch (Exception invalid) {
            throw new IllegalStateException(
                    "Packaged bootstrap data failed validation; startup is stopped without partially importing a topic",
                    invalid);
        }
    }

    private static byte[] read(String path) throws java.io.IOException {
        try (var input = new ClassPathResource(path).getInputStream()) {
            byte[] bytes = input.readNBytes(2 * 1024 * 1024 + 1);
            if (bytes.length > 2 * 1024 * 1024) throw new java.io.IOException("Bootstrap resource too large");
            return bytes;
        }
    }

    private static String sha(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(new String(bytes, java.nio.charset.StandardCharsets.UTF_8).replace("\r\n", "\n")
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
