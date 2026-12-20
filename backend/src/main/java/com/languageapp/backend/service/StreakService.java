package com.languageapp.backend.service;

import com.languageapp.backend.dto.response.StreakStatus;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.repository.DailyStreakCreditRepository;
import com.languageapp.backend.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.Clock;
import java.time.Instant;

/**
 * Service responsible for managing user streaks and daily activity tracking.
 * Utilizes automated scheduled tasks to enforce streak expiration rules.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StreakService {
    private static final ZoneId BUDAPEST = ZoneId.of("Europe/Budapest");
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.languageapp.backend.observability.OperationsMetrics operations;

    private final Clock clock;

    private final UserRepository userRepository;
    private final DailyStreakCreditRepository credits;

    @Transactional
    public LocalDate updateActivity(User user) {
        return updateActivity(user, clock.instant());
    }

    /** Call with the learner row locked. Returns the credited day only on its first insertion. */
    @Transactional
    public LocalDate updateActivity(User user, Instant completedAt) {
        LocalDate day = activityDay(completedAt);
        LocalDate lastDay = user.getLastActivityDate();
        if (day.equals(lastDay) || !credits.insert(user.getUserId(), day)) return null;

        LocalDate latest = lastDay == null || day.isAfter(lastDay) ? day : lastDay;
        LocalDate today = activityDay(clock.instant());
        user.setLastActivityDate(latest);
        user.setStreak(latest.isBefore(today.minusDays(1)) ? 0
                : credits.countConsecutiveThrough(user.getUserId(), latest));
        log.info("streak.updated");
        return day;
    }

    public static StreakStatus status(User user, Instant now) {
        LocalDate today = activityDay(now);
        LocalDate lastDay = user.getLastActivityDate();
        int days = lastDay != null && !lastDay.isBefore(today.minusDays(1)) ? user.getStreak() : 0;
        return new StreakStatus(days, lastDay, now, today.plusDays(1).atStartOfDay(BUDAPEST).toInstant());
    }

    private static LocalDate activityDay(Instant instant) {
        return instant.atZone(BUDAPEST).toLocalDate();
    }

    /**
     * Scheduled background job that executes every day at 00:05 AM (Europe/Budapest time).
     * Identifies all users who failed to complete an activity yesterday and resets their streaks to 0.
     * Uses a bulk JPA query for optimal database performance.
     */
    @Scheduled(cron = "0 5 0 * * *", zone = "Europe/Budapest")
    @Transactional
    public void resetExpiredStreaks() {
        var work=operations==null?null:operations.begin(com.languageapp.backend.observability.OperationsMetrics.Operation.STREAK_RESET);
        boolean successful=true;
        try {
        log.info("Starting scheduled night-job: Streak reset...");
        LocalDate yesterday = activityDay(clock.instant()).minusDays(1);

        int resetCount = userRepository.resetExpiredStreaks(yesterday);

        log.info("job.streak.completed");
        }catch(RuntimeException failure){successful=false;throw failure;}
        finally{if(work!=null)operations.finishJob(work,successful);}

    }
}
