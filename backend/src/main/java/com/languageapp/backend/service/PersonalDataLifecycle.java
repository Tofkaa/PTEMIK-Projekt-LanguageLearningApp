package com.languageapp.backend.service;

import com.languageapp.backend.entity.User;
import com.languageapp.backend.exception.ExportTooLargeException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.*;

/**
 * Explicit own-data projections: never export credentials, other pupils, or an unpublished answer key.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class PersonalDataLifecycle {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entities;
    private static final String AUDIT_SUBJECT = "actor_id=? or subject_id=? or (object_type='ACCOUNT' and object_id=?)";
    private static final String AUDIT_EXPORT_COLUMNS = "event_id,action,object_type,outcome,occurred_at";
    // Fixed code-owned identifiers only. These are also the export inventory/size boundary.
    private static final Map<String, String> OWNED = Map.ofEntries(
            Map.entry("vocabulary_daily_budgets", "user_id=?"), Map.entry("users", "user_id=?"),
            Map.entry("course_enrollments", "user_id=?"), Map.entry("student_vocabulary", "user_id=?"),
            Map.entry("results", "user_id=?"), Map.entry("lesson_attempts", "user_user_id=?"),
            Map.entry("dynamic_practice_attempts", "user_id=?"), Map.entry("progress", "user_id=?"),
            Map.entry("daily_streak_credits", "user_id=?"),
            Map.entry("user_achievements", "user_id=?"), Map.entry("invitation_links", "owner_id=?"),
            Map.entry("oauth_identities", "user_id=?"), Map.entry("mail_outbox", "user_id=?"),
            Map.entry("friendships", "user_id=? or friend_id=?"),
            Map.entry("challenges", "challenger_id=? or opponent_id=?"),
            Map.entry("classroom_members", "user_id=?"), Map.entry("classrooms", "teacher_id=?"),
            Map.entry("assignment_sessions", "user_id=?"), Map.entry("assignment_accommodations", "user_id=?"),
            Map.entry("admin_logs", "admin_id=? or target_user_id=?"), Map.entry("audit_events", AUDIT_SUBJECT),
            Map.entry("refresh_tokens", "user_id=?"), Map.entry("verification_tokens", "user_id=?"),
            Map.entry("totp_factors", "user_id=?"), Map.entry("totp_trusted_devices", "user_id=?"),
            Map.entry("totp_enrollments", "user_id=?"),
            Map.entry("totp_recovery_codes", "user_id=?"), Map.entry("totp_login_challenges", "user_id=?"),
            Map.entry("password_reset_tokens", "user_id=?"), Map.entry("email_change_tokens", "user_id=?"),
            Map.entry("account_deletion_tokens", "user_id=?"), Map.entry("oauth_link_intents", "user_id=?"),
            Map.entry("classroom_assignments",
                    "classroom_id in (select classroom_id from classrooms where teacher_id=?)"));

    public void requireBoundedExport(UUID id) {
        long records = 0, bytes = 0;
        for (var source : OWNED.entrySet()) {
            Object[] args = arguments(source.getValue(), id);
            String columns = source.getKey().equals("audit_events") ? AUDIT_EXPORT_COLUMNS : "*";
            var size = jdbc.queryForMap(
                    "select count(*) as records, coalesce(sum(octet_length(to_jsonb(t)::text)),0) as bytes from " +
                            "(select "
                            + columns + " from " + source.getKey() + " where " + source.getValue() + ") t", args);
            records += ((Number) size.get("records")).longValue();
            bytes += ((Number) size.get("bytes")).longValue();
            if (records > 10000 || bytes > 10 * 1024 * 1024) throw new ExportTooLargeException();
        }
    }

    private Object[] arguments(String predicate, UUID id) {
        return predicate.chars().filter(character -> character == '?').mapToObj(character -> id).toArray();
    }

    private List<Map<String, Object>> rows(String columns, String table, String predicate, String order, UUID id) {
        return jdbc.queryForList("select " + columns + " from " + table + " where " + predicate + " order by " + order,
                arguments(predicate, id));
    }

    public void appendExport(UUID id, Map<String, Object> data) {
        data.put("exportVersion", 2);
        data.put("courseEnrollments", rows("course_id,joined_at", "course_enrollments", "user_id=?", "course_id", id));
        data.put("vocabulary",
                rows("vocabulary_id,course_id,word,translation,personal_accepted_meanings,source," +
                                "shared_translation_id,shared_translation_version,manually_added,personal_meaning," +
                                "content_version,srs_level,first_seen_at,last_practiced_at,next_practice_at",
                        "student_vocabulary", "user_id=?", "vocabulary_id", id));
        data.put("vocabularyDailyBudgets",
                rows("budget_day,cards_created,personal_xp", "vocabulary_daily_budgets", "user_id=?", "budget_day",
                        id));
        data.put("dailyStreakCredits", rows("activity_day", "daily_streak_credits", "user_id=?", "activity_day", id));
        data.put("relationships",
                rows("friendship_id,user_id,friend_id,status,created_at", "friendships", "user_id=? or friend_id=?",
                        "friendship_id", id));
        data.put("challenges",
                rows("challenge_id,challenger_id,opponent_id,lesson_id,winner_id,target_difficulty,start_time," +
                                "end_time,completed_at,status",
                        "challenges", "challenger_id=? or opponent_id=?", "challenge_id", id));
        data.put("classroomMemberships",
                rows("classroom_member_id,classroom_id,status,joined_at", "classroom_members", "user_id=?",
                        "classroom_member_id", id));
        data.put("ownedClassrooms",
                rows("classroom_id,course_id,name,description,created_at,is_active", "classrooms", "teacher_id=?",
                        "classroom_id", id));
        data.put("authoredAssignments",
                rows("assignment_id,classroom_id,title,description,is_test,created_at,is_active",
                        "classroom_assignments", OWNED.get("classroom_assignments"), "assignment_id", id));
        data.put("assignmentAccommodations",
                rows("id,assignment_id,extra_minutes,unlimited,available_until_override", "assignment_accommodations",
                        "user_id=?", "id", id));
        // Raw answers contain correctness/solutions. Use the exact R32 publication predicate even for archived
        // assignments.
        var sessions = jdbc.queryForList("""
                select s.session_id,s.assignment_id,s.started_at,s.finished_at,s.draft_state,s.draft_revision,s.draft_saved_at,
                  s.effective_time_limit_minutes,s.effective_available_until,s.is_graded,
                  (not a.is_test or a.has_feedback or s.is_graded) as results_visible,
                  case when not a.is_test or a.has_feedback or s.is_graded then s.final_score end as final_score,
                  case when not a.is_test or a.has_feedback or s.is_graded then s.teacher_score end as teacher_score,
                  case when not a.is_test or a.has_feedback or s.is_graded then s.teacher_comment end as teacher_comment,
                  s.raw_answers as private_raw_answers,
                  case when not a.is_test or a.has_feedback or s.is_graded then s.raw_answers end as published_answers
                from assignment_sessions s join classroom_assignments a using(assignment_id) where s.user_id=? order by s.session_id
                """, id);
        for (var session : sessions) {
            Object raw = session.remove("private_raw_answers");
            var ownAnswers = new ArrayList<Map<String, Object>>();
            boolean unavailable = false;
            if (raw instanceof String saved) {
                try {
                    for (Object answer : json.readValue(saved, List.class)) {
                        if (!(answer instanceof Map<?, ?> details)) continue;
                        var input = new LinkedHashMap<String, Object>();
                        if (details.get("studentAnswer") instanceof String text) input.put("answer", text);
                        if (details.get("retried") instanceof Boolean retried) input.put("retried", retried);
                        if (details.get("exercise") instanceof Map<?, ?> exercise &&
                                exercise.get("exerciseId") instanceof String exerciseId)
                            input.put("exerciseId", exerciseId);
                        ownAnswers.add(input);
                    }
                } catch (RuntimeException malformedLegacyData) {
                    unavailable = true;
                }
            }
            session.put("submittedInputs", ownAnswers);
            session.put("submittedInputsUnavailable", unavailable);
        }
        data.put("assignmentSessions", sessions);
        data.put("rewardAccount",
                rows("balance,biography,biography_visibility", "reward_accounts", "user_id=?", "user_id", id));
        data.put("rewardTransactions",
                rows("kind,source,amount,occurred_at", "reward_ledger", "user_id=?", "occurred_at,kind,source", id));
        data.put("rewardItems",
                rows("item_id,acquired_at", "reward_owned_items", "user_id=?", "acquired_at,item_id", id));
        data.put("rewardEquipment", rows("kind,item_id", "reward_equipment", "user_id=?", "kind", id));
        data.put("administrativeEvents",
                rows("log_id,action_type,target_user_id,target_classroom_id,target_lesson_id,logged_at", "admin_logs",
                        "admin_id=? or target_user_id=?", "log_id", id));
        // Include the existence of each associated event without exposing other accounts or unpublished grades.
        data.put("auditEventMetadata", rows(AUDIT_EXPORT_COLUMNS, "audit_events", AUDIT_SUBJECT, "event_number", id));
        data.put("securityMetadata", Map.of(
                "sessions",
                rows("refresh_token_id,created_at,expiry_date", "refresh_tokens", "user_id=?", "refresh_token_id", id),
                "verificationRequests",
                rows("token_id,created_at,expiry_date", "verification_tokens", "user_id=?", "token_id", id),
                "resetRequests", rows("token_id,expiry_date", "password_reset_tokens", "user_id=?", "token_id", id),
                "deletionRequests",
                rows("expires_at,last_requested_at,requests_in_window", "account_deletion_tokens", "user_id=?",
                        "user_id", id),
                "oauthLinkRequests",
                rows("provider,expires_at,confirmed_at,last_requested_at", "oauth_link_intents", "user_id=?", "user_id",
                        id),
                "emailChangeRequests",
                rows("id,new_email,expiry_date,failed_attempts", "email_change_tokens", "user_id=?", "id", id),
                "totp", rows("true as enabled", "totp_factors", "user_id=?", "user_id", id),
                "totpDevices",
                rows("device_id,created_at,expires_at,device_label", "totp_trusted_devices", "user_id=?", "device_id",
                        id)));
        if (json.writeValueAsBytes(data).length > 10 * 1024 * 1024) throw new ExportTooLargeException();
    }

    public void erasePrivateData(User user) {
        // AccountDeletionService may already have queued removal of the approval entity.
        entities.flush();
        UUID id = user.getUserId();
        for (String table : List.of("verification_tokens", "password_reset_tokens", "account_deletion_tokens",
                "totp_factors", "totp_enrollments", "vocabulary_daily_budgets", "reward_accounts",
                "reward_mastered_words", "reward_independent_lessons", "reward_previous_mastery",
                "daily_streak_credits", "student_vocabulary", "assignment_accommodations", "classroom_members",
                "course_enrollments"))
            jdbc.update("delete from " + table + " where user_id=?", id);
        jdbc.update(
                "update assignment_sessions set raw_answers=null,draft_state=null,allocated_exercise_ids=null," +
                        "teacher_comment=null,draft_teacher_score=null,draft_teacher_comment=null," +
                        "streak_awarded_day=null,finished_at=coalesce(finished_at,current_timestamp)," +
                        "draft_revision=draft_revision+1 where user_id=?",
                id);
        jdbc.update(
                "update admin_logs set details='[Személyes adatok eltávolítva]' where admin_id=? or target_user_id=? " +
                        "or position(lower(?) in lower(coalesce(details,'')))>0",
                id, id, user.getEmail());
        jdbc.update("update classrooms set is_active=false where teacher_id=?", id);
        // Shared scores/history remain pseudonymous; do not turn deletion into a challenge reward.
        jdbc.update(
                "update challenges set status='EXPIRED',completed_at=current_timestamp where (challenger_id=? or " +
                        "opponent_id=?) and status in ('DRAFT','PENDING')",
                id, id);
    }
}
