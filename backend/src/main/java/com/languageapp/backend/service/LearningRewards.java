package com.languageapp.backend.service;

import com.languageapp.backend.dto.response.RewardCredit;
import com.languageapp.backend.entity.Lesson;
import com.languageapp.backend.entity.Progress;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.enums.CourseStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class LearningRewards {
    private static final ZoneId BUDAPEST = ZoneId.of("Europe/Budapest");
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;
    private final RewardLedger ledger;
    private final MasteryService mastery;

    /** Called for a successful independent result, under the user lock. */
    public List<RewardCredit> lesson(User user, Lesson lesson, List<Progress> progress, Instant receivedAt) {
        var topic = lesson.getTopic();
        var course = topic.getCourse();
        var levels = mastery.availableLevels(lesson);
        if (course.getStatus() != CourseStatus.PUBLISHED || !topic.isActive() || !lesson.isActive() || levels.isEmpty()) return List.of();

        var rates = rates();
        if (receivedAt.isBefore(rates.activatedAt())) return List.of();
        UUID userId = user.getUserId();
        UUID lessonId = lesson.getLessonId();
        String lessonKey = lessonId.toString();
        var credits = new ArrayList<RewardCredit>();
        ledger.initialize(userId);
        daily(credits, userId, day(receivedAt), receivedAt, rates);

        // Keep independent history separate from mastery, which can include challenge progress.
        boolean firstIndependent = jdbc.update("""
                insert into reward_independent_lessons (user_id, lesson_id)
                values (?, ?) on conflict do nothing
                """, userId, lessonId) == 1;
        if (firstIndependent) {
            credit(credits, userId, "LESSON", lessonKey, rates.lesson(), receivedAt);
            boolean unfinished = Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(
                        select 1 from lessons l join lesson_topics t on t.topic_id = l.topic_id
                        where t.course_id = ? and t.is_active and l.is_active
                            and exists (select 1 from exercises e where e.lesson_id = l.lesson_id
                                and e.is_active and upper(e.difficulty) in ('EASY', 'MEDIUM', 'HARD'))
                            and not exists (select 1 from reward_independent_lessons i
                                where i.user_id = ? and i.lesson_id = l.lesson_id))
                    """, Boolean.class, course.getCourseId(), userId));
            if (!unfinished) {
                credit(credits, userId, "COURSE", course.getCourseId().toString(), rates.course(), receivedAt);
            }
            if (jdbc.queryForObject("select count(*) from reward_independent_lessons where user_id = ?",
                    Long.class, userId) == 10) {
                credit(credits, userId, "MILESTONE", "LESSONS_10", rates.lessonsMilestone(), receivedAt);
            }
        }

        if (levels.size() >= 2 && mastery.completedLevels(lesson, progress).containsAll(levels)
                && !Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from reward_previous_mastery where user_id = ? and lesson_id = ?)
                    """, Boolean.class, userId, lessonId))) {
            credit(credits, userId, "MASTERY", lessonKey, rates.mastery(), receivedAt);
        }
        return List.copyOf(credits);
    }

    /** Receives only correct, due reviews applied by DynamicPracticeService in this transaction. */
    public List<RewardCredit> reviews(UUID userId, Set<UUID> appliedCorrectly, Instant reviewedAt) {
        if (appliedCorrectly.isEmpty()) return List.of();
        var rates = rates();
        if (reviewedAt.isBefore(rates.activatedAt())) return List.of();
        var cards = namedJdbc.query("""
                select language_code, word_key, max(srs_level) as srs_level, max(next_practice_at) as next_practice_at
                from reward_eligible_cards
                where user_id = :userId and vocabulary_id in (:cards)
                group by language_code, word_key
                """, Map.of("userId", userId, "cards", appliedCorrectly),
                (rs, index) -> new CurricularWord(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getObject(4, OffsetDateTime.class)));
        if (cards.isEmpty()) return List.of();
        var credits = new ArrayList<RewardCredit>();
        ledger.initialize(userId);
        LocalDate day = day(reviewedAt);
        long masteredBefore = masteredCount(userId);
        boolean newlyMastered = false;
        for (var card : cards) {
            // Preserve the due date across deletion, recreation and copies of a curricular card.
            int accepted = jdbc.update("""
                    insert into reward_review_schedule (user_id, language_code, word_key, next_eligible_at)
                    values (?, ?, ?, ?)
                    on conflict (user_id, language_code, word_key)
                    do update set next_eligible_at = excluded.next_eligible_at
                    where reward_review_schedule.next_eligible_at <= ?
                    """, userId, card.language(), card.key(), card.nextDue(),
                    reviewedAt.atOffset(java.time.ZoneOffset.UTC));
            if (accepted == 0) continue;
            jdbc.update("""
                    insert into reward_review_days (user_id, learning_day, language_code, word_key)
                    values (?, ?, ?, ?) on conflict do nothing
                    """, userId, day, card.language(), card.key());
            if (card.level() >= 6) {
                newlyMastered |= jdbc.update("""
                        insert into reward_mastered_words (user_id, language_code, word_key)
                        values (?, ?, ?) on conflict do nothing
                        """, userId, card.language(), card.key()) == 1;
            }
        }
        if (newlyMastered && masteredBefore < 25 && masteredCount(userId) >= 25) {
            credit(credits, userId, "MILESTONE", "WORDS_25", rates.vocabulary(), reviewedAt);
        }
        if (jdbc.queryForObject("""
                select count(*) from reward_review_days where user_id = ? and learning_day = ?
                """, Long.class, userId, day) >= 3) {
            daily(credits, userId, day, reviewedAt, rates);
        }
        return List.copyOf(credits);
    }

    private long masteredCount(UUID userId) {
        return jdbc.queryForObject("select count(*) from reward_mastered_words where user_id = ?", Long.class, userId);
    }

    private void daily(List<RewardCredit> credits, UUID userId, LocalDate day, Instant at, Rates rates) {
        if (jdbc.update("""
                insert into reward_learning_days(user_id, learning_day) values (?, ?) on conflict do nothing
                """, userId, day) == 0) return;
        credit(credits, userId, "DAILY", day.toString(), rates.daily(), at);

        // Include already recorded later days if a request waited across midnight on the account lock.
        var days = new HashSet<>(jdbc.query("""
                select learning_day from reward_learning_days where user_id = ? and learning_day between ? and ?
                """, (rs, index) -> rs.getObject(1, LocalDate.class), userId, day.minusDays(29), day.plusDays(29)));
        int consecutive = 1;
        for (var previous = day.minusDays(1); days.contains(previous); previous = previous.minusDays(1)) consecutive++;
        for (var next = day.plusDays(1); days.contains(next); next = next.plusDays(1)) consecutive++;
        if (consecutive >= 7) credit(credits, userId, "MILESTONE", "DAYS_7", rates.week(), at);
        if (consecutive >= 30) credit(credits, userId, "MILESTONE", "DAYS_30", rates.month(), at);
    }

    private void credit(List<RewardCredit> credits, UUID userId, String kind, String source, int amount, Instant at) {
        if (ledger.record(userId, kind, source, amount, at)) {
            credits.add(new RewardCredit(kind.equals("MILESTONE") ? source : kind, amount));
        }
    }

    static LocalDate day(Instant instant) {
        return instant.atZone(BUDAPEST).toLocalDate();
    }

    private Rates rates() {
        return jdbc.queryForObject("""
                select activated_at, daily_points, lesson_points, mastery_points, course_points,
                       lessons_milestone_points, week_points, month_points, vocabulary_points from reward_economy
                """, (rs, index) -> new Rates(rs.getObject(1, OffsetDateTime.class).toInstant(),
                rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6), rs.getInt(7), rs.getInt(8), rs.getInt(9)));
    }

    private record Rates(Instant activatedAt, int daily, int lesson, int mastery, int course,
                         int lessonsMilestone, int week, int month, int vocabulary) { }

    private record CurricularWord(String language, String key, int level, OffsetDateTime nextDue) { }
}
