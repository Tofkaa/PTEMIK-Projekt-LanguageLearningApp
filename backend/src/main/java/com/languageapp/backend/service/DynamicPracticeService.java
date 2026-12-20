package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.*;
import com.languageapp.backend.dto.response.DynamicExerciseDTO;
import com.languageapp.backend.dto.response.DynamicPracticeResult;
import com.languageapp.backend.dto.response.AchievementFeedback;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.exception.*;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.validation.WordMatching;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DynamicPracticeService {
    private final CourseAccess courseAccess;
    private final UserRepository users;
    private final StudentVocabularyRepository vocabularyRepository;
    private final DynamicPracticeAttemptRepository attempts;
    private final StreakService streak;
    private final AchievementService achievements;
    private final Clock clock;
    private final VocabularyBudgets budgets;
    private final LearningRewards learningRewards;
    private final tools.jackson.databind.ObjectMapper json;
    private final JdbcTemplate jdbc;
    private static final int MAX_QUESTIONS = 10;
    private static final int DISTRACTOR_POOL_SIZE = 100;
    private static final Pattern WORD_SEPARATOR = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    private enum Format {TO_HUNGARIAN, CHOOSE_HUNGARIAN, WORD_BANK, FROM_HUNGARIAN, CHOOSE_TARGET}

    public record Start(UUID attemptId, List<DynamicExerciseDTO> exercises,
                        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                        Map<UUID, WordMatching.Status> matching) {
        public Start(UUID attemptId, List<DynamicExerciseDTO> exercises) {
            this(attemptId, exercises, Map.of());
        }
    }

    public record Checked(String answer, boolean correct, String correctAnswer) {
    }

    @Transactional
    public Start start(String email, UUID courseId) {
        User user = account(email);
        requireCourse(user, courseId);
        var pending = attempts.findFirstByUser_UserIdAndCourse_CourseIdAndCompletedAtIsNullOrderByStartedAtDesc(
                user.getUserId(), courseId);
        if (pending.isPresent()) {
            var previous = pending.get();
            var allocated = previous.getQuestions().stream().flatMap(question -> question.cards().stream()).toList();
            var cards = vocabularyRepository.findAllById(
                            allocated.stream().map(DynamicPracticeAttempt.MatchingCard::vocabularyId).toList())
                    .stream().collect(Collectors.toMap(StudentVocabulary::getVocabularyId, card -> card));
            boolean stale = allocated.stream().anyMatch(card -> changed(card, cards.get(card.vocabularyId())));
            if (!stale) return publicStart(previous);
            previous.setCompletedAt(clock.instant());
            previous.setResult(json.convertValue(
                    new DynamicPracticeResult(List.of(), 0, previous.getQuestions().size(), 0, user.getStreak()),
                    new tools.jackson.core.type.TypeReference<Map<String, Object>>() {
                    }));
        }
        courseAccess.requireLearning(user.getUserId(), courseId, true);
        var dueWords =
                vocabularyRepository.findAllByUser_UserIdAndCourse_CourseIdAndNextPracticeAtLessThanEqualOrderByNextPracticeAtAsc(
                user.getUserId(), courseId, clock.instant(), PageRequest.of(0, MAX_QUESTIONS));
        if (dueWords.isEmpty()) return new Start(null, List.of());
        var allCourseWords = vocabularyRepository.findAllByUserAndCourse(user, user.getActiveCourse(),
                PageRequest.of(0, DISTRACTOR_POOL_SIZE));
        var googleMeanings = new HashSet<String>();
        var meanings = acceptedMeanings(dueWords, allCourseWords, googleMeanings);
        var allocation = new ArrayList<DynamicPracticeAttempt.Question>();
        var matching = selectMatchingCards(dueWords, meanings);
        if (!matching.isEmpty()) allocation.add(matchingQuestion(user, matching, meanings));
        var generated = generate(user, dueWords.stream().filter(word -> !matching.contains(word)).toList(),
                allCourseWords, meanings);
        for (var exercise : generated) {
            var word = dueWords.stream().filter(v -> v.getWord().equals(exercise.getTargetWord())).findFirst()
                    .orElseThrow();
            String expected = exercise.getCorrectAnswer();
            exercise.setCorrectAnswer(null);
            exercise.setTargetWord(null);
            exercise.setHint(null);
            allocation.add(new DynamicPracticeAttempt.Question(word.getVocabularyId(), exercise, expected,
                    word.isPersonalMeaning(), word.getContentVersion(),
                    "TRANSLATION".equals(exercise.getType()) && "hu".equals(exercise.getAnswerLang())
                            ? meanings.getOrDefault(word.getVocabularyId(), List.of()) : List.of()));
        }
        allocation.forEach(question -> {
            if (usesGoogleMeaning(question, googleMeanings))
                question.exercise().setProvider(TranslationClient.PROVIDER);
        });
        var attempt = new DynamicPracticeAttempt();
        attempt.setUser(user);
        attempt.setCourse(user.getActiveCourse());
        attempt.setStartedAt(clock.instant());
        attempt.setQuestions(allocation);
        attempts.saveAndFlush(attempt);
        return publicStart(attempt);
    }

    @Transactional
    public Checked check(String email, DynamicPracticeCheckRequest request) {
        requireAnswer(request.answer());
        if (request.attemptId() == null || request.exerciseId() == null) throw invalid();
        User user = account(email);
        var attempt = owned(user, request.attemptId());
        var question = question(attempt, request.exerciseId());
        if (question.isMatching()) throw invalid();
        if (attempt.getCompletedAt() != null) {
            // A second browser tab may still be stepping through a completed attempt: replay only its frozen feedback.
            String accepted = attempt.getAcceptedAnswers().get(request.exerciseId());
            if (accepted == null) throw invalid();
            return new Checked(accepted, correct(accepted, question), question.expectedAnswer());
        }
        var current = vocabularyRepository.findById(question.vocabularyId())
                .orElseThrow(() -> new ConflictException("A kártyát közben törölték. Indítsd újra a gyakorlást."));
        if (current.isSuspended() ||
                question.contentVersion() != null && question.contentVersion() != current.getContentVersion())
            throw new ConflictException(
                    "A fordítás megváltozott vagy felülvizsgálat alatt áll. Indítsd újra a gyakorlást.");
        var answers = new LinkedHashMap<>(attempt.getAcceptedAnswers());
        answers.putIfAbsent(request.exerciseId(), request.answer());
        attempt.setAcceptedAnswers(answers);
        String accepted = answers.get(request.exerciseId());
        return new Checked(accepted, correct(accepted, question), question.expectedAnswer());
    }

    @Transactional
    public WordMatching.Status match(String email, UUID attemptId, UUID exerciseId, WordMatching.Move move) {
        var attempt = owned(account(email), attemptId);
        var question = question(attempt, exerciseId);
        if (!question.isMatching() || attempt.getCompletedAt() != null) throw invalid();
        var cards = vocabularyRepository.findAllById(
                        question.cards().stream().map(DynamicPracticeAttempt.MatchingCard::vocabularyId).toList())
                .stream().collect(Collectors.toMap(StudentVocabulary::getVocabularyId, card -> card));
        if (question.cards().stream().anyMatch(card -> changed(card, cards.get(card.vocabularyId()))))
            throw new ConflictException("A szókártyák közben megváltoztak. Indítsd újra a gyakorlást.");
        var status = WordMatching.move(WordMatching.decode(question.expectedAnswer()), question.matchingProgress(),
                move);
        if (!status.progress().equals(question.matchingProgress())) {
            attempt.setQuestions(attempt.getQuestions().stream()
                    .map(item -> item == question ? question.withMatchingProgress(status.progress()) : item).toList());
        }
        return status;
    }

    /**
     * Shared account lock serializes allocation, first-answer checks, SRS changes and one final reward.
     */
    @Transactional
    public DynamicPracticeResult submit(String email, DynamicPracticeSubmitRequest request) {
        if (request.getAttemptId() == null || request.getResults() == null || request.getResults().isEmpty()
                || request.getResults().size() > MAX_QUESTIONS || request.getTimeTakenSeconds() < 0) throw invalid();
        var submittedIds = new HashSet<UUID>();
        for (var answer : request.getResults()) {
            if (answer == null || answer.getExerciseId() == null || !submittedIds.add(answer.getExerciseId()))
                throw invalid();
            requireAnswer(answer.getAnswer());
        }

        User user = account(email);
        var attempt = owned(user, request.getAttemptId());
        if (attempt.getCompletedAt() != null)
            return json.convertValue(attempt.getResult(), DynamicPracticeResult.class);
        if (request.getResults().size() != attempt.getQuestions().size()) throw invalid();

        int correct = 0, earnedXp = 0, applied = 0, personalXp = 0;
        var correctReviews = new HashSet<UUID>();
        var allocatedCards = attempt.getQuestions().stream().flatMap(question -> question.cards().stream()).toList();
        boolean personalRound = allocatedCards.stream().anyMatch(DynamicPracticeAttempt.MatchingCard::personalMeaning);
        Instant now = clock.instant();
        var accepted = new LinkedHashMap<>(attempt.getAcceptedAnswers());
        for (var answer : request.getResults()) {
            var question = question(attempt, answer.getExerciseId());
            WordMatching.Progress progress = null;
            boolean right;
            if (question.isMatching()) {
                var status = matchingStatus(question);
                progress = status.progress();
                if (!status.finished() || !WordMatching.encode(progress.pairs()).equals(answer.getAnswer()))
                    throw invalid();
                right = status.correct();
            } else {
                right = correct(answer.getAnswer(), question);
            }
            // A revealed first answer is final. Final submission cannot replace it with the exposed solution.
            if (accepted.containsKey(answer.getExerciseId())
                    && !accepted.get(answer.getExerciseId()).equals(answer.getAnswer())) throw invalid();
            accepted.put(answer.getExerciseId(), answer.getAnswer());
            if (right) correct++;

            for (var card : question.cards()) {
                boolean cardRight = progress == null ? right : progress.pairs().containsKey(card.wordId());
                if (progress != null && !cardRight && !Objects.equals(progress.activeWord(), card.wordId())) continue;
                if (!applyReview(user, attempt, card, cardRight, now)) continue;
                applied++;
                if (cardRight) {
                    correctReviews.add(card.vocabularyId());
                    if (card.personalMeaning()) personalXp++;
                    else earnedXp += 2;
                }
            }
        }

        int total = attempt.getQuestions().size();
        if (correct == total && applied == allocatedCards.size()) {
            if (personalRound) personalXp += 5;
            else earnedXp += 10;
        }
        int automaticXp = earnedXp;
        int creditedPersonalXp = personalXp > 0 ? budgets.award(user.getUserId(), personalXp) : 0;
        earnedXp += creditedPersonalXp;
        List<AchievementFeedback> awards = List.of();
        java.time.LocalDate streakAwardedDay = null;
        if (applied > 0) {
            user.setXp(user.getXp() + earnedXp);
            streakAwardedDay = streak.updateActivity(user, now);
            awards = achievements.checkAndAwardAchievements(user, personalRound ? -1 : correct * 100 / total);
        }
        List<com.languageapp.backend.dto.response.RewardCredit> rewardCredits = List.of();
        if (!correctReviews.isEmpty()) {
            vocabularyRepository.flush();
            rewardCredits = learningRewards.reviews(user.getUserId(), correctReviews, now);
        }
        var limits = budgets.limits(user.getUserId());
        var rewards = new DynamicPracticeResult.Rewards(automaticXp, creditedPersonalXp,
                limits.personalXpToday(), limits.dailyXpLimit());
        var result = new DynamicPracticeResult(awards, correct, total, earnedXp, user.getStreak(), rewards,
                streakAwardedDay == null ? null : streakAwardedDay.toString(), rewardCredits);
        attempt.setAcceptedAnswers(accepted);
        attempt.setCompletedAt(now);
        attempt.setResult(json.convertValue(result, new tools.jackson.core.type.TypeReference<Map<String, Object>>() {
        }));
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
        var attempt = attempts.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("A gyakorlás nem található."));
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
        var matching = new LinkedHashMap<UUID, WordMatching.Status>();
        for (var question : attempt.getQuestions()) {
            if (question.isMatching()) matching.put(question.exercise().getExerciseId(), matchingStatus(question));
        }
        return new Start(attempt.getAttemptId(), attempt.getQuestions().stream()
                .map(DynamicPracticeAttempt.Question::exercise).toList(), matching);
    }

    private WordMatching.Status matchingStatus(DynamicPracticeAttempt.Question question) {
        return WordMatching.status(WordMatching.decode(question.expectedAnswer()), question.matchingProgress());
    }

    private boolean changed(DynamicPracticeAttempt.MatchingCard card, StudentVocabulary word) {
        return word == null || word.isSuspended()
                || card.contentVersion() != null && card.contentVersion() != word.getContentVersion();
    }

    private boolean applyReview(User user, DynamicPracticeAttempt attempt, DynamicPracticeAttempt.MatchingCard card,
            boolean right, Instant now) {
        var word = vocabularyRepository.findById(card.vocabularyId()).orElse(null);
        if (changed(card, word) || !word.getUser().getUserId().equals(user.getUserId())
                || !word.getCourse().getCourseId().equals(attempt.getCourse().getCourseId())
                || word.getNextPracticeAt() != null && word.getNextPracticeAt().isAfter(now)) return false;
        word.setLastPracticedAt(now);
        word.setSrsLevel(right ? Math.min(6, word.getSrsLevel() + 1) : 0);
        int days = switch (word.getSrsLevel()) {
            case 0 -> 0;
            case 1 -> 1;
            case 2 -> 3;
            case 3 -> 7;
            case 4 -> 14;
            case 5 -> 30;
            default -> 90;
        };
        word.setNextPracticeAt(now.plus(days, ChronoUnit.DAYS));
        return true;
    }

    private List<StudentVocabulary> selectMatchingCards(List<StudentVocabulary> dueWords,
            Map<UUID, List<String>> alternatives) {
        var selected = new ArrayList<StudentVocabulary>();
        var words = new HashSet<String>();
        var meanings = new HashSet<String>();
        for (var card : dueWords) {
            String word = WordMatching.normalizeLabel(card.getWord());
            String meaning = WordMatching.normalizeLabel(card.getTranslation());
            var all = allMeanings(card, alternatives);
            if (word.isEmpty() || meaning.isEmpty() || words.contains(word) ||
                    all.stream().map(WordMatching::normalizeLabel).anyMatch(meanings::contains)) continue;
            words.add(word);
            all.stream().map(WordMatching::normalizeLabel).forEach(meanings::add);
            selected.add(card);
            if (selected.size() == WordMatching.MIN_PAIRS) return selected;
        }
        return List.of();
    }

    private DynamicPracticeAttempt.Question matchingQuestion(User user, List<StudentVocabulary> words,
            Map<UUID, List<String>> alternatives) {
        var definition = WordMatching.create(
                words.stream().map(card -> new WordMatching.Labels(card.getWord(), displayMeaning(card, alternatives)))
                        .toList(),
                user.getActiveCourse().getLanguageCode());
        var byWord = words.stream().collect(Collectors.toMap(StudentVocabulary::getWord, card -> card));
        var cards = definition.board().words().stream().map(tile -> {
            var card = byWord.get(tile.text());
            return new DynamicPracticeAttempt.MatchingCard(tile.id(), card.getVocabularyId(), card.isPersonalMeaning(),
                    card.getContentVersion());
        }).toList();
        var exercise = DynamicExerciseDTO.builder().exerciseId(UUID.randomUUID()).type(WordMatching.TYPE)
                .question(WordMatching.QUESTION).questionLang("hu").answerLang("hu").matching(definition.board())
                .build();
        return new DynamicPracticeAttempt.Question(null, exercise, WordMatching.encode(definition.key()), null, null,
                cards, null, null);
    }

    private boolean equal(String answer, String expected) {
        return Normalizer.normalize(answer.trim(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT)
                .equals(Normalizer.normalize(expected.trim(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT));
    }

    private boolean correct(String answer, DynamicPracticeAttempt.Question question) {
        return equal(answer, question.expectedAnswer()) || ("TRANSLATION".equals(question.exercise().getType())
                && question.acceptedAnswers() != null &&
                question.acceptedAnswers().stream().anyMatch(value -> equal(answer, value)));
    }

    private Map<UUID, List<String>> acceptedMeanings(List<StudentVocabulary> due, List<StudentVocabulary> pool,
            Set<String> googleMeanings) {
        var ids = java.util.stream.Stream.concat(due.stream(), pool.stream()).filter(card -> !card.isPersonalMeaning())
                .map(StudentVocabulary::getSharedTranslationId).filter(Objects::nonNull).distinct().toList();
        var byShared = new HashMap<UUID, List<String>>();
        if (!ids.isEmpty()) jdbc.query(
                "select translation_id,accepted_meanings::text,translation,provider from dictionary_translations " +
                        "where not invalidated and translation_id in (" +
                        String.join(",", Collections.nCopies(ids.size(), "?")) + ")",
                (org.springframework.jdbc.core.RowCallbackHandler) row -> {
                    byShared.put(row.getObject(1, UUID.class),
                            json.readValue(row.getString(2), new tools.jackson.core.type.TypeReference<List<String>>() {
                            }));
                    if (TranslationClient.PROVIDER.equals(row.getString(4))) googleMeanings.add(row.getString(3));
                }, ids.toArray());
        var result = new HashMap<UUID, List<String>>();
        java.util.stream.Stream.concat(due.stream(), pool.stream()).forEach(card -> result.put(card.getVocabularyId(),
                card.isPersonalMeaning() ? card.getPersonalAcceptedMeanings() :
                        byShared.getOrDefault(card.getSharedTranslationId(), List.of())));
        return result;
    }

    private boolean usesGoogleMeaning(DynamicPracticeAttempt.Question question, Set<String> googleMeanings) {
        if (googleMeanings.isEmpty()) return false;
        var exercise = question.exercise();
        if (question.isMatching()) {
            return exercise.getMatching().meanings().stream().anyMatch(card -> googleMeanings.contains(card.text()));
        }
        if ("hu".equals(exercise.getAnswerLang())) {
            return googleMeanings.contains(question.expectedAnswer())
                    || (exercise.getOptions() != null &&
                    exercise.getOptions().stream().anyMatch(googleMeanings::contains));
        }
        String prompt = exercise.getQuestion();
        return googleMeanings.contains(prompt.substring(prompt.indexOf(": ") + 2));
    }

    private List<String> allMeanings(StudentVocabulary card, Map<UUID, List<String>> alternatives) {
        var values = new ArrayList<String>();
        values.add(card.getTranslation());
        values.addAll(alternatives.getOrDefault(card.getVocabularyId(), List.of()));
        return values;
    }

    private String displayMeaning(StudentVocabulary card, Map<UUID, List<String>> alternatives) {
        var list = alternatives.getOrDefault(card.getVocabularyId(), List.of());
        return list.isEmpty() || new Random().nextBoolean() ? card.getTranslation() :
                list.get(new Random().nextInt(list.size()));
    }

    private void requireAnswer(String answer) {
        if (answer == null || answer.length() > 10000) throw invalid();
    }

    private BadRequestException invalid() {
        return new BadRequestException("Érvénytelen gyakorlási válasz vagy kiosztás.");
    }

    private List<DynamicExerciseDTO> generate(User user, List<StudentVocabulary> dueWords,
            List<StudentVocabulary> allCourseWords, Map<UUID, List<String>> alternatives) {
        List<DynamicExerciseDTO> dynamicExercises = new ArrayList<>();
        var formats = new ArrayList<>(List.of(Format.values()));
        Collections.shuffle(formats);
        for (int i = 0; i < dueWords.size(); i++) {
            var item = dueWords.get(i);
            var format = formats.get(i % formats.size());
            if (format == Format.FROM_HUNGARIAN) {
                dynamicExercises.add(reverseTranslation(user, item, displayMeaning(item, alternatives)));
            } else if (format == Format.CHOOSE_TARGET) {
                dynamicExercises.add(reverseChoice(user, item, allCourseWords, alternatives));
            } else if (format == Format.CHOOSE_HUNGARIAN) {

                var accepted = allMeanings(item, alternatives).stream().map(AdminDictionaryStore::normalized)
                        .collect(Collectors.toSet());
                List<String> wrongOptions = allCourseWords.stream()
                        .filter(w -> !w.getWord().equalsIgnoreCase(item.getWord()))
                        .map(w -> displayMeaning(w, alternatives))
                        .filter(translation -> !translation.isBlank() &&
                                !accepted.contains(AdminDictionaryStore.normalized(translation)))
                        .collect(Collectors.toMap(AdminDictionaryStore::normalized, value -> value,
                                (first, second) -> first))
                        .values().stream()
                        .collect(Collectors.toList());
                Collections.shuffle(wrongOptions);
                if (wrongOptions.size() < 3) {
                    dynamicExercises.add(translation(user, item));
                    continue;
                }
                String selected = displayMeaning(item, alternatives);
                List<String> options = new ArrayList<>();
                options.add(selected);
                options.addAll(wrongOptions.subList(0, 3));
                Collections.shuffle(options);

                dynamicExercises.add(DynamicExerciseDTO.builder()
                        .exerciseId(UUID.randomUUID())
                        .type("MULTIPLE_CHOICE")
                        .question("Mi a jelentése ennek a szónak: " + item.getWord() + "?")
                        .questionLang("hu").answerLang("hu")
                        .questionParts(
                                List.of(new DynamicExerciseDTO.LanguagePart("Mi a jelentése ennek a szónak: ", "hu"),
                                        new DynamicExerciseDTO.LanguagePart(item.getWord(),
                                                user.getActiveCourse().getLanguageCode()),
                                        new DynamicExerciseDTO.LanguagePart("?", "hu")))
                        .targetWord(item.getWord())
                        .correctAnswer(selected)
                        .options(options)
                        .build());

            } else if (format == Format.WORD_BANK) {
                var words = WORD_SEPARATOR.splitAsStream(item.getWord()).filter(word -> !word.isEmpty()).toList();
                if (words.size() < 2) {
                    dynamicExercises.add(translation(user, item));
                    continue;
                }
                List<String> shuffledWords = new ArrayList<>(words);
                Collections.shuffle(shuffledWords);

                String selected = displayMeaning(item, alternatives);
                boolean ambiguous = allCourseWords.stream()
                        .filter(w -> !w.getVocabularyId().equals(item.getVocabularyId()))
                        .anyMatch(w -> allMeanings(w, alternatives).stream().anyMatch(value -> equal(value, selected)));
                if (ambiguous) {
                    dynamicExercises.add(translation(user, item));
                    continue;
                }
                dynamicExercises.add(DynamicExerciseDTO.builder()
                        .exerciseId(UUID.randomUUID())
                        .type("WORD_BANK")
                        .question("Rakd sorba a kifejezés szavait: " + selected)
                        .questionLang("hu").answerLang(user.getActiveCourse().getLanguageCode())
                        .targetWord(item.getWord())
                        .correctAnswer(String.join(" ", words))
                        .options(shuffledWords)
                        .build());

            } else {
                dynamicExercises.add(translation(user, item));
            }
        }

        return dynamicExercises;
    }

    private DynamicExerciseDTO reverseTranslation(User user, StudentVocabulary item, String meaning) {
        // Use the entire active course vocabulary for ambiguity, independently of the distractor sample.
        boolean ambiguous = Boolean.TRUE.equals(jdbc.queryForObject("""
                        select exists (
                            select 1 from student_vocabulary v
                            left join dictionary_translations d on d.translation_id = v.shared_translation_id and not v.personal_meaning
                            where v.user_id = ? and v.course_id = ? and v.vocabulary_id <> ?
                              and not coalesce(d.invalidated, false)
                              and (lower(normalize(btrim(v.translation))) = lower(normalize(btrim(?)))
                                   or exists (
                                       select 1 from jsonb_array_elements_text(
                                           case when v.personal_meaning then v.personal_accepted_meanings else d.accepted_meanings end
                                       ) as meaning(value)
                                       where lower(normalize(btrim(meaning.value))) = lower(normalize(btrim(?)))
                                   ))
                        )
                        """, Boolean.class, user.getUserId(), user.getActiveCourse().getCourseId(),
                item.getVocabularyId(),
                meaning, meaning));
        if (ambiguous) return translation(user, item);
        return reversePrompt(user, item, "TRANSLATION", "Fordítsd le a célnyelvre: ", meaning).build();
    }

    private DynamicExerciseDTO reverseChoice(User user, StudentVocabulary item, List<StudentVocabulary> pool,
            Map<UUID, List<String>> alternatives) {
        String meaning = displayMeaning(item, alternatives);
        var wrongOptions = pool.stream()
                .filter(card -> !equal(card.getWord(), item.getWord()))
                .filter(card -> allMeanings(card, alternatives).stream().noneMatch(value -> equal(value, meaning)))
                .map(StudentVocabulary::getWord)
                .filter(word -> !word.isBlank())
                .collect(Collectors.toMap(AdminDictionaryStore::normalized, word -> word, (first, second) -> first));
        if (wrongOptions.size() < 3) return reverseTranslation(user, item, meaning);

        var options = new ArrayList<>(wrongOptions.values());
        Collections.shuffle(options);
        var selected = new ArrayList<>(options.subList(0, 3));
        selected.add(item.getWord());
        Collections.shuffle(selected);
        return reversePrompt(user, item, "MULTIPLE_CHOICE", "Válaszd ki a célnyelvi megfelelőt: ", meaning)
                .options(selected).build();
    }

    private DynamicExerciseDTO.DynamicExerciseDTOBuilder reversePrompt(User user, StudentVocabulary item, String type,
            String instruction, String meaning) {
        return DynamicExerciseDTO.builder().exerciseId(UUID.randomUUID()).type(type)
                .question(instruction + meaning).questionLang("hu")
                .answerLang(user.getActiveCourse().getLanguageCode())
                .targetWord(item.getWord()).correctAnswer(item.getWord());
    }

    private DynamicExerciseDTO translation(User user, StudentVocabulary item) {
        return DynamicExerciseDTO.builder().exerciseId(UUID.randomUUID()).type("TRANSLATION")
                .question("Fordítsd le magyarra: " + item.getWord()).questionLang("hu").answerLang("hu")
                .questionParts(List.of(new DynamicExerciseDTO.LanguagePart("Fordítsd le magyarra: ", "hu"),
                        new DynamicExerciseDTO.LanguagePart(item.getWord(), user.getActiveCourse().getLanguageCode())))
                .targetWord(item.getWord()).correctAnswer(item.getTranslation())
                .hint(item.getWord() + " = " + item.getTranslation()).build();
    }
}
