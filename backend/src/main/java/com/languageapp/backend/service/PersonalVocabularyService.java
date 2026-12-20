package com.languageapp.backend.service;

import com.languageapp.backend.entity.*;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.exception.*;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
@RequiredArgsConstructor
public class PersonalVocabularyService {
    private final UserRepository users;
    private final CourseRepository courses;
    private final StudentVocabularyRepository words;
    private final CourseAccess access;
    private final VocabularyBudgets budgets;
    private final SharedDictionaryService dictionary;
    private final JdbcTemplate jdbc;
    private final tools.jackson.databind.ObjectMapper json;
    private final java.time.Clock clock;

    public record Save(@NotNull UUID courseId, @NotBlank @Size(max = 100) String word,
                       @NotBlank @Size(max = 200) String translation, Long version, List<String> acceptedMeanings) {
        public Save(UUID courseId, String word, String translation, Long version) {
            this(courseId, word, translation, version, null);
        }
    }

    public record Suggest(@NotNull UUID courseId, @NotBlank @Size(max = 100) String word, boolean external) {
    }

    public record Card(UUID vocabularyId, String word, String translation, List<String> acceptedMeanings,
                       boolean manuallyAdded, boolean personalMeaning, long version, boolean existing) {
    }

    private User account(String email) {
        return users.findByEmailForAuthentication(email)
                .filter(u -> u.isActive() && u.getRole() != com.languageapp.backend.enums.Role.DELETED)
                .orElseThrow(() -> new ForbiddenException("A fiók nem érhető el."));
    }

    private String word(String value) {
        com.languageapp.backend.validation.AnswerLimits.requireWord(value);
        String key = VocabularyWordKey.of(value);
        com.languageapp.backend.validation.AnswerLimits.requireWord(key);
        if (key.codePoints().anyMatch(Character::isISOControl)) throw new BadRequestException("Érvénytelen célszó.");
        return key;
    }

    private String meaning(String value) {
        if (value == null || value.isBlank() || value.length() > 200 ||
                value.codePoints().anyMatch(Character::isISOControl))
            throw new BadRequestException("A jelentés 1–200 karakteres szöveg legyen.");
        return value.strip();
    }

    private List<String> alternatives(List<String> values, String main) {
        if (values == null) return List.of();
        if (values.size() > 10) throw new BadRequestException("Legfeljebb tíz további saját jelentés adható meg.");
        var seen = new HashSet<String>();
        seen.add(AdminDictionaryStore.normalized(main));
        var result = new ArrayList<String>();
        for (String value : values) {
            String trimmed = meaning(value), key = AdminDictionaryStore.normalized(trimmed);
            if (key.isBlank() || !seen.add(key))
                throw new BadRequestException("A saját jelentések nem lehetnek üresek vagy ismétlődők.");
            result.add(trimmed);
        }
        return List.copyOf(result);
    }

    private Course course(User user, UUID id) {
        if (id == null) throw new BadRequestException("Válassz kurzust.");
        access.requireLearning(user.getUserId(), id, true);
        return courses.findById(id).orElseThrow(() -> new ResourceNotFoundException("Course not found"));
    }

    @Transactional
    public Card create(String email, Save request) {
        User user = account(email);
        Course course = course(user, request.courseId());
        String key = word(request.word());
        String translation = meaning(request.translation());
        List<String> ownAlternatives = alternatives(request.acceptedMeanings(), translation);
        var existing = words.findByUser_UserIdAndCourse_CourseIdAndWordIgnoreCase(user.getUserId(),
                course.getCourseId(), key);
        if (existing.isPresent()) return card(existing.get(), true);
        budgets.createCard(user.getUserId());
        var entry = new StudentVocabulary();
        entry.setUser(user);
        entry.setCourse(course);
        entry.setWord(key);
        entry.setManuallyAdded(true);
        entry.setSource("MANUAL");
        entry.setNextPracticeAt(clock.instant());
        applyMeaning(entry, translation, ownAlternatives);
        words.saveAndFlush(entry);
        return card(entry, false);
    }

    @Transactional
    public Card update(String email, UUID id, Save request) {
        User user = account(email);
        var entry = owned(user, id);
        course(user, request.courseId());
        if (!entry.getCourse().getCourseId().equals(request.courseId()))
            throw new ConflictException("A szó másik kurzushoz tartozik.");
        if (request.version() == null || request.version() != entry.getContentVersion())
            throw new ConflictException("A kártya megváltozott. Nyisd meg újra.");
        String key = word(request.word()), translation = meaning(request.translation());
        List<String> ownAlternatives = alternatives(
                request.acceptedMeanings() == null ? entry.getPersonalAcceptedMeanings() : request.acceptedMeanings(),
                translation);
        boolean renamed = !VocabularyWordKey.of(entry.getWord()).equals(key);
        if (!VocabularyWordKey.of(entry.getWord()).equals(key)) {
            if (!entry.isManuallyAdded())
                throw new BadRequestException("Automatikus kártyán csak a jelentés módosítható.");
            if (words.findByUser_UserIdAndCourse_CourseIdAndWordIgnoreCase(user.getUserId(), request.courseId(), key)
                    .isPresent()) throw new ConflictException("Ez a szó már szerepel a kurzus szótárában.");
            entry.setWord(key);
        }
        if (renamed || !entry.getTranslation().equals(translation) || entry.isPersonalMeaning()
                || !entry.getPersonalAcceptedMeanings().equals(ownAlternatives)) {
            applyMeaning(entry, translation, ownAlternatives);
        }
        words.flush();
        return card(entry, false);
    }

    private StudentVocabulary owned(User user, UUID id) {
        var entry = words.findById(id).orElseThrow(() -> new ResourceNotFoundException("A szó nem található."));
        if (!entry.getUser().getUserId().equals(user.getUserId()))
            throw new ForbiddenException("Ez a szó másik felhasználóhoz tartozik.");
        return entry;
    }

    @Transactional
    public void delete(String email, UUID id, UUID courseId, long version) {
        User user = account(email);
        var entry = owned(user, id);
        course(user, courseId);
        if (!entry.getCourse().getCourseId().equals(courseId) || entry.getContentVersion() != version)
            throw new ConflictException("A kártya vagy a kurzus megváltozott. Nyisd meg újra.");
        if (!entry.isManuallyAdded()) throw new BadRequestException("Csak kézzel felvett kártya törölhető.");
        words.delete(entry);
        words.flush();
    }

    private void applyMeaning(StudentVocabulary entry, String translation, List<String> ownAlternatives) {
        if (!ownAlternatives.isEmpty()) {
            entry.setTranslation(translation);
            entry.setPersonalAcceptedMeanings(ownAlternatives);
            entry.setPersonalMeaning(true);
            entry.setSharedTranslationId(null);
            entry.setSharedTranslationVersion(null);
            return;
        }
        var rows = jdbc.queryForList(
                "select translation_id,translation,translation_version,accepted_meanings::text accepted_meanings from" +
                        " dictionary_translations where source_language=? and target_language='hu' and word_key=? and" +
                        " not invalidated for share",
                entry.getCourse().translationLanguage().toLowerCase(Locale.ROOT), entry.getWord());
        var common = rows.isEmpty() || rows.getFirst().get("translation") == null ? null : rows.getFirst();
        if (common != null) {
            var accepted = new ArrayList<String>();
            accepted.add((String) common.get("translation"));
            accepted.addAll(json.readValue((String) common.get("accepted_meanings"),
                    new tools.jackson.core.type.TypeReference<List<String>>() {
                    }));
            if (accepted.stream().noneMatch(value -> AdminDictionaryStore.normalized(value)
                    .equals(AdminDictionaryStore.normalized(translation)))) common = null;
        }
        entry.setPersonalAcceptedMeanings(List.of());
        entry.setTranslation(common == null ? translation : (String) common.get("translation"));
        entry.setPersonalMeaning(common == null);
        entry.setSharedTranslationId(common == null ? null : (UUID) common.get("translation_id"));
        entry.setSharedTranslationVersion(
                common == null ? null : ((Number) common.get("translation_version")).longValue());
    }

    @Transactional(readOnly = true)
    public VocabularyBudgets.Limits limits(String email) {
        var user = users.findByEmail(email).orElseThrow(() -> new ResourceNotFoundException("User not found"));
        return budgets.limits(user.getUserId());
    }

    public record Context(UUID userId, String language, boolean enabled, String word, String storedTranslation,
                          String provider) {
    }

    /**
     * Read an owned card before shared/provider lookup; never reuse another learner's private meaning.
     */
    @Transactional(readOnly = true)
    public Context context(String email, Suggest request) {
        String key = word(request.word());
        var user = users.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        access.requireLearning(user.getUserId(), request.courseId());
        var course = courses.findById(request.courseId())
                .orElseThrow(() -> new ResourceNotFoundException("Course not found"));
        var stored = words.findLookupWordSnapshots(user.getUserId(), request.courseId(), List.of(key))
                .stream()
                .filter(card -> card.translation() != null && !card.translation().isBlank()
                        && !Set.of("Ismeretlen jelentés", "Fordítás nem érhető el").contains(card.translation()))
                .findFirst()
                .orElse(null);
        String provider = stored == null || stored.personalMeaning() ? null : jdbc.query("""
                        select d.provider from student_vocabulary v
                        join dictionary_translations d on d.translation_id=v.shared_translation_id
                        where v.vocabulary_id=? and not v.personal_meaning and not d.invalidated and d.translation=?
                        """, (row, index) -> row.getString(1), stored.id(), stored.translation()).stream()
                .filter(Objects::nonNull).findFirst().orElse(null);
        return new Context(user.getUserId(), course.translationLanguage(), course.isDictionaryEnabled(), key,
                stored == null ? null : stored.translation(), provider);
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NEVER)
    public Map<String, String> suggest(Context context, Suggest request) {
        String key = word(request.word());
        if (!key.equals(context.word())) {
            throw new ConflictException("A keresett szó megváltozott. Próbáld újra.");
        }
        if (context.storedTranslation() != null) {
            return suggestion(context.storedTranslation(), "OWN_CARD", context.provider());
        }
        var cached = dictionary.cachedAll(context.language(), List.of(key));
        if (cached.containsKey(key)) {
            return sharedSuggestion(context.language(), key, cached.get(key));
        }
        if (!request.external()) return Map.of();
        if (!context.enabled()) {
            throw new BadRequestException("Ehhez a kurzushoz a külső szótár nincs bekapcsolva.");
        }
        if (key.codePoints().noneMatch(Character::isLetter)) {
            throw new BadRequestException("Szótári segítséghez legalább egy betűt tartalmazó szót vagy kifejezést adj meg.");
        }
        return sharedSuggestion(context.language(), key,
                dictionary.translateForLearner(context.language(), List.of(key), context.userId()).get(key));
    }

    private Map<String, String> sharedSuggestion(String language, String key, String translation) {
        String provider = jdbc.query("""
                        select provider from dictionary_translations
                        where source_language=? and target_language='hu' and word_key=? and translation=? and not invalidated
                        """, (row, index) -> row.getString(1), language.strip().toLowerCase(Locale.ROOT), key,
                        translation)
                .stream().filter(Objects::nonNull).findFirst().orElse(null);
        return suggestion(translation, "SHARED", provider);
    }

    private Map<String, String> suggestion(String translation, String source, String provider) {
        return provider == null ? Map.of("translation", translation, "source", source)
                : Map.of("translation", translation, "source", source, "provider", provider);
    }

    private Card card(StudentVocabulary v, boolean existing) {
        return new Card(v.getVocabularyId(), v.getWord(), v.getTranslation(), v.getPersonalAcceptedMeanings(),
                v.isManuallyAdded(), v.isPersonalMeaning(), v.getContentVersion(), existing);
    }
}
