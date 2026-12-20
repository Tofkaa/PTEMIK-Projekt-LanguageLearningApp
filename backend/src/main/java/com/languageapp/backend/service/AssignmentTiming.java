package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.AssignmentAccommodationRequest;
import com.languageapp.backend.dto.response.AssignmentAccommodationResponse;
import com.languageapp.backend.dto.response.AssignmentTimingResponse;
import com.languageapp.backend.entity.AssignmentAccommodation;
import com.languageapp.backend.entity.AssignmentSession;
import com.languageapp.backend.entity.ClassroomAssignment;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.repository.AssignmentAccommodationRepository;
import com.languageapp.backend.repository.AssignmentSessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * Calculates assignment deadlines and individual accommodations.
 * <p>
 * Called with managed entities inside an already authorized caller transaction.
 * Started sessions use allocated timing settings, which an authorized teacher
 * may extend but not shorten. Legacy sessions have an explicit fallback.
 * The effective deadline is the earlier applicable limit
 * from the session duration and its availability deadline. The server clock is
 * authoritative; the browser countdown is only a display.
 */
@Component
@RequiredArgsConstructor
class AssignmentTiming {
    private final AssignmentAccommodationRepository accommodationRepository;
    private final AssignmentSessionRepository sessionRepository;
    private final Clock clock;

    AssignmentAccommodationResponse accommodationResponse(ClassroomAssignment a, User user) {
        var ac = accommodationRepository.findByAssignment_AssignmentIdAndUser_UserId(a.getAssignmentId(),
                user.getUserId());
        boolean ongoing = sessionRepository.findAllByAssignment_AssignmentIdAndUser_UserId(a.getAssignmentId(),
                        user.getUserId())
                .stream().anyMatch(s -> s.getFinishedAt() == null);
        return new AssignmentAccommodationResponse(user.getUserId(), user.getName(), user.getEmail(),
                ac.map(AssignmentAccommodation::getExtraMinutes).orElse(0),
                ac.map(AssignmentAccommodation::isUnlimited).orElse(false),
                ac.map(AssignmentAccommodation::getAvailableUntilOverride).orElse(null),
                configuredMinutes(a, user.getUserId()),
                configuredDeadline(a, user.getUserId()), ongoing);
    }

    Integer configuredMinutes(ClassroomAssignment a, UUID userId) {
        var ac = accommodationRepository.findByAssignment_AssignmentIdAndUser_UserId(a.getAssignmentId(), userId);
        return effectiveMinutes(a, ac.map(AssignmentAccommodation::getExtraMinutes).orElse(0),
                ac.map(AssignmentAccommodation::isUnlimited).orElse(false));
    }

    void validateAccommodation(ClassroomAssignment a, AssignmentAccommodationRequest request) {
        if (request.getExtraMinutes() == null || request.getExtraMinutes() < 0 ||
                (request.isUnlimited() && request.getExtraMinutes() != 0)) {
            throw new BadRequestException("Érvénytelen többletidő.");
        }
        effectiveMinutes(a, request.getExtraMinutes(), request.isUnlimited());
        Instant until = request.getAvailableUntilOverride() != null ? request.getAvailableUntilOverride() :
                a.getAvailableUntil();
        if (until != null && a.getAvailableFrom() != null && !until.isAfter(a.getAvailableFrom())) {
            throw new BadRequestException("Az egyéni határidőnek a kezdés után kell lennie.");
        }
    }

    Instant configuredDeadline(ClassroomAssignment a, UUID userId) {
        return accommodationRepository.findByAssignment_AssignmentIdAndUser_UserId(a.getAssignmentId(), userId)
                .map(AssignmentAccommodation::getAvailableUntilOverride).orElse(a.getAvailableUntil());
    }

    Integer positiveLimit(Integer minutes) {
        return minutes != null && minutes > 0 ? minutes : null;
    }

    Integer effectiveMinutes(ClassroomAssignment a, int extra, boolean unlimited) {
        Integer base = positiveLimit(a.getTimeLimitMinutes());
        if (unlimited || base == null) return null;
        long total = (long) base + extra;
        if (total > Integer.MAX_VALUE) throw new BadRequestException("Túl nagy időkeret.");
        return (int) total;
    }

    boolean shorter(Integer oldValue, Integer newValue) {
        return newValue != null && (oldValue == null || newValue < oldValue);
    }

    boolean earlier(Instant oldValue, Instant newValue) {
        return newValue != null && (oldValue == null || newValue.isBefore(oldValue));
    }

    void initializeTiming(AssignmentSession s) {
        if (s.isTimingInitialized()) return;
        s.setEffectiveTimeLimitMinutes(configuredMinutes(s.getAssignment(), s.getUser().getUserId()));
        s.setEffectiveAvailableUntil(configuredDeadline(s.getAssignment(), s.getUser().getUserId()));
        s.setTimingInitialized(true);
    }

    AssignmentTimingResponse timingResponse(AssignmentSession s) {
        return timingResponse(s, false);
    }

    AssignmentTimingResponse timingResponse(AssignmentSession s, boolean includeStreakAward) {
        // Legacy attempts use the original common settings, never a subsequently granted accommodation.
        Integer minutes = s.isTimingInitialized() ? s.getEffectiveTimeLimitMinutes() :
                positiveLimit(s.getAssignment().getTimeLimitMinutes());
        Instant until =
                s.isTimingInitialized() ? s.getEffectiveAvailableUntil() : s.getAssignment().getAvailableUntil();
        Instant deadline = minutes == null ? until : s.getStartedAt().plus(minutes, ChronoUnit.MINUTES);
        if (until != null && (deadline == null || until.isBefore(deadline))) deadline = until;
        return new AssignmentTimingResponse(s.getSessionId(), s.getStartedAt(), minutes, until, deadline,
                s.getAssignment().isAllowLateSubmission(), s.getFinishedAt() != null, clock.instant(),
                includeStreakAward ? s.getStreakAwardedDay() : null);
    }

}
