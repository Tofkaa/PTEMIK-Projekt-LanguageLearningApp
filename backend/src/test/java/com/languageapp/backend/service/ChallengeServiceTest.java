package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.ChallengeCreateRequest;
import com.languageapp.backend.dto.response.ChallengeCreateResponse;
import com.languageapp.backend.entity.Challenge;
import com.languageapp.backend.entity.Lesson;
import com.languageapp.backend.entity.Result;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.enums.ChallengeStatus;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.repository.ChallengeRepository;
import com.languageapp.backend.repository.LessonRepository;
import com.languageapp.backend.repository.ResultRepository;
import com.languageapp.backend.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.Spy;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChallengeServiceTest {
    @org.mockito.Mock
    private com.languageapp.backend.service.CourseAccess courseAccess;
    @Mock
    private ChallengeSettlementService settlement;
    @Spy
    private Clock clock = Clock.fixed(Instant.parse("2026-10-16T16:00:00Z"), ZoneOffset.UTC);

    @Mock
    private ChallengeRepository challengeRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private LessonRepository lessonRepository;
    @Mock
    private FriendshipService friendshipService;
    @Mock
    private ResultRepository resultRepository;
    @Mock
    private SseService sseService;
    @Mock
    private UserDifficultyCalculator userDifficultyCalculator;


    @InjectMocks
    private ChallengeService challengeService;

    private User challenger;
    private User opponent;
    private Lesson lesson;
    private Challenge activeChallenge;

    @BeforeEach
    void setUp() {
        challenger = new User();
        challenger.setUserId(UUID.randomUUID());
        challenger.setName("Challenger Player");
        challenger.setEmail("challenger@test.com");
        challenger.setXp(100);
        challenger.setVerified(true);

        opponent = new User();
        opponent.setUserId(UUID.randomUUID());
        opponent.setName("Opponent Player");
        opponent.setEmail("opponent@test.com");
        opponent.setXp(100);
        opponent.setVerified(true);

        lesson = new Lesson();
        lesson.setLessonId(UUID.randomUUID());
        lesson.setTitle("Test Duel Lesson");
        var topic = new com.languageapp.backend.entity.LessonTopic();
        lesson.setTopic(topic);
        var course = new com.languageapp.backend.entity.Course();
        course.setCourseId(UUID.randomUUID());
        course.setLanguageCode("en");
        topic.setCourse(course);
        var exercise = new com.languageapp.backend.entity.Exercise();
        exercise.setExerciseId(UUID.randomUUID());
        exercise.setDifficulty("MEDIUM");
        exercise.setLesson(lesson);
        lesson.setExercises(List.of(exercise));

        activeChallenge = new Challenge();
        activeChallenge.setChallengeId(UUID.randomUUID());
        activeChallenge.setChallenger(challenger);
        activeChallenge.setOpponent(opponent);
        activeChallenge.setLesson(lesson);
        activeChallenge.setTargetDifficulty("EASY");
        activeChallenge.setEndTime(clock.instant().plusSeconds(3600));
        activeChallenge.setStatus(ChallengeStatus.DRAFT);
    }

    // --- 1. TESZT: Új kihívás létrehozása sikeresen ---
    @Test
    void createDraftChallenge_ValidFriends_CreatesChallengeSuccessfully() {
        // Arrange
        ChallengeCreateRequest request = new ChallengeCreateRequest();
        request.setOpponentId(opponent.getUserId());
        request.setLessonId(lesson.getLessonId());
        request.setExpiresInDays(3);

        when(userRepository.findById(challenger.getUserId())).thenReturn(Optional.of(challenger));
        when(userRepository.findById(opponent.getUserId())).thenReturn(Optional.of(opponent));
        when(lessonRepository.findById(lesson.getLessonId())).thenReturn(Optional.of(lesson));

        // Mockoljuk, hogy barátok (visszaadunk egy DTO-t, aminek a barát ID-ja az opponent ID-ja)
        com.languageapp.backend.dto.response.FriendDTO mockFriend = new com.languageapp.backend.dto.response.FriendDTO(
                UUID.randomUUID(), opponent.getUserId(), "Opponent", "1234", "XXX", null);
        when(friendshipService.getMyFriends(challenger.getUserId())).thenReturn(List.of(mockFriend));

        when(challengeRepository.save(any(Challenge.class))).thenAnswer(i -> i.getArguments()[0]);

        when(userDifficultyCalculator.determineTargetDifficulty(any(User.class))).thenReturn("MEDIUM");
        // Act
        ChallengeCreateResponse response = challengeService.createDraftChallenge(challenger.getUserId(), request);

        // Assert
        assertNotNull(response);
        assertEquals("DRAFT", response.getStatus());

        ArgumentCaptor<Challenge> challengeCaptor = ArgumentCaptor.forClass(Challenge.class);
        verify(challengeRepository, times(1)).save(challengeCaptor.capture());
        Challenge savedChallenge = challengeCaptor.getValue();

        assertEquals(challenger, savedChallenge.getChallenger());
        assertEquals(opponent, savedChallenge.getOpponent());
        assertEquals(ChallengeStatus.DRAFT, savedChallenge.getStatus());
    }

    // --- 2. TESZT: Új kihívás létrehozása idegennel (Kivételt kell dobnia) ---
    @Test
    void createDraftChallenge_NotFriends_ThrowsException() {
        // Arrange
        ChallengeCreateRequest request = new ChallengeCreateRequest();
        request.setOpponentId(opponent.getUserId());
        request.setLessonId(lesson.getLessonId());
        request.setExpiresInDays(3);

        when(userRepository.findById(challenger.getUserId())).thenReturn(Optional.of(challenger));
        when(userRepository.findById(opponent.getUserId())).thenReturn(Optional.of(opponent));
        when(lessonRepository.findById(lesson.getLessonId())).thenReturn(Optional.of(lesson));

        // Üres barátlista mockolása
        when(friendshipService.getMyFriends(challenger.getUserId())).thenReturn(List.of());

        // Act & Assert
        BadRequestException exception = assertThrows(BadRequestException.class, () -> {
            challengeService.createDraftChallenge(challenger.getUserId(), request);
        });

        assertEquals("Csak az elfogadott barátaidat hívhatod ki!", exception.getMessage());
        verify(challengeRepository, never()).save(any());
    }

    // --- 3. TESZT: Az első játékos befejezi a leckét (Átmenet DRAFT -> PENDING) ---
    @Test
    void processChallengeResult_ChallengerFinishes_SetsStatusToPending() {
        // Arrange
        when(challengeRepository.findLockedById(activeChallenge.getChallengeId())).thenReturn(
                Optional.of(activeChallenge));

        // Act
        challengeService.processChallengeResult(activeChallenge.getChallengeId(), challenger.getUserId(), 80, 120);

        // Assert
        assertEquals(ChallengeStatus.PENDING, activeChallenge.getStatus());
        verify(challengeRepository, times(1)).save(activeChallenge);
        // Ellenőrizzük az értesítés küldését az ellenfélnek
        verify(sseService, times(1)).sendPingAfterCommit(opponent.getEmail());
    }

    // --- 4. TESZT: Értékelő motor - A második játékos jobb pontszámot ér el ---
    @Test
    void processChallengeResult_OpponentFinishesWithHigherScore_OpponentWins() {
        when(settlement.trySettle(activeChallenge, opponent, ChallengeStatus.COMPLETED)).thenReturn(true);
        // Arrange
        activeChallenge.setStatus(ChallengeStatus.PENDING); // A kihívó már lejátszotta
        when(challengeRepository.findLockedById(activeChallenge.getChallengeId())).thenReturn(
                Optional.of(activeChallenge));

        // A kihívó korábbi eredménye: 80 pont
        Result challengerResult = new Result();
        challengerResult.setScore(80);
        challengerResult.setTimeTaken(120);
        when(resultRepository.findTop2ByChallengeChallengeIdAndUserUserIdOrderBySubmittedAtAscResultIdAsc(
                activeChallenge.getChallengeId(), challenger.getUserId()))
                .thenReturn(List.of(challengerResult));

        // Act: Az ellenfél 90 pontot ér el
        challengeService.processChallengeResult(activeChallenge.getChallengeId(), opponent.getUserId(), 90, 150);

        // Assert
        verify(settlement).trySettle(activeChallenge, opponent, ChallengeStatus.COMPLETED);
        verify(userRepository, never()).save(any());
    }

    // --- 5. TESZT: Értékelő motor - Tie-Breaker (Azonos pontszám, gyorsabb idő nyer) ---
    @Test
    void processChallengeResult_SameScoreFasterTime_ChallengerWins() {
        when(settlement.trySettle(activeChallenge, challenger, ChallengeStatus.COMPLETED)).thenReturn(true);
        // Arrange
        activeChallenge.setStatus(ChallengeStatus.PENDING);
        when(challengeRepository.findLockedById(activeChallenge.getChallengeId())).thenReturn(
                Optional.of(activeChallenge));

        // A kihívó eredménye: 100 pont, 60 másodperc alatt
        Result challengerResult = new Result();
        challengerResult.setScore(100);
        challengerResult.setTimeTaken(60);
        when(resultRepository.findTop2ByChallengeChallengeIdAndUserUserIdOrderBySubmittedAtAscResultIdAsc(
                activeChallenge.getChallengeId(), challenger.getUserId()))
                .thenReturn(List.of(challengerResult));

        // Act: Az ellenfél is 100 pontot ér el, de lassabban (90 másodperc)
        challengeService.processChallengeResult(activeChallenge.getChallengeId(), opponent.getUserId(), 100, 90);

        // Assert
        verify(settlement).trySettle(activeChallenge, challenger, ChallengeStatus.COMPLETED);
        verify(userRepository, never()).save(any());
    }
}
