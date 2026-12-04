package com.languageapp.backend.controller;

import com.languageapp.backend.dto.response.NotificationSummaryDTO;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.enums.ChallengeStatus;
import com.languageapp.backend.enums.FriendshipStatus;
import com.languageapp.backend.dto.projection.AssignmentNotification;
import com.languageapp.backend.dto.projection.PendingJoinNotification;
import com.languageapp.backend.dto.projection.SubmissionNotification;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.service.SseService;
import com.languageapp.backend.service.RewardShop;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.time.Clock;

/**
 * REST Controller handling real-time notifications and summary data fetching.
 */
@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final UserRepository userRepository;
    private final FriendshipRepository friendshipRepository;
    private final ChallengeRepository challengeRepository;

    private final ClassroomAssignmentRepository assignmentRepository;
    private final AssignmentSessionRepository sessionRepository;
    private final ClassroomMemberRepository classroomMemberRepository;
    private final StudentVocabularyRepository studentVocabularyRepository;

    private final SseService sseService;
    private final RewardShop rewards;
    private final Clock clock;
    private final com.languageapp.backend.security.JwtService jwt;

    /**
     * Aggregates and returns the user's notification state (Derived State).
     * Calculates pending requests and total statistics directly from the database without storing a separate
     * 'is_read' flag.
     *
     * @param authentication The security context containing the authenticated user's details.
     * @return ResponseEntity containing the aggregated NotificationSummaryDTO.
     */
    public ResponseEntity<NotificationSummaryDTO> getSummary(Authentication authentication) {
        return getSummary(authentication, null);
    }

    @GetMapping("/summary")
    @Transactional(readOnly = true)
    public ResponseEntity<NotificationSummaryDTO> getSummary(Authentication authentication,
            @org.springframework.web.bind.annotation.RequestParam(required = false) java.util.UUID courseId) {
        var user = userRepository.findNotificationUser(authentication.getName()).orElseThrow();
        java.util.UUID userId = user.userId();
        Instant now = clock.instant();

        int pendingFriends = friendshipRepository.countByFriendUserIdAndStatus(userId, FriendshipStatus.PENDING);
        int pendingChallenges = challengeRepository.countByOpponentUserIdAndStatus(userId, ChallengeStatus.PENDING);
        int totalFriends = friendshipRepository.countByFriendUserIdAndStatus(userId, FriendshipStatus.ACCEPTED)
                + friendshipRepository.countByUserUserIdAndStatus(userId, FriendshipStatus.ACCEPTED);
        int totalHistory = challengeRepository.countHistoryForUser(userId);
        java.util.UUID activeCourseId = user.courseId();
        java.util.UUID selectedCourseId = courseId == null ? activeCourseId : courseId;
        int dueVocabCount = selectedCourseId == null ? 0 : Math.toIntExact(
                studentVocabularyRepository.countByUser_UserIdAndCourse_CourseIdAndNextPracticeAtLessThanEqual(userId,
                        selectedCourseId, now));

        var tPendingIds = classroomMemberRepository.findPendingNotificationReferences(userId).stream()
                .map(PendingJoinNotification::key).toList();
        var tUngradedIds = sessionRepository.findUngradedNotificationReferences(userId).stream()
                .map(SubmissionNotification::key).toList();
        var sGradedIds = sessionRepository.findGradedNotificationReferences(userId).stream()
                .map(SubmissionNotification::key).toList();
        var sActiveIds = assignmentRepository.findActiveNotificationReferences(userId, now).stream()
                .map(AssignmentNotification::key).toList();

        return ResponseEntity.ok(new NotificationSummaryDTO(
                pendingFriends, pendingChallenges, totalFriends, totalHistory,
                tPendingIds, tUngradedIds, sActiveIds, sGradedIds,
                now.toEpochMilli(), dueVocabCount, user.xp(), rewards.balance(userId), selectedCourseId, activeCourseId,
                user.courseCode(), user.courseRevision(), user.courseName(), user.flagUrl(), user.courseStatus(),
                user.dictionaryEnabled(), authentication.getAuthorities().stream()
                        .map(authority -> authority.getAuthority()).filter(role -> role.startsWith("ROLE_"))
                        .findFirst().map(role -> role.substring(5)).orElse(null)
        ));
    }

    /**
     * Establishes a unidirectional Server-Sent Events (SSE) stream for the authenticated user.
     *
     * @param authentication The security context containing the authenticated user's details.
     * @return SseEmitter object that holds the HTTP connection open.
     */
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(Authentication authentication,
            @org.springframework.web.bind.annotation.RequestHeader("Authorization") String authorization) {
        java.time.Instant expiration;
        try {
            expiration = jwt.expiresAt(authorization.substring(7));
        } catch (io.jsonwebtoken.JwtException expired) {
            throw new org.springframework.security.authentication.BadCredentialsException("A munkamenet lejárt.");
        }
        long lifetime = Math.max(1,
                Math.min(300000, java.time.Duration.between(clock.instant(), expiration).toMillis()));
        return sseService.subscribe(authentication.getName(), lifetime);
    }
}
