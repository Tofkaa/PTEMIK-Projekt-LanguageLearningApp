package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.ChallengeCreateRequest;
import com.languageapp.backend.dto.response.ChallengeCreateResponse;
import com.languageapp.backend.dto.response.ChallengeDTO;
import com.languageapp.backend.entity.Challenge;
import com.languageapp.backend.entity.Lesson;
import com.languageapp.backend.entity.Result;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.enums.ChallengeStatus;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.exception.ResourceNotFoundException;
import com.languageapp.backend.repository.ChallengeRepository;
import com.languageapp.backend.repository.LessonRepository;
import com.languageapp.backend.repository.ResultRepository;
import com.languageapp.backend.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.time.Clock;
import java.time.temporal.ChronoUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChallengeService {
    private final CourseAccess courseAccess;
    private final Clock clock;

    private final ChallengeRepository challengeRepository;
    private final UserRepository userRepository;
    private final LessonRepository lessonRepository;
    private final FriendshipService friendshipService;
    private final ResultRepository resultRepository;
    private final SseService sseService;
    private final ChallengeSettlementService settlement;
    private final UserDifficultyCalculator userDifficultyCalculator;

    @Transactional
    public ChallengeCreateResponse createDraftChallenge(UUID challengerId, ChallengeCreateRequest request) {
        if (request == null || request.getOpponentId() == null || request.getLessonId() == null)
            throw new BadRequestException("A kihívott fél és a lecke kiválasztása kötelező.");
        User challenger = userRepository.findById(challengerId)
                .orElseThrow(() -> new ResourceNotFoundException("Kihívó nem található."));

        User opponent = userRepository.findById(request.getOpponentId())
                .orElseThrow(() -> new ResourceNotFoundException("Kihívott fél nem található."));

        Lesson lesson = lessonRepository.findById(request.getLessonId())
                .orElseThrow(() -> new ResourceNotFoundException("A kiválasztott lecke nem található."));

        ConnectionChecks.requireVerified(challenger);
        ConnectionChecks.requireAvailableTarget(opponent);
        if (challengerId.equals(opponent.getUserId())) throw new BadRequestException("Saját magadat nem hívhatod ki.");
        if (!lesson.isActive() || !lesson.getTopic().isActive())
            throw new BadRequestException("A kiválasztott lecke nem elérhető.");
        boolean isFriend = friendshipService.getMyFriends(challengerId).stream()
                .anyMatch(friend -> friend.getFriendId().equals(opponent.getUserId()));

        if (!isFriend) {
            throw new BadRequestException("Csak az elfogadott barátaidat hívhatod ki!");
        }

        courseAccess.requireLearning(challenger.getUserId(), lesson.getTopic().getCourse().getCourseId(), true);
        courseAccess.requireLearning(opponent.getUserId(), lesson.getTopic().getCourse().getCourseId());
        int days = request.getExpiresInDays();
        if (days < 1 || days > 7) {
            throw new BadRequestException("A lejárati időnek 1 és 7 nap között kell lennie.");
        }

        Challenge challenge = new Challenge();
        challenge.setChallenger(challenger);
        challenge.setOpponent(opponent);
        challenge.setLesson(lesson);

        String reqDiff =
                request.getDifficulty() != null ? request.getDifficulty().trim().toUpperCase(java.util.Locale.ROOT) :
                        "";
        String targetDiff = (!reqDiff.isBlank() && !"DYNAMIC".equals(reqDiff))
                ? reqDiff
                : userDifficultyCalculator.determineTargetDifficulty(challenger);
        if (!java.util.Set.of("EASY", "MEDIUM", "HARD").contains(java.util.Objects.toString(targetDiff, "")) ||
                lesson.getExercises().stream()
                        .noneMatch(e -> e.isActive() && targetDiff.equalsIgnoreCase(e.getDifficulty())))
            throw new BadRequestException("A kiválasztott nehézségen nincs elérhető feladat.");
        challenge.setTargetDifficulty(targetDiff);

        challenge.setStatus(ChallengeStatus.DRAFT);
        challenge.setStartTime(clock.instant());
        challenge.setEndTime(clock.instant().plus(days, ChronoUnit.DAYS));

        challenge = challengeRepository.save(challenge);
        return new ChallengeCreateResponse(
                challenge.getChallengeId(),
                challenge.getStatus().name(),
                challenge.getEndTime()
        );
    }

    @Transactional(readOnly = true)
    public List<ChallengeDTO> getActiveChallenges(UUID currentUserId) {
        return challengeRepository.findByChallengerUserIdOrOpponentUserId(currentUserId, currentUserId)
                .stream()
                .filter(c -> (c.getStatus() == ChallengeStatus.DRAFT || c.getStatus() == ChallengeStatus.PENDING) &&
                        c.getEndTime() != null && clock.instant().isBefore(c.getEndTime()))
                .map(challenge -> {
                    boolean iAmChallenger = challenge.getChallenger().getUserId().equals(currentUserId);

                    boolean isMyTurn = (challenge.getStatus() == ChallengeStatus.DRAFT && iAmChallenger) ||
                            (challenge.getStatus() == ChallengeStatus.PENDING && !iAmChallenger);

                    return new ChallengeDTO(
                            challenge.getChallengeId(),
                            challenge.getLesson().getLessonId(),
                            challenge.getChallenger().getName(),
                            challenge.getOpponent().getName(),
                            challenge.getLesson().getTitle(),
                            challenge.getTargetDifficulty(),
                            challenge.getStatus().name(),
                            isMyTurn,
                            challenge.getEndTime(),
                            challenge.getStartTime(),
                            null,
                            null
                    );
                })
                .collect(Collectors.toList());
    }

    @Transactional
    public void processChallengeResult(UUID challengeId, UUID currentUserId, int currentScore, int currentTimeTaken) {
        Challenge challenge = challengeRepository.findLockedById(challengeId)
                .orElseThrow(() -> new ResourceNotFoundException("Kihívás nem található."));

        ChallengeRules.requireTurn(challenge, currentUserId, challenge.getLesson().getLessonId(), clock.instant());

        if (challenge.getStatus() == ChallengeStatus.DRAFT &&
                challenge.getChallenger().getUserId().equals(currentUserId)) {
            log.info("challenge.pending");
            challenge.setStatus(ChallengeStatus.PENDING);
            challengeRepository.save(challenge);

            sseService.sendPingAfterCommit(challenge.getOpponent().getEmail());

            return;
        }

        if (challenge.getStatus() == ChallengeStatus.PENDING &&
                challenge.getOpponent().getUserId().equals(currentUserId)) {
            log.info("challenge.evaluating");

            var prior = resultRepository.findTop2ByChallengeChallengeIdAndUserUserIdOrderBySubmittedAtAscResultIdAsc(
                    challengeId, challenge.getChallenger().getUserId());
            if (prior.size() != 1) throw new com.languageapp.backend.exception.ConflictException(
                    "A kihívó korábbi eredménye nem egyértelmű. Hozzatok létre új kihívást; a történet megmarad.");
            Result challengerResult = prior.getFirst();

            int challengerScore = challengerResult.getScore();
            int challengerTime = challengerResult.getTimeTaken();

            User winner = null;

            if (currentScore > challengerScore) {
                winner = challenge.getOpponent();
            } else if (challengerScore > currentScore) {
                winner = challenge.getChallenger();
            } else {
                if (currentTimeTaken < challengerTime) {
                    winner = challenge.getOpponent();
                } else if (challengerTime < currentTimeTaken) {
                    winner = challenge.getChallenger();
                }
            }

            if (!settlement.trySettle(challenge, winner, ChallengeStatus.COMPLETED))
                throw new com.languageapp.backend.exception.ConflictException(
                        "A kihívás jutalma most foglalt. A válaszaid megmaradtak, próbáld újra a beadást.");
        }
    }

    @Transactional(readOnly = true)
    public List<ChallengeDTO> getChallengeHistory(UUID currentUserId) {
        return challengeRepository.findByChallengerUserIdOrOpponentUserId(currentUserId, currentUserId)
                .stream()
                .filter(c -> c.getStatus() == ChallengeStatus.COMPLETED ||
                        c.getStatus() == ChallengeStatus.DECLINED ||
                        c.getStatus() == ChallengeStatus.EXPIRED)
                .map(challenge -> {
                    String winnerName = null;
                    if (challenge.getWinner() != null) {
                        winnerName = challenge.getWinner().getName();
                    } else if (challenge.getStatus() == ChallengeStatus.COMPLETED) {
                        winnerName = "Döntetlen";
                    }

                    return new ChallengeDTO(
                            challenge.getChallengeId(),
                            challenge.getLesson().getLessonId(),
                            challenge.getChallenger().getName(),
                            challenge.getOpponent().getName(),
                            challenge.getLesson().getTitle(),
                            challenge.getTargetDifficulty(),
                            challenge.getStatus().name(),
                            false,
                            challenge.getEndTime(),
                            challenge.getStartTime(),
                            challenge.getCompletedAt(),
                            winnerName
                    );
                })
                .sorted((c1, c2) -> c2.getExpiresAt().compareTo(c1.getExpiresAt()))
                .collect(Collectors.toList());
    }
}
