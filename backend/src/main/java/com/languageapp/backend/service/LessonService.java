package com.languageapp.backend.service;

import com.languageapp.backend.validation.AnswerLimits;
import com.languageapp.backend.validation.AnswerText;
import com.languageapp.backend.validation.WordMatching;

import com.languageapp.backend.dto.response.ExerciseResponse;
import com.languageapp.backend.dto.response.LessonResponse;
import com.languageapp.backend.dto.response.LessonStartResponse;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.exception.ForbiddenException;
import com.languageapp.backend.exception.ResourceNotFoundException;
import com.languageapp.backend.exception.ConflictException;
import com.languageapp.backend.repository.LessonAttemptRepository;

import java.time.Clock;

import com.languageapp.backend.repository.ChallengeRepository;
import com.languageapp.backend.repository.CourseRepository;
import com.languageapp.backend.repository.LessonRepository;
import com.languageapp.backend.repository.UserRepository;
import com.languageapp.backend.repository.ProgressRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

import org.springframework.beans.factory.annotation.Value;

import java.text.Collator;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Locale;
import java.util.UUID;

/**
 * Service responsible for managing and retrieving educational content.
 * <p>
 * Ensures that sensitive data (like correct answers) is stripped by mapping
 * entities to safe Data Transfer Objects (DTOs) before returning them to the controller.
 * Implements the dynamic difficulty engine by filtering exercises based on the user's level.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LessonService {
    private final CourseAccess courseAccess;

    @Value("${app.security.exercise-salt}")
    private String exerciseSalt;

    private final LessonRepository lessonRepository;
    private final UserRepository userRepository;
    private final UserDifficultyCalculator userDifficultyCalculator;
    private final ProgressRepository progressRepository;
    private final ChallengeRepository challengeRepository;
    private final CourseRepository courseRepository;
    private final MasteryService masteryService;
    private final LessonAttemptRepository attemptRepository;
    private final com.languageapp.backend.repository.ResultRepository challengeResults;
    private final Clock clock;

    @Transactional(readOnly = true)
    public List<LessonResponse> getAllLessonsForUser(String userEmail) {
        return getAllLessonsForUser(userEmail, null);
    }

    @Transactional(readOnly = true)
    public List<LessonResponse> getAllLessonsForUser(String userEmail, UUID courseId) {
        log.debug("lesson.overview.requested");

        User user = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Authenticated user not found"));

        courseAccess.requireLearning(user.getUserId(),
                courseId == null ? user.getActiveCourse().getCourseId() : courseId);
        String currentDifficulty = courseId == null ? userDifficultyCalculator.determineTargetDifficulty(user) :
                userDifficultyCalculator.determineTargetDifficulty(user, courseId);
        MasteryService.CourseSnapshot mastery = courseId == null ? masteryService.getCourseSnapshot(user) :
                masteryService.getCourseSnapshot(user, courseId);

        // 3. Magyar nyelvű ABC rendező (hogy az Ételek ne kerüljön a végére)
        Collator huCollator = Collator.getInstance(new Locale("hu", "HU"));

        List<LessonRepository.CourseLesson> courseLessons = mastery.lessons().stream()
                .sorted((l1, l2) -> {
                    // Témakörök betűrendben (pl. Alapvető -> Családtagok -> Ételek -> Utazás)
                    int topicCompare = huCollator.compare(l1.getTopicName(), l2.getTopicName());
                    if (topicCompare != 0) return topicCompare;

                    // Témakörön belül az új orderIndex alapján
                    int idx1 = l1.getOrderIndex() != null ? l1.getOrderIndex() : 999;
                    int idx2 = l2.getOrderIndex() != null ? l2.getOrderIndex() : 999;
                    return Integer.compare(idx1, idx2);
                })
                .toList();

        return courseLessons.stream()
                .map(lesson -> {
                    MasteryService.LessonMastery state = mastery.byLesson().get(lesson.getLessonId());
                    LessonResponse response = new LessonResponse(
                            lesson.getLessonId(),
                            lesson.getTopicName(),
                            lesson.getTitle(),
                            lesson.getOrderIndex(),
                            lesson.getLanguage(),
                            lesson.getDescription(),
                            state.completed(),
                            state.completedDifficulty(),
                            currentDifficulty // Ezt látja a Dashboard a kártyákon
                    );
                    response.setAvailableDifficulties(state.availableLevels());
                    response.setCompletedDifficulties(state.completedLevels());
                    response.setMastered(state.mastered());
                    response.setTopicMastered(mastery.masteredTopics().contains(lesson.getTopicId()));
                    return response;
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ExerciseResponse> getExercisesByLessonId(UUID lessonId, String userEmail, UUID challengeId) {
        log.debug("lesson.exercises.loading");

        User user = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Authenticated user not found"));

        Lesson lesson = lessonRepository.findById(lessonId)
                .orElseThrow(() -> new ResourceNotFoundException("No lesson found with this ID!"));

        courseAccess.requireLearning(user.getUserId(), lesson.getTopic().getCourse().getCourseId());
        if (!lesson.isActive() || !lesson.getTopic().isActive()) {
            throw new ForbiddenException("This lesson is currently unavailable.");
        }

        if (challengeId != null) {
            throw new ConflictException("A kihívás feladatait a kihívás indításával nyisd meg.");
        }

        if (Role.TEACHER.equals(user.getRole()) || Role.ADMIN.equals(user.getRole())) {
            return lesson.getExercises().stream()
                    .filter(Exercise::isActive)
                    .map(this::mapToExerciseResponse)
                    .toList();
        }


        final String finalTargetDifficulty = userDifficultyCalculator.determineTargetDifficulty(user);

        return lesson.getExercises().stream()
                .filter(Exercise::isActive)
                .filter(exercise -> finalTargetDifficulty.equalsIgnoreCase(exercise.getDifficulty()))
                .map(this::mapToExerciseResponse)
                .toList();
    }

    @Transactional
    public LessonStartResponse startAttempt(
            UUID lessonId, String email, UUID challengeId, String requestedDifficulty) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        Lesson lesson = lessonRepository.findById(lessonId)
                .orElseThrow(() -> new ResourceNotFoundException("Lesson not found"));
        if (!lesson.isActive() || !lesson.getTopic().isActive()) throw new ForbiddenException("Lesson unavailable");
        courseAccess.requireLearning(user.getUserId(), lesson.getTopic().getCourse().getCourseId(), true);
        boolean manual = requestedDifficulty != null;
        if (manual && challengeId != null) throw new ForbiddenException("Challenge difficulty cannot be overridden");
        String difficulty;
        List<ExerciseResponse> exercises;
        if (challengeId != null) {
            ConnectionChecks.requireVerified(user);
            Challenge challenge = challengeRepository.findLockedById(challengeId)
                    .orElseThrow(() -> new ResourceNotFoundException("Kihívás nem található."));
            ChallengeRules.requireTurn(challenge, user.getUserId(), lessonId, clock.instant());
            if (challengeResults.existsByChallengeChallengeIdAndUserUserId(challengeId, user.getUserId()))
                throw new ConflictException("A kihívásban már van eredményed. Új próba nem indítható.");
            var existing = ChallengeRules.allocation(attemptRepository, challengeId, user.getUserId());
            if (existing.isPresent()) {
                if (existing.get().getSubmissionResult() != null)
                    throw new ConflictException("A kihívás eredményét már beadtad.");
                return challengeStartResponse(existing.get(), lesson);
            }
            LessonAttempt allocation = new LessonAttempt();
            allocation.setUser(user);
            allocation.setLesson(lesson);
            allocation.setChallengeId(challengeId);
            allocation.setDifficulty(challenge.getTargetDifficulty());
            allocation.setStartedAt(clock.instant());
            if (challenge.getChallenger().getUserId().equals(user.getUserId())) {
                var selected = lesson.getExercises().stream().filter(Exercise::isActive)
                        .filter(e -> challenge.getTargetDifficulty().equalsIgnoreCase(e.getDifficulty()))
                        .sorted(Comparator.comparing(Exercise::getExerciseId)).toList();
                if (selected.isEmpty()) throw new ConflictException("Nincs elérhető feladat a kihívás szintjén.");
                allocation.setExerciseIds(selected.stream().map(Exercise::getExerciseId).toList());
                allocation.setExerciseSnapshot(selected.stream().map(exercise ->
                        LessonAttempt.AllocatedExercise.capture(exercise,
                                lesson.getTopic().getCourse().getLanguageCode())).toList());
            } else {
                var template = ChallengeRules.allocation(attemptRepository, challengeId,
                                challenge.getChallenger().getUserId())
                        .orElseThrow(() -> new ConflictException(
                                "A kihívó rögzített feladatsora hiányzik. Hozzatok létre új kihívást."));
                if (!Objects.equals(template.getDifficulty(), challenge.getTargetDifficulty()) ||
                        template.getExerciseIds().isEmpty())
                    throw new ConflictException("A kihívás feladatsora nem érvényes.");
                allocation.setExerciseIds(List.copyOf(template.getExerciseIds()));
                allocation.setExerciseSnapshot(List.copyOf(template.getExerciseSnapshot()));
            }
            attemptRepository.saveAndFlush(allocation);
            return challengeStartResponse(allocation, lesson);
        } else {
            if (!lesson.getTopic().getCourse().getCourseId().equals(user.getActiveCourse().getCourseId()))
                throw new ForbiddenException("Select this course before starting its lessons");
            difficulty = manual ? requestedDifficulty : userDifficultyCalculator.determineTargetDifficulty(user);
            if (!masteryService.availableLevels(lesson).contains(difficulty))
                throw new ConflictException("Ehhez a leckéhez ezen a szinten nincs elérhető feladat.");
            if (manual && progressRepository.findByUserUserId(user.getUserId()).stream().noneMatch(p ->
                    lessonId.equals(p.getLesson().getLessonId()) && Boolean.TRUE.equals(p.getIsCompleted())))
                throw new ForbiddenException("Complete the lesson before choosing a replay level");
            final String level = difficulty;
            exercises = lesson.getExercises().stream().filter(Exercise::isActive)
                    .filter(e -> level.equalsIgnoreCase(e.getDifficulty())).map(this::mapToExerciseResponse).toList();
        }
        if (exercises.isEmpty()) throw new ConflictException("Nincs elérhető feladat.");
        boolean hasMatching = exercises.stream().anyMatch(exercise -> WordMatching.TYPE.equals(exercise.getType()));
        if (hasMatching) {
            userRepository.findForLearningUpdate(user.getUserId()).orElseThrow();
            var pending = attemptRepository
                    .findFirstByUserUserIdAndLessonLessonIdAndDifficultyAndManualPracticeAndChallengeIdIsNullAndSubmissionResultIsNullOrderByStartedAtDesc(
                            user.getUserId(), lessonId, difficulty, manual);
            if (pending.isPresent() && pending.get().getExerciseSnapshot().stream()
                    .anyMatch(exercise -> WordMatching.TYPE.equals(exercise.type())))
                return matchingStartResponse(pending.get(), lesson);
        }
        LessonAttempt attempt = new LessonAttempt();
        attempt.setUser(user);
        attempt.setLesson(lesson);
        attempt.setChallengeId(challengeId);
        attempt.setDifficulty(difficulty);
        attempt.setManualPractice(manual);
        attempt.setStartedAt(clock.instant());
        attempt.setExerciseIds(exercises.stream().map(ExerciseResponse::getExerciseId).toList());
        attempt.setExerciseSnapshot(lesson.getExercises().stream()
                .filter(e -> attempt.getExerciseIds().contains(e.getExerciseId()))
                .map(exercise -> LessonAttempt.AllocatedExercise.capture(exercise,
                        lesson.getTopic().getCourse().getLanguageCode())).toList());
        attemptRepository.save(attempt);
        if (hasMatching) return matchingStartResponse(attempt, lesson);
        return new LessonStartResponse(attempt.getAttemptId(), difficulty, manual, exercises,
                lesson.getTopic().getCourse().getCourseId(), lesson.getTopic().getCourse().getLanguageCode(),
                attempt.getStartedAt(), clock.instant(), lesson.getTopic().getCourse().isDictionaryEnabled());
    }

    private LessonStartResponse matchingStartResponse(LessonAttempt attempt, Lesson lesson) {
        var matching = new java.util.LinkedHashMap<UUID, WordMatching.Status>();
        var exercises = attempt.getExerciseSnapshot().stream().map(snapshot -> {
            if (WordMatching.TYPE.equals(snapshot.type()))
                matching.put(snapshot.exerciseId(),
                        WordMatching.status(WordMatching.key(snapshot.correctAnswer()), snapshot.matchingProgress()));
            Exercise exercise = snapshot.asExercise();
            exercise.setLesson(lesson);
            return mapToExerciseResponse(exercise);
        }).toList();
        var course = lesson.getTopic().getCourse();
        return new LessonStartResponse(attempt.getAttemptId(), attempt.getDifficulty(), attempt.isManualPractice(),
                exercises,
                course.getCourseId(), course.getLanguageCode(), attempt.getStartedAt(), clock.instant(),
                course.isDictionaryEnabled(), matching);
    }

    private LessonStartResponse challengeStartResponse(LessonAttempt attempt, Lesson lesson) {
        var exercises = attempt.getExerciseSnapshot().stream().map(snapshot -> {
            Exercise exercise = StudentExerciseView.exercises(List.of(snapshot.asExercise()), false).getFirst();
            exercise.setLesson(lesson);
            return mapToExerciseResponse(exercise, false);
        }).toList();
        return new LessonStartResponse(attempt.getAttemptId(), attempt.getDifficulty(), false, exercises,
                lesson.getTopic().getCourse().getCourseId(), lesson.getTopic().getCourse().getLanguageCode(),
                attempt.getStartedAt(), clock.instant(), lesson.getTopic().getCourse().isDictionaryEnabled());
    }

    @Transactional(readOnly = true)
    public List<LessonResponse> getAllLessonsForChallengeDropdown(String userEmail, String requestedCourseCode) {
        return getAllLessonsForChallengeDropdown(userEmail, null, requestedCourseCode);
    }

    @Transactional(readOnly = true)
    public List<LessonResponse> getAllLessonsForChallengeDropdown(String userEmail, UUID requestedCourseId,
            String requestedCourseCode) {
        User user = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Authenticated user not found"));

        UUID targetCourseId;

        if (requestedCourseId != null || requestedCourseCode != null && !requestedCourseCode.isBlank()) {
            Course requestedCourse = CourseSelection.resolve(courseRepository, requestedCourseId, requestedCourseCode);
            targetCourseId = requestedCourse.getCourseId();
        } else {
            targetCourseId = user.getActiveCourse().getCourseId();
        }

        courseAccess.requireLearning(user.getUserId(), targetCourseId);
        return lessonRepository.findByTopic_Course_CourseId(targetCourseId).stream()
                .filter(lesson -> lesson.isActive() && lesson.getTopic().isActive())
                .map(lesson -> new LessonResponse(
                        lesson.getLessonId(),
                        lesson.getTopic().getName(),
                        lesson.getTitle(),
                        lesson.getOrderIndex(),
                        lesson.getLanguage(),
                        lesson.getDescription(),
                        false,
                        null,
                        "DYNAMIC" // A dropdownban nem releváns
                ))
                .toList();
    }

    private ExerciseResponse mapToExerciseResponse(Exercise exercise) {
        return mapToExerciseResponse(exercise, true);
    }

    private ExerciseResponse mapToExerciseResponse(Exercise exercise, boolean localPracticeFeedback) {
        String hash = null;

        if (localPracticeFeedback && exercise.getAudioUrl() == null && !"TRANSLATION".equals(exercise.getType()) &&
                !"IMAGE_SELECT".equals(exercise.getType()) &&
                !WordMatching.TYPE.equals(exercise.getType()) &&
                exercise.getCorrectAnswer() != null &&
                exercise.getCorrectAnswer().get("answer") instanceof String rawAnswer &&
                AnswerLimits.isValid(rawAnswer)) {

            String normalizedAnswer = AnswerText.normalize(rawAnswer);
            if (!normalizedAnswer.isEmpty()) {
                hash = generateSha256Hash(normalizedAnswer + exerciseSalt);
            }
        }

        return new ExerciseResponse(
                exercise.getExerciseId(),
                exercise.getLesson().getLessonId(),
                exercise.getType(),
                exercise.getDifficulty(),
                StudentExerciseView.exercises(List.of(exercise), false).getFirst().getContent(),
                exercise.getAudioUrl(),
                exercise.getImageUrl(),
                hash
        );
    }

    private String generateSha256Hash(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] encodedHash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder(2 * encodedHash.length);
            for (byte b : encodedHash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) {
                    hexString.append('0');
                }
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception e) {
            com.languageapp.backend.observability.SafeDiagnostics.failure(log, "crypto.answer_hash.failed", e);
            return null;
        }
    }
}
