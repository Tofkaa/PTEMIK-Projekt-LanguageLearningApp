package com.languageapp.backend.service;

import com.languageapp.backend.dto.response.VocabularyResponse;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.exception.*;
import com.languageapp.backend.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Short database phases only. No network IO and no entities leave the snapshot transaction.
 */
@Service
@RequiredArgsConstructor
public class VocabularyLookupStore {
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final CourseAccess courseAccess;
    private final UserRepository users;
    private final StudentVocabularyRepository vocabulary;
    private final CourseRepository courses;
    private final AchievementService achievements;
    private final Clock clock;
    private final tools.jackson.databind.ObjectMapper json;

    public record Snapshot(UUID userId, UUID courseId, String language, Map<String, VocabularyResponse> existing,
                           boolean explicitCourse, boolean dictionaryEnabled, long courseVersion) {
        public Snapshot(UUID user, UUID course, String language, Map<String, VocabularyResponse> existing,
                boolean explicit) {
            this(user, course, language, existing, explicit, true, 0);
        }

        public Snapshot(UUID user, UUID course, String language, Map<String, VocabularyResponse> existing,
                boolean explicit, boolean dictionary) {
            this(user, course, language, existing, explicit, dictionary, 0);
        }
    }

    @Transactional(readOnly = true)
    public Snapshot snapshot(String email, List<String> words) {
        return snapshot(email, words, null);
    }

    @Transactional(readOnly = true)
    public Snapshot snapshot(String email, List<String> words, UUID courseId) {
        var context = users.findVocabularyContext(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        UUID selected = courseId == null ? context.courseId() : courseId;
        if (selected == null) throw new BadRequestException("Előbb válassz kurzust.");
        courseAccess.requireLearning(context.userId(), selected);
        Course course = courses.findById(selected).orElseThrow(() -> new ResourceNotFoundException("Course not found"));
        String language = course.translationLanguage();
        Map<String, VocabularyResponse> existing = new HashMap<>();
        vocabulary.findLookupWordSnapshots(context.userId(), selected, words).stream()
                .filter(v -> v.personalMeaning() || usableTranslation(v.translation()))
                .forEach(v -> existing.put(VocabularyWordKey.of(v.word()),
                        VocabularyResponse.builder().vocabularyId(v.id()).word(v.word())
                                .translation(v.translation()).srsLevel(v.level()).nextPracticeAt(v.nextPractice())
                                .isNewAddition(false).build()));
        if (!existing.isEmpty()) {
            var byId = new HashMap<UUID, VocabularyResponse>();
            existing.values().forEach(value -> {
                value.setAcceptedMeanings(List.of());
                byId.put(value.getVocabularyId(), value);
            });
            jdbc.query(
                    "select v.vocabulary_id,case when v.personal_meaning then v.personal_accepted_meanings::text when" +
                            " not d.invalidated then d.accepted_meanings::text else '[]' end,d.provider from " +
                            "student_vocabulary v left join dictionary_translations d on d.translation_id=v" +
                            ".shared_translation_id and not v.personal_meaning where v.vocabulary_id in (" +
                            String.join(",", Collections.nCopies(byId.size(), "?")) + ")",
                    (org.springframework.jdbc.core.RowCallbackHandler) row -> {
                        var value = byId.get(row.getObject(1, UUID.class));
                        value.setAcceptedMeanings(json.readValue(row.getString(2),
                                new tools.jackson.core.type.TypeReference<List<String>>() {
                                }));
                        value.setProvider(row.getString(3));
                    }, byId.keySet().toArray());
        }
        return new Snapshot(context.userId(), selected, language, Map.copyOf(existing), courseId != null,
                course.isDictionaryEnabled(), course.getVersion());
    }

    @Transactional
    public VocabularyResponse saveLookup(String email, Snapshot snapshot, String word, String translation,
            String source) {
        User user = current(email, snapshot);
        var existing = vocabulary.findByUser_UserIdAndCourse_CourseIdAndWordIgnoreCase(user.getUserId(),
                snapshot.courseId(), word);
        if (existing.isPresent()) {
            var entry = existing.get();
            if (entry.isSuspended())
                throw new ConflictException("A közös fordítás felülvizsgálat alatt áll. Kérj friss adatot.");
            if (!entry.isPersonalMeaning() && !usableTranslation(entry.getTranslation())) {
                entry.setTranslation(translation);
                link(entry, snapshot, word);
            }
            return response(entry, false);
        }
        var entry = entry(user, snapshot, word, translation, source == null ? "DICTIONARY" : source, false);
        vocabulary.saveAndFlush(entry);
        achievements.checkAndAwardAchievements(user, -1);
        return response(entry, true);
    }

    @Transactional
    public void saveKnown(String email, Snapshot snapshot, Map<String, String> translations) {
        User user = current(email, snapshot);
        Map<String, StudentVocabulary> existing = new HashMap<>();
        vocabulary.findLookupWords(user.getUserId(), snapshot.courseId(), translations.keySet())
                .forEach(v -> existing.put(VocabularyWordKey.of(v.getWord()), v));
        boolean changed = false;
        for (var translation : translations.entrySet()) {
            var previous = existing.get(translation.getKey());
            if (previous != null) {
                if (previous.isSuspended()) continue;
                if (!previous.isPersonalMeaning() && !usableTranslation(previous.getTranslation())) {
                    previous.setTranslation(translation.getValue());
                    link(previous, snapshot, translation.getKey());
                    changed = true;
                }
                continue;
            }
            vocabulary.save(entry(user, snapshot, translation.getKey(), translation.getValue(), "AUTO_LEARNED", true));
            changed = true;
        }
        if (changed) {
            vocabulary.flush();
            achievements.checkAndAwardAchievements(user, -1);
        }
    }

    private User current(String email, Snapshot snapshot) {
        courseAccess.requireLearning(snapshot.userId(), snapshot.courseId(), true);
        if (courses.findById(snapshot.courseId()).orElseThrow(() -> new ResourceNotFoundException("Course not found"))
                .getVersion() != snapshot.courseVersion())
            throw new ConflictException("A kurzus beállításai megváltoztak. Kérd le újra a szót.");
        User user = users.findByEmailForAuthentication(email).filter(this::active)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        if (!user.getUserId().equals(snapshot.userId()) || (!snapshot.explicitCourse() &&
                (user.getActiveCourse() == null || !user.getActiveCourse().getCourseId().equals(snapshot.courseId()))))
            throw new ConflictException(
                    "A fiók vagy a kiválasztott kurzus megváltozott. Nyisd meg újra a szót az aktuális kurzusban.");
        return user;
    }

    private boolean usableTranslation(String text) {
        return text != null && !text.isBlank() &&
                !Set.of("Ismeretlen jelentés", "Fordítás nem érhető el").contains(text);
    }

    private boolean active(User u) {
        return u.isActive() && u.getRole() != Role.DELETED;
    }

    private StudentVocabulary entry(User user, Snapshot snapshot, String word, String translation, String source,
            boolean known) {
        var entry = new StudentVocabulary();
        entry.setUser(user);
        entry.setCourse(courses.getReferenceById(snapshot.courseId()));
        entry.setWord(word);
        entry.setTranslation(translation);
        entry.setSource(source);
        if (known) {
            entry.setSrsLevel(2);
            entry.setNextPracticeAt(clock.instant().plus(3, ChronoUnit.DAYS));
            entry.setLastPracticedAt(clock.instant());
        }
        link(entry, snapshot, word);
        return entry;
    }

    private void link(StudentVocabulary entry, Snapshot snapshot, String word) {
        var rows = jdbc.queryForList(
                "select translation_id,translation,translation_version,invalidated from dictionary_translations where" +
                        " source_language=? and target_language='hu' and word_key=? for share",
                snapshot.language().toLowerCase(Locale.ROOT), word);
        if (!rows.isEmpty()) {
            var row = rows.getFirst();
            if (Boolean.TRUE.equals(row.get("invalidated"))) throw new ConflictException(
                    "A fordítást közben érvénytelenítették. A régi jelentésből nem készült kártya.");
            if (row.get("translation") == null) return;
            entry.setSharedTranslationId((UUID) row.get("translation_id"));
            entry.setSharedTranslationVersion(((Number) row.get("translation_version")).longValue());
            entry.setTranslation((String) row.get("translation"));
        }
    }

    private VocabularyResponse response(StudentVocabulary v, boolean added) {
        var response = VocabularyResponse.builder().vocabularyId(v.getVocabularyId()).word(v.getWord())
                .translation(v.getTranslation()).srsLevel(v.getSrsLevel()).nextPracticeAt(v.getNextPracticeAt())
                .isNewAddition(added)
                .acceptedMeanings(v.isPersonalMeaning() ? v.getPersonalAcceptedMeanings() : List.of()).build();
        if (!v.isPersonalMeaning() && v.getSharedTranslationId() != null) {
            jdbc.query(
                    "select accepted_meanings::text,provider from dictionary_translations where translation_id=? and " +
                            "not invalidated",
                    (org.springframework.jdbc.core.RowCallbackHandler) row -> {
                        response.setAcceptedMeanings(json.readValue(row.getString(1),
                                new tools.jackson.core.type.TypeReference<List<String>>() {
                                }));
                        response.setProvider(row.getString(2));
                    }, v.getSharedTranslationId());
        }
        return response;
    }
}
