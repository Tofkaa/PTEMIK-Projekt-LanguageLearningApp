package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.ExerciseSubmission;
import com.languageapp.backend.dto.request.LessonSubmitRequest;
import com.languageapp.backend.dto.response.ExerciseCheckResponse;
import com.languageapp.backend.dto.response.LessonSubmitResponse;
import com.languageapp.backend.dto.response.MistakeDTO;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.exception.ForbiddenException;
import com.languageapp.backend.exception.ResourceNotFoundException;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.validation.AnswerLimits;
import com.languageapp.backend.validation.WordMatching;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;
import java.time.Clock;

/**
 * Service responsible for evaluating user submissions for lessons.
 * <p>
 * Handles answer verification, score calculation, experience points (XP) distribution,
 * and updates to the user's progress and historical results.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EvaluationService {
    private final Clock clock;

    private static final int PASSING_SCORE_THRESHOLD = 60;
    private static final int XP_PER_CORRECT_ANSWER = 10;

    private final UserRepository userRepository;
    private final LessonRepository lessonRepository;
    private final ResultRepository resultRepository;
    private final ProgressRepository progressRepository;
    private final UserDifficultyCalculator userDifficultyCalculator;
    private final ExerciseRepository exerciseRepository;
    private final AchievementRepository achievementRepository;
    private final AchievementService achievementService;
    private final ChallengeRepository challengeRepository;
    private final ChallengeService challengeService;
    private final AssignmentSessionRepository sessionRepository;
    private final StreakService streakService;
    private final LessonAttemptRepository attemptRepository;
    private final MasteryService masteryService;
    private final LearningRewards learningRewards;

    /**
     * Orchestrates the entire submission process for a completed lesson.
     * Validates security, calculates scores and XP, updates the Daily Streak, and saves the final result.
     *
     * @param userId      The ID of the user submitting the lesson.
     * @param lessonId    The ID of the lesson being submitted.
     * @param challengeId Optional challenge ID.
     * @param request     The payload containing the answers and a legacy, ignored client duration.
     * @return LessonSubmitResponse containing the evaluation results for the frontend.
     */
    @Transactional
    public LessonSubmitResponse evaluateLesson(UUID userId, UUID lessonId, UUID challengeId,
            LessonSubmitRequest request) {
        AnswerLimits.requireSubmissions(request.getAnswers(), AnswerLimits.MAX_LESSON_SUBMISSIONS);
        java.time.Instant receivedAt = clock.instant();
        log.debug("lesson.evaluation.started");

        User user = userRepository.findForLearningUpdate(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        if (request.getAttemptId() == null) throw new ForbiddenException("Start a lesson attempt before submitting");
        LessonAttempt attempt = attemptRepository.findForSubmission(request.getAttemptId(), userId)
                .orElseThrow(() -> new ForbiddenException("A leckepróba nem érhető el."));
        if (!attempt.getUser().getUserId().equals(userId) || !attempt.getLesson().getLessonId().equals(lessonId)
                || !Objects.equals(attempt.getChallengeId(), challengeId))
            throw new ForbiddenException("This attempt belongs to another user, lesson or challenge");
        if (attempt.getSubmissionResult() != null) return attempt.getSubmissionResult();

        Lesson lesson = lessonRepository.findById(lessonId)
                .orElseThrow(() -> new ResourceNotFoundException("Lesson not found"));

        Challenge challenge = null;
        String currentAttemptDifficulty;

        // --- SECURE CHALLENGE BYPASS LOGIC & DIFFICULTY DETERMINATION ---
        if (challengeId != null) {
            if (!user.isVerified()) throw new ForbiddenException("Kihíváshoz megerősített e-mail cím szükséges.");
            // Read current state under the same row lock used by expiry before caching it in this transaction.
            challenge = challengeRepository.findLockedById(challengeId)
                    .orElseThrow(
                            () -> new ForbiddenException("Security error: The specified challenge does not exist!"));

            ConnectionChecks.requireVerified(user);
            if (resultRepository.existsByChallengeChallengeIdAndUserUserId(challengeId, userId))
                throw new com.languageapp.backend.exception.ConflictException(
                        "Ehhez a kihíváshoz már van korábbi eredményed. Az ismételt eredmény nem írható felül.");
            ChallengeRules.requireTurn(challenge, userId, lessonId, clock.instant());
            var canonical = ChallengeRules.allocation(attemptRepository, challengeId, userId)
                    .orElseThrow(() -> new ForbiddenException("Nincs kiosztott kihíváspróba."));
            if (!canonical.getAttemptId().equals(attempt.getAttemptId()) ||
                    !Objects.equals(attempt.getDifficulty(), challenge.getTargetDifficulty()))
                throw new ForbiddenException("Nem a kihívás rögzített próbáját adtad be.");

            log.info("challenge.difficulty.bound");
            currentAttemptDifficulty = attempt.getDifficulty();
        } else {
            // Standard gameplay: Use current adaptive difficulty
            currentAttemptDifficulty = attempt.getDifficulty();
        }

        // Fetch progress specifically mapped to the current difficulty level
        var existingProgressOpt = progressRepository.findByUserUserIdAndLessonLessonIdAndCompletedDifficulty(userId,
                lessonId, currentAttemptDifficulty);

        // Filter the exercises that were actually evaluated in this session
        List<Exercise> activeExercises = attempt.getExerciseSnapshot().stream()
                .map(LessonAttempt.AllocatedExercise::asExercise).toList();

        if (activeExercises.size() != attempt.getExerciseIds().size())
            throw new com.languageapp.backend.exception.ConflictException(
                    "A feladatsor megváltozott. Indítsd újra a leckét.");
        Set<UUID> submittedIds = new HashSet<>();
        Set<UUID> retriedIds = new HashSet<>();
        for (ExerciseSubmission answer : request.getAnswers()) {
            if (!attempt.getExerciseIds().contains(answer.getExerciseId()))
                throw new ForbiddenException("Answer outside the allocated lesson");
            if (!answer.isRetry() && !submittedIds.add(answer.getExerciseId()))
                throw new ForbiddenException("Duplicate initial answer");
            if (answer.isRetry() && !retriedIds.add(answer.getExerciseId()))
                throw new ForbiddenException("Duplicate retry answer");
        }
        if (submittedIds.size() != activeExercises.size()) throw new ForbiddenException("Missing allocated answers");
        Map<UUID, ExerciseSubmission> initialAnswers = request.getAnswers().stream()
                .filter(answer -> !answer.isRetry())
                .collect(Collectors.toMap(ExerciseSubmission::getExerciseId, answer -> answer));
        for (var exercise : attempt.getExerciseSnapshot()) {
            if (!WordMatching.TYPE.equals(exercise.type())) continue;
            if (retriedIds.contains(exercise.exerciseId())) throw WordMatching.invalid();
            if (challengeId == null) {
                var status = WordMatching.status(WordMatching.key(exercise.correctAnswer()),
                        exercise.matchingProgress());
                if (!status.finished() || !WordMatching.encode(status.progress().pairs())
                        .equals(initialAnswers.get(exercise.exerciseId()).getAnswer())) throw WordMatching.invalid();
            }
        }

        int totalQuestions = activeExercises.size();
        List<MistakeDTO> mistakes = new ArrayList<>();

        // Calculate the score and dynamic XP (accounting for retries)
        EvaluationDetails details = calculateEvaluationDetails(activeExercises, request, mistakes);
        int correctAnswersCount = details.getCorrectCount();
        int potentialXp = details.getPotentialXp();

        int score = totalQuestions == 0 ? 0 : (int) Math.round(((double) correctAnswersCount / totalQuestions) * 100);
        boolean passed = score >= PASSING_SCORE_THRESHOLD;

        // Utilize the previously fetched Progress, or initialize a new one if this is the first attempt
        Progress progress = existingProgressOpt.orElseGet(() -> {
            Progress newProgress = new Progress();
            newProgress.setUser(user);
            newProgress.setLesson(lesson);
            newProgress.setCompletedDifficulty(currentAttemptDifficulty); // NEW: Track difficulty level in progress
            newProgress.setHighestScore(0);
            newProgress.setIsCompleted(false);
            return newProgress;
        });

        int xpEarned = 0;

        // --- 1. XP ALLOCATION LOGIC ---
        // Only award XP if the user passed and hadn't already completed this lesson (at this difficulty) in the past
        boolean firstLevelPass = passed && !progress.getIsCompleted();
        if (firstLevelPass) {
            xpEarned = potentialXp;
            user.setXp(user.getXp() + xpEarned);
            log.info("lesson.xp.awarded");
        } else if (passed && progress.getIsCompleted()) {
            log.debug("lesson.xp.unchanged");
        }

        // --- 2. GAMIFICATION: DAILY STREAK ENGINE ---
        var streakAwardedDay = passed ? streakService.updateActivity(user, receivedAt) : null;

        // --- 3. DYNAMIC DIFFICULTY EVALUATION ---
        String oldDifficulty = currentAttemptDifficulty;
        String newDifficulty = currentAttemptDifficulty;
        boolean isLevelUp = false;
        boolean isLevelDown = false;


        if (challenge == null && !attempt.isManualPractice()) {
            oldDifficulty = userDifficultyCalculator.determineTargetDifficulty(user,
                    lesson.getTopic().getCourse().getCourseId());
        }


        // The browser clock is only a live display. Persist elapsed time from the server-owned allocation.
        int timeTaken = ChallengeRules.elapsedSeconds(attempt.getStartedAt(), receivedAt);
        Result savedResult = saveResult(user, lesson, timeTaken, correctAnswersCount, totalQuestions, score, challenge,
                currentAttemptDifficulty);
        savedResult.setManualPractice(attempt.isManualPractice());
        updateProgress(progress, score, passed);


        if (challenge == null && !attempt.isManualPractice()) {
            newDifficulty = userDifficultyCalculator.determineTargetDifficulty(user,
                    lesson.getTopic().getCourse().getCourseId());
            isLevelUp = checkLevelUp(oldDifficulty, newDifficulty);
            isLevelDown = checkLevelDown(oldDifficulty, newDifficulty);
        }

        // --- THE EVALUATION ENGINE TRIGGER ---
        if (challengeId != null) {
            challengeService.processChallengeResult(challengeId, userId, score, timeTaken);
        }

        String feedback = passed ? "Gratulálunk, sikeresen teljesítetted a leckét!" : "Gyakorolj tovább, menni fog!";
        var newAchievements = achievementService.checkAndAwardAchievements(user, score);

        var userProgress = progressRepository.findByUserUserId(userId);
        var rewardCredits = passed && challengeId == null
                ? learningRewards.lesson(user, lesson, userProgress, receivedAt)
                : List.<com.languageapp.backend.dto.response.RewardCredit>of();
        var courseLessons = lessonRepository.findByTopic_Course_CourseId(lesson.getTopic().getCourse().getCourseId());
        boolean lessonMastered = masteryService.isMastered(lesson, userProgress);
        // A replay or a level retired since allocation cannot complete the current mastery.
        boolean masteryJustEarned = firstLevelPass && lessonMastered
                && masteryService.availableLevels(lesson).contains(currentAttemptDifficulty);
        LessonSubmitResponse response = LessonSubmitResponse.builder()
                .newAchievements(newAchievements)
                .resultId(savedResult.getResultId())
                .timeTakenSeconds(timeTaken)
                .score(score)
                .correctAnswersCount(correctAnswersCount)
                .totalQuestionsCount(totalQuestions)
                .xpEarned(xpEarned)
                .rewardCredits(rewardCredits)
                .passed(passed)
                .feedback(feedback)
                .mistakes(mistakes)
                .newStreak(user.getStreak() != null ? user.getStreak() : 0)
                .streakAwardedDay(streakAwardedDay == null ? null : streakAwardedDay.toString())
                .newDifficulty(newDifficulty)
                .isLevelUp(isLevelUp)
                .isLevelDown(isLevelDown)
                .manualPractice(attempt.isManualPractice())
                .lessonMastered(lessonMastered)
                .masteryJustEarned(masteryJustEarned)
                .topicMastered(
                        masteryService.isTopicMastered(lesson.getTopic().getTopicId(), courseLessons, userProgress))
                .build();
        attempt.setSubmissionResult(response);
        attemptRepository.save(attempt);
        return response;
    }

    // --- CORE EVALUATION LOGIC ---

    /**
     * Evaluates submitted answers against the expected correct answers.
     * Applies business rules for XP distribution: Full XP for first-try correct answers,
     * and half XP for successfully retried answers.
     *
     * @param exercises The list of exercises in the lesson.
     * @param request   The user's submission payload.
     * @param mistakes  A list to be populated with the user's initial mistakes for the summary screen.
     * @return EvaluationDetails containing the correct answer count and the dynamically calculated XP.
     */
    public EvaluationDetails calculateEvaluationDetails(List<Exercise> exercises, LessonSubmitRequest request,
            List<MistakeDTO> mistakes) {
        AnswerLimits.requireSubmissions(request.getAnswers(), AnswerLimits.MAX_LESSON_SUBMISSIONS);
        int correctCount = 0;
        int potentialXp = 0;

        // Group submissions by exercise ID to handle potential multiple attempts (initial + retry)
        Map<UUID, List<ExerciseSubmission>> subsByExercise = request.getAnswers().stream()
                .collect(Collectors.groupingBy(ExerciseSubmission::getExerciseId));

        for (Exercise exercise : exercises) {
            if (WordMatching.TYPE.equals(exercise.getType())) {
                var key = WordMatching.key(exercise.getCorrectAnswer());
                var submissions = subsByExercise.getOrDefault(exercise.getExerciseId(), List.of());
                String answer = submissions.isEmpty() ? "" : (String) submissions.getFirst().getAnswer();
                if (WordMatching.correct(answer, key)) {
                    correctCount++;
                    potentialXp += XP_PER_CORRECT_ANSWER;
                } else {
                    mistakes.add(new MistakeDTO(exercise.getExerciseId(), WordMatching.QUESTION,
                            WordMatching.describe(exercise.getContent().get("matching"), answer),
                            WordMatching.describe(exercise.getContent().get("matching"), WordMatching.encode(key))));
                }
                continue;
            }
            String rawExpected = expectedAnswer(exercise);
            List<ExerciseSubmission> subs = subsByExercise.getOrDefault(exercise.getExerciseId(), List.of());
            ExerciseSubmission first = subs.stream().filter(s -> !s.isRetry()).findFirst().orElse(null);
            ExerciseSubmission retry = subs.stream().filter(ExerciseSubmission::isRetry).findFirst().orElse(null);
            String firstAnswer = first == null ? "" : (String) first.getAnswer();
            if (matchesAnswer(exercise, rawExpected, firstAnswer)) {
                correctCount++;
                potentialXp += XP_PER_CORRECT_ANSWER;
            } else {
                String question = exercise.getContent() != null && exercise.getContent().containsKey("question")
                        ? String.valueOf(exercise.getContent().get("question")) : "Unknown question";
                var mistake = new MistakeDTO(exercise.getExerciseId(), question, firstAnswer, rawExpected);
                if (exercise.getAudioUrl() != null)
                    mistake.setExercise(com.languageapp.backend.dto.response.ExerciseSnapshot.from(exercise));
                mistakes.add(mistake);
                if (retry != null && matchesAnswer(exercise, rawExpected, (String) retry.getAnswer())) {
                    correctCount++;
                    potentialXp += XP_PER_CORRECT_ANSWER / 2;
                }
            }
        }
        return new EvaluationDetails(correctCount, potentialXp);
    }

    private boolean matchesAnswer(Exercise exercise, String expected, String submitted) {
        if ("IMAGE_SELECT".equals(exercise.getType())) return expected.equals(submitted);
        String normalized = normalizeText(submitted);
        if (normalizeText(expected).equals(normalized)) return true;
        if (!"TRANSLATION".equals(exercise.getType())) return false;
        if (exercise.getCorrectAnswer().get("acceptedAnswers") instanceof List<?> alternatives)
            return alternatives.stream()
                    .anyMatch(value -> value instanceof String text && normalizeText(text).equals(normalized));
        return false;
    }

    @lombok.Data
    @lombok.AllArgsConstructor
    public static class EvaluationDetails {
        private int correctCount;
        private int potentialXp;
    }

    private Result saveResult(User user, Lesson lesson, int timeTaken,
            int correctCount, int totalCount, int score, Challenge challenge, String difficulty) {
        Result result = new Result();
        result.setUser(user);
        result.setLesson(lesson);
        result.setDifficulty(difficulty);
        result.setScore(score);
        result.setTimeTaken(timeTaken);
        result.setSubmittedAt(clock.instant());
        result.setCorrectAnswersCount(correctCount);
        result.setTotalQuestionsCount(totalCount);
        result.setIsTestResult(false);
        result.setIsChallengeResult(challenge != null);
        result.setChallenge(challenge);

        return resultRepository.save(result);
    }

    private int getDifficultyRank(String difficulty) {
        if (difficulty == null) return 0;
        return switch (difficulty) {
            case "EASY" -> 1;
            case "MEDIUM" -> 2;
            case "HARD" -> 3;
            default -> 0;
        };
    }

    private boolean checkLevelUp(String oldDifficulty, String newDifficulty) {
        int oldRank = getDifficultyRank(oldDifficulty);
        int newRank = getDifficultyRank(newDifficulty);
        return oldRank != 0 && newRank > oldRank;
    }

    private boolean checkLevelDown(String oldDifficulty, String newDifficulty) {
        int oldRank = getDifficultyRank(oldDifficulty);
        int newRank = getDifficultyRank(newDifficulty);
        return oldRank != 0 && newRank < oldRank;
    }

    private void updateProgress(Progress progress, int score, boolean passed) {
        progress.setLastAttemptAt(clock.instant());

        if (score > progress.getHighestScore()) {
            progress.setHighestScore(score);
        }

        if (passed && !progress.getIsCompleted()) {
            progress.setIsCompleted(true);
            progress.setCompletedAt(clock.instant());
        }

        progressRepository.save(progress);
    }

    private String normalizeText(String input) {
        return com.languageapp.backend.validation.AnswerText.normalize(input);
    }

    @Transactional(readOnly = true)
    public ExerciseCheckResponse checkSingleExercise(UUID exerciseId, String userAnswer) {
        AnswerLimits.requireText(userAnswer);
        Exercise exercise = exerciseRepository.findById(exerciseId)
                .orElseThrow(() -> new ResourceNotFoundException("Exercise not found"));
        if (WordMatching.TYPE.equals(exercise.getType()))
            throw new ForbiddenException("Ehhez a feladathoz ez az ellenőrzés nem érhető el.");
        return checkExerciseAnswer(exercise, userAnswer);
    }

    @Transactional
    public ExerciseCheckResponse checkAttemptExercise(UUID lessonId, UUID attemptId, UUID exerciseId, String email,
            String answer) {
        AnswerLimits.requireText(answer);
        LessonAttempt attempt = attemptRepository.findById(attemptId)
                .orElseThrow(() -> new ResourceNotFoundException("Lesson attempt not found"));
        if (!attempt.getUser().getEmail().equals(email) || !attempt.getLesson().getLessonId().equals(lessonId))
            throw new ForbiddenException("This attempt belongs to another user or lesson");
        if (attempt.getChallengeId() != null) {
            ConnectionChecks.requireVerified(attempt.getUser());
            Challenge challenge = challengeRepository.findLockedById(attempt.getChallengeId())
                    .orElseThrow(() -> new ResourceNotFoundException("Kihívás nem található."));
            ChallengeRules.requireTurn(challenge, attempt.getUser().getUserId(), lessonId, clock.instant());
            if (attempt.getSubmissionResult() != null)
                throw new com.languageapp.backend.exception.ConflictException("A kihívás eredményét már beadtad.");
        }
        Exercise exercise = attempt.getExerciseSnapshot().stream().filter(e -> e.exerciseId().equals(exerciseId))
                .findFirst().orElseThrow(() -> new ForbiddenException("Exercise outside the allocated lesson"))
                .asExercise();
        if (WordMatching.TYPE.equals(exercise.getType()))
            throw new ForbiddenException("Ehhez a feladathoz ez az ellenőrzés nem érhető el.");
        return checkExerciseAnswer(exercise, answer);
    }

    @Transactional
    public WordMatching.Status moveLessonPair(UUID lessonId, UUID attemptId, UUID exerciseId, String email,
            WordMatching.Move move) {
        var attempt = attemptRepository.findForMatching(attemptId, email)
                .orElseThrow(() -> new ForbiddenException("A leckepróba nem érhető el."));
        if (!attempt.getUser().getEmail().equals(email) || !attempt.getLesson().getLessonId().equals(lessonId)
                || attempt.getChallengeId() != null || attempt.getSubmissionResult() != null)
            throw new ForbiddenException("A páronkénti visszajelzés nem érhető el ehhez a próbálkozáshoz.");
        var snapshot = new ArrayList<>(attempt.getExerciseSnapshot());
        for (int index = 0; index < snapshot.size(); index++) {
            var exercise = snapshot.get(index);
            if (!exercise.exerciseId().equals(exerciseId) || !WordMatching.TYPE.equals(exercise.type())) continue;
            var status = WordMatching.move(WordMatching.key(exercise.correctAnswer()), exercise.matchingProgress(),
                    move);
            if (!status.progress().equals(exercise.matchingProgress())) {
                snapshot.set(index, exercise.withMatchingProgress(status.progress()));
                attempt.setExerciseSnapshot(snapshot);
            }
            return status;
        }
        throw WordMatching.invalid();
    }

    ExerciseCheckResponse checkExerciseAnswer(Exercise exercise, String userAnswer) {
        if (WordMatching.TYPE.equals(exercise.getType())) {
            boolean correct = WordMatching.correct(userAnswer, WordMatching.key(exercise.getCorrectAnswer()));
            return ExerciseCheckResponse.builder().isCorrect(correct)
                    .feedbackMessage(correct ? "Minden pár helyes!" : "A párosítás hibás.").build();
        }

        String rawExpected = expectedAnswer(exercise);
        String normExpected = normalizeText(rawExpected);
        String normUser = normalizeText(userAnswer);

        if ("IMAGE_SELECT".equals(exercise.getType())) {
            boolean correct = rawExpected.equals(userAnswer);
            return ExerciseCheckResponse.builder().isCorrect(correct).isAlmostCorrect(false)
                    .feedbackMessage(correct ? "Helyes válasz!" : "Helytelen válasz. Folytasd a gyakorlást!").build();
        }

        if (matchesAnswer(exercise, rawExpected, userAnswer)) {
            return ExerciseCheckResponse.builder()
                    .isCorrect(true).isAlmostCorrect(false)
                    .feedbackMessage("Helyes válasz!").audioTranscript(audioTranscript(exercise)).build();
        }

        boolean isAlmostCorrect = false;
        String feedbackMsg = "Helytelen válasz. Folytasd a gyakorlást!";

        if ("WORD_BANK".equals(exercise.getType())) {
            List<String> expectedWords = List.of(normExpected.split(" "));
            List<String> userWords = List.of(normUser.split(" "));

            if (expectedWords.size() == userWords.size() && new HashSet<>(expectedWords).containsAll(userWords)) {
                int misplaced = 0;
                for (int i = 0; i < expectedWords.size(); i++) {
                    if (!expectedWords.get(i).equals(userWords.get(i))) misplaced++;
                }
                if (misplaced > 0 && misplaced <= 2) {
                    isAlmostCorrect = true;
                    feedbackMsg = "Majdnem jó! Ellenőrizd a szavak sorrendjét!";
                }
            }
        } else {
            boolean nearExpected = normExpected.length() > 4 && TypoTolerance.withinTwoEdits(normExpected, normUser);
            if ("TRANSLATION".equals(exercise.getType())
                    && exercise.getCorrectAnswer().get("acceptedAnswers") instanceof List<?> alternatives)
                nearExpected |= alternatives.stream().anyMatch(value -> value instanceof String text
                        && normalizeText(text).length() > 4 &&
                        TypoTolerance.withinTwoEdits(normalizeText(text), normUser));
            if (nearExpected) {
                isAlmostCorrect = true;
                feedbackMsg = "Majdnem jó! Ellenőrizd az elgépelést!";
            }
        }

        return ExerciseCheckResponse.builder()
                .isCorrect(false)
                .isAlmostCorrect(isAlmostCorrect)
                .feedbackMessage(feedbackMsg)
                .audioTranscript(isAlmostCorrect ? null : audioTranscript(exercise))
                .build();
    }

    private String audioTranscript(Exercise exercise) {
        return exercise.getAudioUrl() != null && exercise.getContent() != null &&
                exercise.getContent().get("audioTranscript") instanceof String text ? text : null;
    }

    private void requireExpectedAnswer(String answer) {
        if (answer.length() > AnswerLimits.MAX_CHARACTERS)
            throw new com.languageapp.backend.exception.ConflictException(
                    "A feladat megoldása túl hosszú az értékeléshez. Jelezd az oktatónak.");
    }

    private String expectedAnswer(Exercise exercise) {
        Object value = exercise.getCorrectAnswer() == null ? null : exercise.getCorrectAnswer().get("answer");
        if (!(value instanceof String text))
            throw new com.languageapp.backend.exception.ConflictException(
                    "A feladat mintamegoldása hiányzik vagy érvénytelen. Jelezd az oktatónak.");
        requireExpectedAnswer(text);
        if (normalizeText(text).isEmpty())
            throw new com.languageapp.backend.exception.ConflictException(
                    "A feladat mintamegoldása hiányzik vagy érvénytelen. Jelezd az oktatónak.");
        return text;
    }
}
