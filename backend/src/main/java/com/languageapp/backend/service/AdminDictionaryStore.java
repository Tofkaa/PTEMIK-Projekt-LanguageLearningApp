package com.languageapp.backend.service;

import com.languageapp.backend.entity.*;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.exception.*;
import com.languageapp.backend.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.*;

/**
 * Public translations use dictionary -> card locks. Support edits use account -> card locks, never dictionary locks.
 */
@Service
@RequiredArgsConstructor
public class AdminDictionaryStore {
    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final StudentVocabularyRepository vocabulary;
    private final AdminLogRepository logs;
    private final ObjectMapper json;
    private final AuditTrail auditTrail;

    public record Translation(UUID translationId, String sourceLanguage, String targetLanguage, String word,
                              String translation, List<String> acceptedMeanings, long version, String origin,
                              boolean invalidated, int linkedCards, String provider) {
    }

    public record Mutation(long version, String translation, List<String> acceptedMeanings, String reason) {
        public Mutation(long version, String translation, String reason) {
            this(version, translation, null, reason);
        }
    }

    public record Support(long version, String translation, String reason) {
    }

    public record Card(UUID vocabularyId, UUID userId, UUID courseId, String courseTitle, String word,
                       String translation, boolean manuallyAdded, boolean personalMeaning, long version, int srsLevel,
                       java.time.Instant nextPracticeAt, boolean suspended) {
    }

    public User actor(String email) {
        return users.findByEmail(email).filter(u -> u.isActive() && u.getRole() == Role.ADMIN)
                .orElseThrow(() -> new ForbiddenException("Adminisztrátori jogosultság szükséges."));
    }

    @Transactional(readOnly = true)
    public Translation get(UUID id, String actor) {
        actor(actor);
        return read(id, false);
    }

    private Translation read(UUID id, boolean lock) {
        var rows = jdbc.query(
                "select d.translation_id,d.source_language,d.target_language,d.word_key,d.translation,d" +
                        ".accepted_meanings::text,d.translation_version,d.origin,d.invalidated,(select count(*) from " +
                        "student_vocabulary v where v.shared_translation_id=d.translation_id and not v" +
                        ".personal_meaning) linked,d.provider from dictionary_translations d where d.translation_id=?" +
                        (lock ? " for update of d" : ""),
                (r, n) -> new Translation(r.getObject(1, UUID.class), r.getString(2), r.getString(3), r.getString(4),
                        r.getString(5),
                        json.readValue(r.getString(6), new tools.jackson.core.type.TypeReference<List<String>>() {
                        }), r.getLong(7), r.getString(8), r.getBoolean(9), r.getInt(10), r.getString(11)), id);
        if (rows.isEmpty()) throw new ResourceNotFoundException("A közös fordítás nem található.");
        return rows.getFirst();
    }

    public static String reason(String value) {
        if (value == null || value.isBlank() || value.length() > 500 ||
                value.codePoints().anyMatch(Character::isISOControl))
            throw new BadRequestException("Adj meg legfeljebb 500 karakteres indoklást.");
        return value.strip();
    }

    public static String meaning(String value) {
        if (value == null || value.isBlank() || value.length() > 200 ||
                value.codePoints().anyMatch(Character::isISOControl) ||
                Set.of("Ismeretlen jelentés", "Fordítás nem érhető el").contains(value.strip()))
            throw new BadRequestException("Adj meg használható, legfeljebb 200 karakteres jelentést.");
        return value.strip();
    }

    public static List<String> meanings(String primary, List<String> values) {
        if (values == null || values.size() > 10)
            throw new BadRequestException("Legfeljebb 10 alternatív jelentés adható meg.");
        var seen = new HashSet<String>();
        seen.add(normalized(primary));
        var cleaned = new ArrayList<String>();
        for (var value : values) {
            String candidate = meaning(value);
            if (!seen.add(normalized(candidate)))
                throw new BadRequestException("A fő és az alternatív jelentések nem ismétlődhetnek.");
            cleaned.add(candidate);
        }
        return List.copyOf(cleaned);
    }

    public static String normalized(String value) {
        return java.text.Normalizer.normalize(value.strip(), java.text.Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    private void version(Translation previous, long version) {
        if (previous.version() != version)
            throw new ConflictException("A fordítás közben megváltozott. Töltsd újra, és ellenőrizd a módosítást.");
    }

    @Transactional(timeout = 15)
    public Translation save(UUID id, Mutation request, String email) {
        return save(id, request, email, null);
    }

    @Transactional(timeout = 15)
    public Translation save(UUID id, Mutation request, String email, String proposalProvider) {
        var admin = actor(email);
        String reason = reason(request.reason()), translation = meaning(request.translation());
        var previous = read(id, true);
        version(previous, request.version());
        var alternatives = meanings(translation,
                request.acceptedMeanings() == null ? previous.acceptedMeanings() : request.acceptedMeanings());
        String provider = proposalProvider == null && translation.equals(previous.translation()) ? previous.provider() :
                proposalProvider;
        jdbc.update(
                "update dictionary_translations set translation=?,accepted_meanings=?::jsonb,invalidated=false," +
                        "origin='ADMIN',provider=?,translation_version=translation_version+1," +
                        "updated_at=clock_timestamp(),lease_owner=null,lease_until=null where translation_id=?",
                translation, json.writeValueAsString(alternatives), provider, id);
        int affected = jdbc.update(
                "update student_vocabulary set translation=?,shared_translation_version=?," +
                        "content_version=content_version+1 where shared_translation_id=? and not personal_meaning",
                translation, previous.version() + 1, id);
        var current = read(id, false);
        audit(admin, "DICTIONARY_TRANSLATION_CORRECTED", null,
                Map.of("translationId", id, "before", Objects.toString(previous.translation(), ""), "after",
                        translation, "acceptedMeaningsBefore", previous.acceptedMeanings(), "acceptedMeaningsAfter",
                        alternatives, "reason", reason, "affectedCards", affected));
        auditTrail.success(admin.getUserId(), "DICTIONARY_TRANSLATION_CORRECTED", "DICTIONARY_TRANSLATION", id,
                sharedState(previous), sharedState(current, affected), "ADMIN_CORRECTION");
        return current;
    }

    @Transactional(timeout = 15)
    public Translation invalidate(UUID id, Mutation request, String email) {
        var admin = actor(email);
        String reason = reason(request.reason());
        var previous = read(id, true);
        version(previous, request.version());
        jdbc.update(
                "update dictionary_translations set invalidated=true,translation_version=translation_version+1," +
                        "updated_at=clock_timestamp(),lease_owner=null,lease_until=null where translation_id=?",
                id);
        int affected = jdbc.update(
                "update student_vocabulary set content_version=content_version+1 where shared_translation_id=? and " +
                        "not personal_meaning",
                id);
        var current = read(id, false);
        audit(admin, "DICTIONARY_TRANSLATION_INVALIDATED", null,
                Map.of("translationId", id, "reason", reason, "affectedCards", affected));
        auditTrail.success(admin.getUserId(), "DICTIONARY_TRANSLATION_INVALIDATED", "DICTIONARY_TRANSLATION", id,
                sharedState(previous), sharedState(current, affected), "ADMIN_INVALIDATION");
        return current;
    }

    @Transactional
    public void previewed(UUID id, long expected, String suggestion, String reason, String email) {
        var admin = actor(email);
        var current = read(id, false);
        version(current, expected);
        audit(admin, "DICTIONARY_REFRESH_PREVIEWED", null,
                Map.of("translationId", id, "suggestion", meaning(suggestion), "reason", reason(reason)));
    }

    @Transactional
    public Card supportSave(UUID owner, UUID id, Support request, String email) {
        var admin = actor(email);
        String reason = reason(request.reason()), translation = meaning(request.translation());
        var word = owned(owner, id, request.version());
        var before = cardState(word);
        word.setTranslation(translation);
        word.setSharedTranslationId(null);
        word.setSharedTranslationVersion(null);
        vocabulary.flush();
        audit(admin, "VOCABULARY_CARD_CORRECTED", owner, Map.of("vocabularyId", id, "reason", reason));
        auditTrail.successForSubject(admin.getUserId(), "VOCABULARY_CARD_CORRECTED", "VOCABULARY_CARD", id, owner,
                before, cardState(word), "CARD_SUPPORT");
        return view(word);
    }

    @Transactional
    public void supportDelete(UUID owner, UUID id, Support request, String email) {
        var admin = actor(email);
        String reason = reason(request.reason());
        var word = owned(owner, id, request.version());
        var before = cardState(word);
        audit(admin, "VOCABULARY_CARD_DELETED", owner, Map.of("vocabularyId", id, "reason", reason));
        vocabulary.delete(word);
        vocabulary.flush();
        auditTrail.successForSubject(admin.getUserId(), "VOCABULARY_CARD_DELETED", "VOCABULARY_CARD", id, owner,
                before, null, "CARD_SUPPORT");
    }

    private Map<String, Object> sharedState(Translation value) {
        var state = new LinkedHashMap<String, Object>();
        state.put("translation", value.translation());
        state.put("acceptedMeanings", value.acceptedMeanings());
        state.put("version", value.version());
        state.put("origin", value.origin());
        state.put("provider", value.provider());
        state.put("invalidated", value.invalidated());
        return state;
    }

    private Map<String, Object> sharedState(Translation value, int affectedCards) {
        var state = sharedState(value);
        state.put("affectedCards", affectedCards);
        return state;
    }

    private Map<String, ?> cardState(StudentVocabulary value) {
        return Map.of("courseId", value.getCourse().getCourseId(), "version", value.getContentVersion(),
                "sharedTranslation", value.getSharedTranslationId() != null,
                "personalMeaning", value.isPersonalMeaning());
    }

    private StudentVocabulary owned(UUID owner, UUID id, long version) {
        var user = users.findForLearningUpdate(owner).filter(u -> u.getRole() != Role.DELETED)
                .orElseThrow(() -> new ResourceNotFoundException("A felhasználó nem található vagy törölt."));
        var word = vocabulary.findById(id).orElseThrow(() -> new ResourceNotFoundException("A kártya nem található."));
        if (!word.getUser().getUserId().equals(user.getUserId()))
            throw new ResourceNotFoundException("A kártya nem ehhez a felhasználóhoz tartozik.");
        if (word.getContentVersion() != version)
            throw new ConflictException("A kártya közben megváltozott. Töltsd újra a listát.");
        return word;
    }

    private Card view(StudentVocabulary v) {
        return new Card(v.getVocabularyId(), v.getUser().getUserId(), v.getCourse().getCourseId(),
                v.getCourse().getTitle(), v.getWord(), v.getTranslation(), v.isManuallyAdded(), v.isPersonalMeaning(),
                v.getContentVersion(), v.getSrsLevel(), v.getNextPracticeAt(), false);
    }

    private void audit(User admin, String action, UUID target, Map<String, Object> detail) {
        var log = new AdminLog();
        log.setAdmin(admin);
        log.setTargetUserId(target);
        log.setActionType(action);
        log.setDetails(json.writeValueAsString(detail));
        logs.saveAndFlush(log);
    }
}
