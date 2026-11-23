package com.languageapp.backend.service;

import com.languageapp.backend.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Repair deletions made before R35. Never selects an active identity without an explicit deletion marker.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class LegacyPersonalDataCleanup implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final UserService profiles;
    private final PlatformTransactionManager transactions;
    @org.springframework.beans.factory.annotation.Value("${app.privacy.legacy-cleanup.enabled:true}")
    private boolean enabled;
    private static final String NEEDS_ERASURE = """
            u.role<>'ADMIN' and (u.role='DELETED' or u.password_hash='DELETED') and (
              u.role<>'DELETED' or u.is_active or u.is_verified or u.provider_id is not null or u.profile_picture_url is not null
              or u.friend_code is not null or u.last_login is not null or u.terms_accepted_at is not null or u.auth_provider<>'LOCAL'
              or exists(select 1 from verification_tokens t where t.user_id=u.user_id)
              or exists(select 1 from password_reset_tokens t where t.user_id=u.user_id)
              or exists(select 1 from refresh_tokens t where t.user_id=u.user_id)
              or exists(select 1 from email_change_tokens t where t.user_id=u.user_id)
              or exists(select 1 from account_deletion_tokens t where t.user_id=u.user_id)
              or exists(select 1 from oauth_identities t where t.user_id=u.user_id)
              or exists(select 1 from oauth_link_intents t where t.user_id=u.user_id)
              or exists(select 1 from mail_outbox t where t.user_id=u.user_id)
              or exists(select 1 from vocabulary_daily_budgets t where t.user_id=u.user_id)
              or exists(select 1 from daily_streak_credits t where t.user_id=u.user_id)
              or exists(select 1 from student_vocabulary t where t.user_id=u.user_id)
              or exists(select 1 from course_enrollments t where t.user_id=u.user_id)
              or exists(select 1 from lesson_attempts t where t.user_user_id=u.user_id)
              or exists(select 1 from dynamic_practice_attempts t where t.user_id=u.user_id)
              or exists(select 1 from classroom_members t where t.user_id=u.user_id)
              or exists(select 1 from assignment_accommodations t where t.user_id=u.user_id)
              or exists(select 1 from friendships t where t.user_id=u.user_id or t.friend_id=u.user_id)
              or exists(select 1 from invitation_links t where t.owner_id=u.user_id and t.revoked_at is null)
              or exists(select 1 from classrooms t where t.teacher_id=u.user_id and t.is_active)
              or exists(select 1 from challenges t where (t.challenger_id=u.user_id or t.opponent_id=u.user_id) and t.status in ('DRAFT','PENDING'))
              or exists(select 1 from assignment_sessions t where t.user_id=u.user_id and (t.raw_answers is not null or t.draft_state is not null or t.allocated_exercise_ids is not null or t.teacher_comment is not null or t.finished_at is null))
              or exists(select 1 from admin_logs t where (t.admin_id=u.user_id or t.target_user_id=u.user_id) and t.details is distinct from '[Személyes adatok eltávolítva]')
            )
            """;
    private static final String CANDIDATE = "select u.user_id from users u where " + NEEDS_ERASURE
            + " order by u.user_id for update of u skip locked limit 1";
    private static final String RECHECK =
            "select exists(select 1 from users u where u.user_id=? and (" + NEEDS_ERASURE + "))";

    @Override
    public void run(ApplicationArguments ignored) {
        if (enabled) cleanBatch();
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    public void scheduled() {
        if (enabled) cleanBatch();
    }

    public synchronized int cleanBatch() {
        var tx = new TransactionTemplate(transactions);
        tx.setTimeout(2);
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        int cleaned = 0;
        while (cleaned < 10 && System.nanoTime() < until) {
            try {
                boolean found = Boolean.TRUE.equals(tx.execute(status -> {
                    var ids = jdbc.queryForList(CANDIDATE, UUID.class);
                    if (ids.isEmpty()) return false;
                    var account = users.findForSessionUpdate(ids.getFirst()).orElseThrow();
                    // READ COMMITTED's candidate statement may retain old snapshots of the child tables
                    // even when FOR UPDATE rechecks the newly committed user tuple. Once the user lock
                    // is held, a fresh statement must confirm that any erasure work still exists.
                    if (!Boolean.TRUE.equals(jdbc.queryForObject(RECHECK, Boolean.class, account.getUserId())))
                        return false;
                    // Lock and all erasure work share one transaction, including media retirement.
                    profiles.anonymizeAccount(account);
                    return true;
                }));
                if (!found) break;
                cleaned++;
            } catch (RuntimeException failure) {
                log.warn("privacy.legacy.cleanup_retry");
                break;
            }
        }
        if (cleaned > 0) log.info("privacy.legacy.cleaned");
        return cleaned;
    }
}
