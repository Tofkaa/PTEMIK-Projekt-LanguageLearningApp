package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.*;
import com.languageapp.backend.dto.response.DynamicExerciseDTO;
import com.languageapp.backend.dto.response.DynamicPracticeResult;
import com.languageapp.backend.dto.response.AchievementFeedback;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.exception.*;
import com.languageapp.backend.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.text.Normalizer;
import java.util.*;
import java.util.stream.Collectors;

@Service @RequiredArgsConstructor
public class DynamicPracticeService {
    private final CourseAccess courseAccess;
    private final UserRepository users;
    private final StudentVocabularyRepository vocabularyRepository;
    private final DynamicPracticeAttemptRepository attempts;
    private final StreakService streak;
    private final AchievementService achievements;
    private final Clock clock;
    private final VocabularyBudgets budgets;
    private final tools.jackson.databind.ObjectMapper json;
    private static final int MAX_QUESTIONS = 10;
    private static final int DISTRACTOR_POOL_SIZE = 100;

    public record Start(UUID attemptId, List<DynamicExerciseDTO> exercises) { }
    public record Checked(String answer,boolean correct,String correctAnswer) { }

    @Transactional
    public Start start(String email,UUID courseId) {
        User user=account(email);requireCourse(user,courseId);
        var pending=attempts.findFirstByUser_UserIdAndCourse_CourseIdAndCompletedAtIsNullOrderByStartedAtDesc(user.getUserId(),courseId);
        if(pending.isPresent()) {
            var previous=pending.get();
            var cards=vocabularyRepository.findAllById(previous.getQuestions().stream().map(DynamicPracticeAttempt.Question::vocabularyId).toList()).stream().collect(Collectors.toMap(StudentVocabulary::getVocabularyId,v->v));
            boolean stale=previous.getQuestions().stream().anyMatch(q->{var v=cards.get(q.vocabularyId());return v==null || v.isSuspended() || q.contentVersion()!=null && q.contentVersion()!=v.getContentVersion();});
            if(!stale)return publicStart(previous);
            previous.setCompletedAt(clock.instant());previous.setResult(json.convertValue(new DynamicPracticeResult(List.of(),0,previous.getQuestions().size(),0,user.getStreak()),new tools.jackson.core.type.TypeReference<Map<String,Object>>() { }));
        }
        courseAccess.requireLearning(user.getUserId(),courseId,true);
        var dueWords=vocabularyRepository.findAllByUser_UserIdAndCourse_CourseIdAndNextPracticeAtLessThanEqualOrderByNextPracticeAtAsc(
                user.getUserId(),courseId,clock.instant(),PageRequest.of(0,MAX_QUESTIONS));
        if(dueWords.isEmpty())return new Start(null,List.of());
        var allCourseWords=vocabularyRepository.findAllByUserAndCourse(user,user.getActiveCourse(),PageRequest.of(0,DISTRACTOR_POOL_SIZE));
        var generated=generate(user,dueWords,allCourseWords);
        var allocation=new ArrayList<DynamicPracticeAttempt.Question>();
        for(var exercise:generated){
            var word=dueWords.stream().filter(v->v.getWord().equals(exercise.getTargetWord())).findFirst().orElseThrow();
            String expected=exercise.getCorrectAnswer();
            exercise.setCorrectAnswer(null);exercise.setTargetWord(null);exercise.setHint(null);
            allocation.add(new DynamicPracticeAttempt.Question(word.getVocabularyId(),exercise,expected,word.isPersonalMeaning(),word.getContentVersion()));
        }
        var attempt=new DynamicPracticeAttempt();attempt.setUser(user);attempt.setCourse(user.getActiveCourse());
        attempt.setStartedAt(clock.instant());attempt.setQuestions(allocation);attempts.saveAndFlush(attempt);
        return publicStart(attempt);
    }

    @Transactional
    public Checked check(String email,DynamicPracticeCheckRequest request){
        requireAnswer(request.answer());if(request.attemptId()==null || request.exerciseId()==null)throw invalid();
        User user=account(email);var attempt=owned(user,request.attemptId());
        var question=question(attempt,request.exerciseId());
        if (attempt.getCompletedAt() != null) {
            // A second browser tab may still be stepping through a completed attempt: replay only its frozen feedback.
            String accepted = attempt.getAcceptedAnswers().get(request.exerciseId());
            if (accepted == null) throw invalid();
            return new Checked(accepted, equal(accepted, question.expectedAnswer()), question.expectedAnswer());
        }
        var current=vocabularyRepository.findById(question.vocabularyId()).orElseThrow(()->new ConflictException("A kártyát közben törölték. Indítsd újra a gyakorlást."));
        if(current.isSuspended() || question.contentVersion()!=null && question.contentVersion()!=current.getContentVersion())throw new ConflictException("A fordítás megváltozott vagy felülvizsgálat alatt áll. Indítsd újra a gyakorlást.");
        var answers=new LinkedHashMap<>(attempt.getAcceptedAnswers());answers.putIfAbsent(request.exerciseId(),request.answer());attempt.setAcceptedAnswers(answers);
        String accepted=answers.get(request.exerciseId());return new Checked(accepted,equal(accepted,question.expectedAnswer()),question.expectedAnswer());
    }

    /** Shared account lock serializes allocation, first-answer checks, SRS changes and one final reward. */
    @Transactional
    public DynamicPracticeResult submit(String email, DynamicPracticeSubmitRequest request) {
        if (request.getAttemptId() == null || request.getResults() == null || request.getResults().isEmpty()
                || request.getResults().size() > MAX_QUESTIONS || request.getTimeTakenSeconds() < 0) throw invalid();
        var submittedIds = new HashSet<UUID>();
        for (var answer : request.getResults()) {
            if (answer == null || answer.getExerciseId() == null || !submittedIds.add(answer.getExerciseId())) throw invalid();
            requireAnswer(answer.getAnswer());
        }

        User user = account(email);
        var attempt = owned(user, request.getAttemptId());
        if (attempt.getCompletedAt() != null) return json.convertValue(attempt.getResult(), DynamicPracticeResult.class);
        if (request.getResults().size() != attempt.getQuestions().size()) throw invalid();

        int correct = 0, earnedXp = 0, applied = 0, personalXp = 0;
        boolean personalRound=attempt.getQuestions().stream().anyMatch(q->Boolean.TRUE.equals(q.personalMeaning()));
        Instant now = clock.instant();
        var accepted = new LinkedHashMap<>(attempt.getAcceptedAnswers());
        for (var answer : request.getResults()) {
            var question = question(attempt, answer.getExerciseId());
            // A revealed first answer is final. Final submission cannot replace it with the exposed solution.
            if (accepted.containsKey(answer.getExerciseId())
                    && !accepted.get(answer.getExerciseId()).equals(answer.getAnswer())) throw invalid();
            accepted.put(answer.getExerciseId(), answer.getAnswer());
            boolean right = equal(answer.getAnswer(), question.expectedAnswer());
            if (right) correct++;

            var word = vocabularyRepository.findById(question.vocabularyId()).orElse(null);
            if (word == null || word.isSuspended() || !word.getUser().getUserId().equals(user.getUserId())
                    || !word.getCourse().getCourseId().equals(attempt.getCourse().getCourseId())
                    || word.getNextPracticeAt() != null && word.getNextPracticeAt().isAfter(now)
                    || question.contentVersion()!=null && question.contentVersion()!=word.getContentVersion()) continue;
            // Another practice mode may have reviewed this word since allocation; only still-due words earn.
            applied++;
            word.setLastPracticedAt(now);
            word.setSrsLevel(right ? Math.min(6, word.getSrsLevel() + 1) : 0);
            if (right) { if(Boolean.TRUE.equals(question.personalMeaning()))personalXp++;else earnedXp+=2; }
            int days = switch (word.getSrsLevel()) {
                case 0 -> 0; case 1 -> 1; case 2 -> 3; case 3 -> 7;
                case 4 -> 14; case 5 -> 30; default -> 90;
            };
            word.setNextPracticeAt(now.plus(days, ChronoUnit.DAYS));
        }

        int total = attempt.getQuestions().size();
        if (correct == total && applied == total) {if(personalRound)personalXp+=5;else earnedXp+=10;}
        int automaticXp = earnedXp;
        int creditedPersonalXp = personalXp > 0 ? budgets.award(user.getUserId(), personalXp) : 0;
        earnedXp += creditedPersonalXp;
        List<AchievementFeedback> awards = List.of();
        if (applied > 0) {
            user.setXp(user.getXp() + earnedXp);
            streak.updateActivity(user);
            awards = achievements.checkAndAwardAchievements(user, personalRound ? -1 : correct * 100 / total);
        }
        var limits = budgets.limits(user.getUserId());
        var rewards = new DynamicPracticeResult.Rewards(automaticXp, creditedPersonalXp,
                limits.personalXpToday(), limits.dailyXpLimit());
        var result = new DynamicPracticeResult(awards, correct, total, earnedXp, user.getStreak(), rewards);
        attempt.setAcceptedAnswers(accepted);
        attempt.setCompletedAt(now);
        attempt.setResult(json.convertValue(result,new tools.jackson.core.type.TypeReference<Map<String,Object>>() { }));
        return result;
    }

    private User account(String email) {
        return users.findByEmailForAuthentication(email)
                .filter(user -> user.isActive() && user.getRole() != com.languageapp.backend.enums.Role.DELETED)
                .orElseThrow(() -> new ForbiddenException("A fiók nem érhető el."));
    }

    private void requireCourse(User user, UUID course) {
        if (course == null || !course.equals(user.getActiveCourse().getCourseId()))
            throw new ConflictException("A kurzus megváltozott. Nyisd meg újra a gyakorlást.");
    }

    private DynamicPracticeAttempt owned(User user, UUID id) {
        var attempt = attempts.findById(id).orElseThrow(() -> new ResourceNotFoundException("A gyakorlás nem található."));
        if (!attempt.getUser().getUserId().equals(user.getUserId()))
            throw new ForbiddenException("Ez a gyakorlás másik felhasználóhoz tartozik.");
        requireCourse(user, attempt.getCourse().getCourseId());
        return attempt;
    }

    private DynamicPracticeAttempt.Question question(DynamicPracticeAttempt attempt, UUID id) {
        return attempt.getQuestions().stream().filter(question -> question.exercise().getExerciseId().equals(id))
                .findFirst().orElseThrow(this::invalid);
    }

    private Start publicStart(DynamicPracticeAttempt attempt) {
        return new Start(attempt.getAttemptId(), attempt.getQuestions().stream()
                .map(DynamicPracticeAttempt.Question::exercise).toList());
    }

    private boolean equal(String answer, String expected) {
        return Normalizer.normalize(answer.trim(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT)
                .equals(Normalizer.normalize(expected.trim(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT));
    }

    private void requireAnswer(String answer) { if (answer == null || answer.length() > 10000) throw invalid(); }
    private BadRequestException invalid() { return new BadRequestException("Érvénytelen gyakorlási válasz vagy kiosztás."); }

    private List<DynamicExerciseDTO> generate(User user,List<StudentVocabulary> dueWords,List<StudentVocabulary> allCourseWords){
        List<DynamicExerciseDTO> dynamicExercises=new ArrayList<>();
        for (StudentVocabulary item : dueWords) {
            int exerciseTypeSelector = new Random().nextInt(3);

            if (exerciseTypeSelector == 0) {

                List<String> wrongOptions = allCourseWords.stream()
                        .filter(w -> !w.getWord().equalsIgnoreCase(item.getWord()))
                        .map(StudentVocabulary::getTranslation)
                        .filter(translation -> !translation.isBlank() && !translation.equalsIgnoreCase(item.getTranslation()))
                        .distinct()
                        .collect(Collectors.toList());
                Collections.shuffle(wrongOptions);

                List<String> options = new ArrayList<>();
                options.add(item.getTranslation());
                if (wrongOptions.size() >= 3) {
                    options.addAll(wrongOptions.subList(0, 3));
                } else {
                    options.addAll(wrongOptions);
                    options.add("alternatív jelentés");
                }
                Collections.shuffle(options);

                dynamicExercises.add(DynamicExerciseDTO.builder()
                        .exerciseId(UUID.randomUUID())
                        .type("MULTIPLE_CHOICE")
                        .question("Mi a jelentése ennek a szónak: " + item.getWord() + "?")
                        .questionLang("hu").answerLang("hu")
                        .questionParts(List.of(new DynamicExerciseDTO.LanguagePart("Mi a jelentése ennek a szónak: ", "hu"),
                                new DynamicExerciseDTO.LanguagePart(item.getWord(), user.getActiveCourse().getLanguageCode()),
                                new DynamicExerciseDTO.LanguagePart("?", "hu")))
                        .targetWord(item.getWord())
                        .correctAnswer(item.getTranslation())
                        .options(options)
                        .build());

            } else if (exerciseTypeSelector == 1 && item.getWord().contains(" ")) {
                List<String> words = Arrays.asList(item.getWord().split(" "));
                List<String> shuffledWords = new ArrayList<>(words);
                Collections.shuffle(shuffledWords);

                dynamicExercises.add(DynamicExerciseDTO.builder()
                        .exerciseId(UUID.randomUUID())
                        .type("WORD_BANK")
                        .question("Rakd sorba a kifejezés szavait: " + item.getTranslation())
                        .questionLang("hu").answerLang(user.getActiveCourse().getLanguageCode())
                        .targetWord(item.getWord())
                        .correctAnswer(item.getWord())
                        .options(shuffledWords)
                        .build());

            } else {
                dynamicExercises.add(DynamicExerciseDTO.builder()
                        .exerciseId(UUID.randomUUID())
                        .type("TRANSLATION")
                        .question("Fordítsd le magyarra: " + item.getWord())
                        .questionLang("hu").answerLang("hu")
                        .questionParts(List.of(new DynamicExerciseDTO.LanguagePart("Fordítsd le magyarra: ", "hu"),
                                new DynamicExerciseDTO.LanguagePart(item.getWord(), user.getActiveCourse().getLanguageCode())))
                        .targetWord(item.getWord())
                        .correctAnswer(item.getTranslation())
                        .hint(item.getWord() + " = " + item.getTranslation())
                        .build());
            }
        }

        return dynamicExercises;
    }
}
