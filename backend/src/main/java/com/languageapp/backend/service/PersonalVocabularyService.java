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

@Service @RequiredArgsConstructor
public class PersonalVocabularyService {
    private final UserRepository users;
    private final CourseRepository courses;
    private final StudentVocabularyRepository words;
    private final CourseAccess access;
    private final VocabularyBudgets budgets;
    private final SharedDictionaryService dictionary;
    private final JdbcTemplate jdbc;
    private final java.time.Clock clock;
    public record Save(@NotNull UUID courseId,@NotBlank @Size(max=100) String word,@NotBlank @Size(max=200) String translation,Long version) { }
    public record Suggest(@NotNull UUID courseId,@NotBlank @Size(max=100) String word,boolean external) { }
    public record Card(UUID vocabularyId,String word,String translation,boolean manuallyAdded,boolean personalMeaning,long version,boolean existing) { }
    private User account(String email){return users.findByEmailForAuthentication(email).filter(u->u.isActive() && u.getRole()!=com.languageapp.backend.enums.Role.DELETED).orElseThrow(()->new ForbiddenException("A fiók nem érhető el."));}
    private String word(String value){com.languageapp.backend.validation.AnswerLimits.requireWord(value);String key=VocabularyWordKey.of(value);com.languageapp.backend.validation.AnswerLimits.requireWord(key);if(key.codePoints().anyMatch(Character::isISOControl))throw new BadRequestException("Érvénytelen célszó.");return key;}
    private String meaning(String value){if(value==null || value.isBlank() || value.length()>200 || value.codePoints().anyMatch(Character::isISOControl))throw new BadRequestException("A jelentés 1–200 karakteres szöveg legyen.");return value.strip();}
    private Course course(User user,UUID id){if(id==null)throw new BadRequestException("Válassz kurzust.");access.requireLearning(user.getUserId(),id,true);return courses.findById(id).orElseThrow(()->new ResourceNotFoundException("Course not found"));}
    @Transactional
    public Card create(String email,Save request){
        User user=account(email);Course course=course(user,request.courseId());String key=word(request.word());String translation=meaning(request.translation());
        var existing=words.findByUser_UserIdAndCourse_CourseIdAndWordIgnoreCase(user.getUserId(),course.getCourseId(),key);
        if(existing.isPresent())return card(existing.get(),true);
        budgets.createCard(user.getUserId());
        var entry=new StudentVocabulary();entry.setUser(user);entry.setCourse(course);entry.setWord(key);entry.setManuallyAdded(true);entry.setSource("MANUAL");entry.setNextPracticeAt(clock.instant());
        applyMeaning(entry,translation);words.saveAndFlush(entry);return card(entry,false);
    }
    @Transactional
    public Card update(String email,UUID id,Save request){
        User user=account(email);var entry=owned(user,id);course(user,request.courseId());
        if(!entry.getCourse().getCourseId().equals(request.courseId()))throw new ConflictException("A szó másik kurzushoz tartozik.");
        if(request.version()==null || request.version()!=entry.getContentVersion())throw new ConflictException("A kártya megváltozott. Nyisd meg újra.");
        String key=word(request.word()),translation=meaning(request.translation());
        boolean renamed=!VocabularyWordKey.of(entry.getWord()).equals(key);
        if(!VocabularyWordKey.of(entry.getWord()).equals(key)){
            if(!entry.isManuallyAdded())throw new BadRequestException("Automatikus kártyán csak a jelentés módosítható.");
            if(words.findByUser_UserIdAndCourse_CourseIdAndWordIgnoreCase(user.getUserId(),request.courseId(),key).isPresent())throw new ConflictException("Ez a szó már szerepel a kurzus szótárában.");
            entry.setWord(key);
        }
        if(renamed || !entry.getTranslation().equals(translation)) {
            entry.setTranslation(translation);entry.setPersonalMeaning(true);entry.setSharedTranslationId(null);entry.setSharedTranslationVersion(null);
        }
        words.flush();return card(entry,false);
    }
    private StudentVocabulary owned(User user,UUID id){var entry=words.findById(id).orElseThrow(()->new ResourceNotFoundException("A szó nem található."));if(!entry.getUser().getUserId().equals(user.getUserId()))throw new ForbiddenException("Ez a szó másik felhasználóhoz tartozik.");return entry;}
    @Transactional
    public void delete(String email,UUID id,UUID courseId,long version){
        User user=account(email);var entry=owned(user,id);course(user,courseId);
        if(!entry.getCourse().getCourseId().equals(courseId) || entry.getContentVersion()!=version)throw new ConflictException("A kártya vagy a kurzus megváltozott. Nyisd meg újra.");
        if(!entry.isManuallyAdded())throw new BadRequestException("Csak kézzel felvett kártya törölhető.");words.delete(entry);words.flush();
    }
    private void applyMeaning(StudentVocabulary entry,String translation){
        var rows=jdbc.queryForList("select translation_id,translation,translation_version from dictionary_translations where source_language=? and target_language='hu' and word_key=? and translation=? and not invalidated for share",entry.getCourse().translationLanguage().toLowerCase(Locale.ROOT),entry.getWord(),translation);
        boolean common=!rows.isEmpty();
        entry.setTranslation(translation);entry.setPersonalMeaning(!common);
        entry.setSharedTranslationId(common?(UUID)rows.getFirst().get("translation_id"):null);
        entry.setSharedTranslationVersion(common?((Number)rows.getFirst().get("translation_version")).longValue():null);
    }
    @Transactional(readOnly=true)
    public VocabularyBudgets.Limits limits(String email){var user=users.findByEmail(email).orElseThrow(()->new ResourceNotFoundException("User not found"));return budgets.limits(user.getUserId());}
    public record Context(String language, boolean enabled, String word, String storedTranslation) { }

    /** Read an owned card before shared/provider lookup; never reuse another learner's private meaning. */
    @Transactional(readOnly=true)
    public Context context(String email, Suggest request) {
        String key = word(request.word());
        var user = users.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        access.requireLearning(user.getUserId(), request.courseId());
        var course = courses.findById(request.courseId())
                .orElseThrow(() -> new ResourceNotFoundException("Course not found"));
        String stored = words.findLookupWordSnapshots(user.getUserId(), request.courseId(), List.of(key))
                .stream()
                .map(StudentVocabularyRepository.LookupWord::translation)
                .filter(value -> value != null && !value.isBlank()
                        && !Set.of("Ismeretlen jelentés", "Fordítás nem érhető el").contains(value))
                .findFirst()
                .orElse(null);
        return new Context(course.translationLanguage(), course.isDictionaryEnabled(), key, stored);
    }

    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.NEVER)
    public Map<String,String> suggest(Context context, Suggest request) {
        String key = word(request.word());
        if (!key.equals(context.word())) {
            throw new ConflictException("A keresett szó megváltozott. Próbáld újra.");
        }
        if (context.storedTranslation() != null) {
            return Map.of("translation", context.storedTranslation(), "source", "OWN_CARD");
        }
        var cached = dictionary.cachedAll(context.language(), List.of(key));
        if (cached.containsKey(key)) {
            return Map.of("translation", cached.get(key), "source", "SHARED");
        }
        if (!request.external()) return Map.of();
        if (!context.enabled()) {
            throw new BadRequestException("Ehhez a kurzushoz a külső szótár nincs bekapcsolva.");
        }
        return Map.of("translation", dictionary.translateAll(context.language(), List.of(key)).get(key),
                "source", "SHARED");
    }
    private Card card(StudentVocabulary v,boolean existing){return new Card(v.getVocabularyId(),v.getWord(),v.getTranslation(),v.isManuallyAdded(),v.isPersonalMeaning(),v.getContentVersion(),existing);}
}
