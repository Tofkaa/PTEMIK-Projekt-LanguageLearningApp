package com.languageapp.backend.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Test-only fixture for historical index-idempotence checks; production indexes are versioned by Flyway.
 */
@Component
@Order(20)
public class ListPagingSchema {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public ListPagingSchema(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        tx = new TransactionTemplate(manager);
        tx.setTimeout(30);
    }

    public void run(ApplicationArguments ignored) {
        tx.executeWithoutResult(status -> {
            jdbc.execute("set local lock_timeout='5s'");
            jdbc.execute("select pg_advisory_xact_lock(72435024)");
            jdbc.execute("create index if not exists idx_r24_users_name on users(lower(name),user_id)");
            jdbc.execute("create index if not exists idx_r24_logs_time on admin_logs(logged_at,log_id)");
            jdbc.execute("create index if not exists idx_r24_rooms_name on classrooms(lower(name),classroom_id)");
            jdbc.execute("create index if not exists idx_r24_topics_name on lesson_topics(lower(name),topic_id)");
            jdbc.execute(
                    "create index if not exists idx_r24_lessons_order on lessons(topic_id,coalesce(order_index,0)," +
                            "lesson_id)");
            jdbc.execute("create index if not exists idx_r24_exercises_id on exercises(lesson_id,exercise_id)");
            jdbc.execute(
                    "create index if not exists idx_r24_vocab_due on student_vocabulary(user_id,course_id,coalesce" +
                            "(next_practice_at,'epoch'::timestamptz),vocabulary_id)");
            jdbc.execute(
                    "create index if not exists idx_r24_challenger_time on challenges(challenger_id,coalesce" +
                            "(end_time,start_time,'epoch'::timestamptz),challenge_id)");
            jdbc.execute(
                    "create index if not exists idx_r24_opponent_time on challenges(opponent_id,coalesce(end_time," +
                            "start_time,'epoch'::timestamptz),challenge_id)");
            jdbc.execute(
                    "create index if not exists idx_r24_sessions_time on assignment_sessions(assignment_id," +
                            "started_at,session_id) where finished_at is not null");
        });
    }
}
