package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.ListQuery;
import com.languageapp.backend.dto.response.CourseOverview;
import com.languageapp.backend.dto.response.CursorPage;
import com.languageapp.backend.dto.response.ListViews.*;
import com.languageapp.backend.exception.ResourceNotFoundException;
import com.languageapp.backend.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.*;

/**
 * Bounded scalar read models. Curriculum collections and exercise solutions are fetched separately.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, timeout = 10)
public class ListReadService {
    private static final String COURSE_ENROLLMENT =
            "exists(select 1 from course_enrollments e where e.user_id=:owner and e.course_id=c.course_id)";
    private static final String VISIBLE_COURSES =
            "c.is_active and (c.status='PUBLISHED' or c.status='ARCHIVED' and " + COURSE_ENROLLMENT + ")";

    public record CourseLanguage(String code, String name) { }
    private final CursorLists lists;
    private final ObjectMapper json;
    private final UserRepository users;
    private final JdbcTemplate jdbc;

    private <T> CursorPage<T> read(String from, String where, String id, String key, String type, String fields,
            Map<String, Object> args, ListQuery q, Class<T> viewType) {
        return lists.page(from, where, id, key, type, "jsonb_build_object(" + fields + ")::text", args, q,
                r -> json.readValue(r.payload(), viewType));
    }

    private Map<String, Object> args(ListQuery q) {
        return new HashMap<>(Map.of("q", q.pattern(), "state", q.state()));
    }

    private String search(String... columns) {
        return "(" + Arrays.stream(columns).map(c -> "lower(coalesce(" + c + ",'')) like :q escape '!' ")
                .collect(java.util.stream.Collectors.joining(" or ")) + ")";
    }

    private String searchWithIds(ListQuery query, Map<String, Object> parameters, String textSearch,
            String... idColumns) {
        // A complete UUID selects the identifier search. Partial IDs still use the normal text filters.
        UUID id;
        try {
            id = UUID.fromString(query.q());
            if (!id.toString().equalsIgnoreCase(query.q())) return textSearch;
        } catch (IllegalArgumentException invalid) {
            return textSearch;
        }
        parameters.put("searchId", id);
        return "(" + Arrays.stream(idColumns)
                .map(column -> column + "=:searchId").collect(java.util.stream.Collectors.joining(" or ")) + ")";
    }

    private String active(String column, ListQuery q) {
        q.states("ALL", "ACTIVE", "INACTIVE");
        return " and (:state='ALL' or " + column + "=(:state='ACTIVE'))";
    }

    public CursorPage<UserRow> users(ListQuery q) {
        return users(q, "ALL");
    }

    public CursorPage<UserRow> users(ListQuery q, String role) {
        if (!Set.of("ALL", "STUDENT", "TEACHER", "ADMIN", "DELETED").contains(role))
            throw new com.languageapp.backend.exception.BadRequestException("Érvénytelen rangszűrő.");
        var parameters = args(q);
        parameters.put("role", role);
        return read("users u",
                searchWithIds(q, parameters, search("u.name", "u.email"), "u.user_id") + active("u.is_active", q)
                        + " and (:role='ALL' or u.role=:role or u.role='ROLE_' || :role)", "u.user_id", "lower(u.name)",
                "text",
                "'userId',u.user_id,'name',u.name,'userTag',coalesce(u.user_tag,'0000'),'email',u.email,'createdAt',u" +
                        ".created_at,'active',u.is_active,'role',u.role,"
                        +
                        "'verified',u.is_verified,'totpEnabled',exists(select 1 from totp_factors f where f.user_id=u" +
                        ".user_id)",
                parameters, q, UserRow.class);
    }

    public CursorPage<com.languageapp.backend.dto.response.CourseResponse> courses(ListQuery q, String enrolledEmail) {
        return courses(q, enrolledEmail, null);
    }

    public CursorPage<com.languageapp.backend.dto.response.CourseResponse> courses(ListQuery q, String enrolledEmail,
            String language) {
        q.states("ALL");
        var parameters = args(q);
        parameters.put("owner", courseOwner(enrolledEmail));
        return read("courses c", search("c.title", "c.language_name", "c.language_code") + " and " + VISIBLE_COURSES
                        + courseLanguageFilter(parameters, language),
                "c.course_id", "case when c.is_default then '0' else '1' end || lower(c.title)", "text",
                "'courseId',c.course_id,'title',c.title,'languageCode',c.language_code,'languageName',c" +
                        ".language_name,'flagUrl',c.flag_url,'defaultCourse',c.is_default,'status',c.status," +
                        "'dictionaryEnabled',c.dictionary_enabled,'enrolled'," + COURSE_ENROLLMENT,
                parameters, q, com.languageapp.backend.dto.response.CourseResponse.class);
    }

    public CursorPage<com.languageapp.backend.dto.response.CourseAdminResponse> adminCourses(ListQuery q) {
        return adminCourses(q, null);
    }

    public CursorPage<com.languageapp.backend.dto.response.CourseAdminResponse> adminCourses(ListQuery q,
            String language) {
        q.states("ALL", "DRAFT", "PUBLISHED", "ARCHIVED", "DISABLED");
        var parameters = args(q);
        return read("courses c",
                searchWithIds(q, parameters, search("c.title", "c.language_name", "c.language_code"), "c.course_id") +
                        " and (:state='ALL' or c.status=:state)" + courseLanguageFilter(parameters, language),
                "c.course_id", "case when c.is_default then '0' else '1' end || lower(c.title)", "text",
                "'courseId',c.course_id,'version',c.row_version,'title',c.title,'languageCode',c.language_code," +
                        "'languageName',c.language_name,'flagUrl',c.flag_url,'defaultCourse',c.is_default,'status',c" +
                        ".status,'dictionaryEnabled',c.dictionary_enabled,'dictionaryLanguageCode',coalesce(c" +
                        ".dictionary_language_code,c.language_code),'dictionaryProbeWord',c.dictionary_probe_word," +
                        "'description',c.description," +
                        "'languageLocked',(exists(select 1 from lesson_topics t where t.course_id=c.course_id) or " +
                        "exists(select 1 from course_enrollments e where e.course_id=c.course_id))",
                parameters, q, com.languageapp.backend.dto.response.CourseAdminResponse.class);
    }

    public List<CourseLanguage> courseLanguages(boolean admin, String enrolledEmail) {
        return jdbc.query("select lower(c.language_code) as code, min(c.language_name) as name from courses c where "
                        + (admin ? "true" : VISIBLE_COURSES.replace(":owner", "?"))
                        + " group by lower(c.language_code) order by name, code",
                (rs, index) -> new CourseLanguage(rs.getString("code"), rs.getString("name")),
                admin ? new Object[0] : new Object[]{courseOwner(enrolledEmail)});
    }

    public CourseOverview courseOverview(UUID id, String enrolledEmail) {
        return jdbc.query("""
                select c.title, c.description, array(
                    select t.name from lesson_topics t
                    where t.course_id=c.course_id and t.is_active
                    order by t.name, t.topic_id
                ) as topics
                from courses c
                where c.course_id=? and
                """ + VISIBLE_COURSES.replace(":owner", "?"),
                (rs, index) -> new CourseOverview(id, rs.getString("title"), rs.getString("description"),
                        Arrays.asList((String[]) rs.getArray("topics").getArray())), id, courseOwner(enrolledEmail))
                .stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("A kurzus nem érhető el."));
    }

    private UUID courseOwner(String enrolledEmail) {
        return enrolledEmail == null ? null : users.findCourseSelection(enrolledEmail)
                .orElseThrow(() -> new ResourceNotFoundException("User not found")).userId();
    }

    private String courseLanguageFilter(Map<String, Object> parameters, String language) {
        if (language == null || language.isBlank()) return "";
        parameters.put("language", com.languageapp.backend.validation.CourseSettingsRules.language(language)
                .toLowerCase(Locale.ROOT));
        return " and lower(c.language_code)=:language";
    }

    public CursorPage<LogRow> logs(ListQuery q) {
        q.states("ALL");
        var parameters = args(q);
        return read("admin_logs l join users u on u.user_id=l.admin_id",
                searchWithIds(q, parameters, search("u.name", "u.email", "l.action_type", "l.details"), "l.log_id",
                        "l.admin_id", "l.target_user_id"),
                "l.log_id", "l.logged_at", "timestamptz",
                "'logId',l.log_id,'actionType',l.action_type,'details',l.details,'loggedAt',l.logged_at,'admin'," +
                        "jsonb_build_object('name',u.name,'email',u.email)",
                parameters, q, LogRow.class);
    }

    public CursorPage<ClassroomRow> classrooms(ListQuery q) {
        var parameters = args(q);
        return read("classrooms c join users u on u.user_id=c.teacher_id",
                searchWithIds(q, parameters, search("c.name", "u.name", "u.email", "c.invite_code"), "c.classroom_id",
                        "c.teacher_id") + active("c.is_active", q),
                "c.classroom_id", "lower(c.name)", "text",
                "'classroomId',c.classroom_id,'name',c.name,'description',c.description,'inviteCode',c.invite_code," +
                        "'createdAt',c.created_at,'active',c.is_active,'teacherName',u.name,'teacherEmail',u.email,"
                        +
                        "'teacherId',u.user_id,'teacherPictureUrl',u.profile_picture_url,'teacherAvailable',u" +
                        ".is_active and u.is_verified and u.role<>'DELETED'",
                parameters, q, ClassroomRow.class);
    }

    public CursorPage<TopicRow> topics(ListQuery q) {
        return topics(q, null);
    }

    public CursorPage<TopicRow> topics(ListQuery q, UUID courseId) {
        var parameters = args(q);
        if (courseId != null) parameters.put("targetCourse", courseId);
        String scope = courseId == null ? "" : " and t.course_id=:targetCourse";
        return read("lesson_topics t join courses c on c.course_id=t.course_id",
                searchWithIds(q, parameters, search("t.name", "c.language_code"), "t.topic_id", "t.course_id") +
                        active("t.is_active", q) + scope,
                "t.topic_id", "lower(t.name)", "text",
                "'topicId',t.topic_id,'topicName',t.name,'courseId',c.course_id,'courseName',c.title,'courseCode',c" +
                        ".language_code,'active',t.is_active",
                parameters, q, TopicRow.class);
    }

    public CursorPage<LessonRow> lessons(UUID topic, ListQuery q) {
        var args = args(q);
        args.put("topic", topic);
        return read("lessons l", "l.topic_id=:topic and " + searchWithIds(q, args, search("l.title"), "l.lesson_id") +
                        active("l.is_active", q), "l.lesson_id", "coalesce(l.order_index,0)", "integer",
                "'lessonId',l.lesson_id,'title',l.title,'orderIndex',l.order_index,'active',l.is_active", args, q,
                LessonRow.class);
    }

    public CursorPage<ExerciseRow> exercises(UUID lesson, ListQuery q) {
        var args = args(q);
        args.put("lesson", lesson);
        return read("exercises e", "e.lesson_id=:lesson and " +
                        searchWithIds(q, args, search("e.type", "e.difficulty", "e.content->>'question'"), "e" +
                                ".exercise_id") +
                        active("e.is_active", q), "e.exercise_id", "e.exercise_id", "uuid",
                "'exerciseId',e.exercise_id,'type',e.type,'difficulty',e.difficulty,'question',e" +
                        ".content->>'question','questionLang',e.content->>'questionLang','questionParts',e" +
                        ".content->'questionParts','active',e.is_active",
                args, q, ExerciseRow.class);
    }

    public CursorPage<VocabularyRow> vocabulary(String email, UUID course, ListQuery q) {
        return vocabulary(email, course, q, "ALL");
    }

    public CursorPage<VocabularyRow> vocabulary(String email, UUID course, ListQuery q, String origin) {
        return vocabulary(email, course, q, origin, false);
    }

    public CursorPage<VocabularyRow> vocabulary(String email, UUID course, ListQuery q, String origin,
            boolean practice) {
        return vocabulary(email, course, q, origin, practice, "ALL", "NEXT_PRACTICE");
    }

    public CursorPage<VocabularyRow> vocabulary(String email, UUID course, ListQuery q, String origin, boolean practice,
            String srsLevel, String orderBy) {
        q.states("ALL", "LEARNING", "MASTERED");
        if (!Set.of("ALL", "MANUAL", "PERSONAL", "AUTOMATIC").contains(origin))
            throw new com.languageapp.backend.exception.BadRequestException("Érvénytelen eredetszűrő.");
        if (!Set.of("ALL", "0", "1", "2", "3", "4", "5", "6").contains(srsLevel))
            throw new com.languageapp.backend.exception.BadRequestException("Érvénytelen SRS-szűrő.");
        if (!Set.of("NEXT_PRACTICE", "SRS_LEVEL").contains(orderBy))
            throw new com.languageapp.backend.exception.BadRequestException("Érvénytelen rendezés.");
        var user = users.findByEmail(email).orElseThrow(() -> new ResourceNotFoundException("User not found"));
        var args = args(q);
        args.put("owner", user.getUserId());
        args.put("course", course == null ? user.getActiveCourse().getCourseId() : course);
        args.put("origin", origin);
        args.put("practice", practice);
        args.put("srsLevel", srsLevel);
        return read(
                "student_vocabulary v left join dictionary_translations d on d.translation_id=v.shared_translation_id" +
                        " and not v.personal_meaning",
                "v.user_id=:owner and v.course_id=:course and " + search("v.word", "v.translation")
                        +
                        " and (:state='ALL' or (:state='MASTERED' and v.srs_level>=4) or (:state='LEARNING' and v" +
                        ".srs_level<4))"
                        + " and (:practice=false or not coalesce(d.invalidated,false))"
                        + " and (:srsLevel='ALL' or v.srs_level=cast(nullif(:srsLevel,'ALL') as integer))"
                        +
                        " and (:origin='ALL' or (:origin='MANUAL' and v.manually_added) or (:origin='PERSONAL' and v" +
                        ".personal_meaning) or (:origin='AUTOMATIC' and not v.personal_meaning))",
                "v.vocabulary_id",
                orderBy.equals("SRS_LEVEL") ? "v.srs_level" : "coalesce(v.next_practice_at,'epoch'::timestamptz)",
                orderBy.equals("SRS_LEVEL") ? "integer" : "timestamptz",
                "'vocabularyId',v.vocabulary_id,'word',v.word,'translation',v.translation,'provider',d.provider," +
                        "'acceptedMeanings',case when v.personal_meaning then v.personal_accepted_meanings when not d" +
                        ".invalidated then d.accepted_meanings else '[]'::jsonb end,'srsLevel',v.srs_level," +
                        "'nextPracticeAt',v.next_practice_at,'mastered',v.srs_level>=4,'manuallyAdded',v" +
                        ".manually_added,'personalMeaning',v.personal_meaning,'version',v.content_version," +
                        "'suspended',coalesce(d.invalidated,false)",
                args, q, VocabularyRow.class);
    }

    public List<String> dictionarySourceLanguages() {
        return jdbc.queryForList("""
                select source_language from dictionary_translations
                union
                select language_code from courses where status = 'PUBLISHED'
                order by 1
                """, String.class);
    }

    public CursorPage<AdminDictionaryStore.Translation> dictionary(ListQuery q, String language) {
        q.states("ALL", "ACTIVE", "INVALID", "MISSING");
        if (language.length() > 64)
            throw new com.languageapp.backend.exception.BadRequestException("Túl hosszú nyelvkód.");
        var parameters = args(q);
        parameters.put("language", language.strip().toLowerCase(Locale.ROOT));
        return read("dictionary_translations d",
                searchWithIds(q, parameters, search("d.word_key", "d.translation", "d.source_language"),
                        "d.translation_id")
                        +
                        " and (:language='' or d.source_language=:language) and (:state='ALL' or (:state='ACTIVE' and" +
                        " not d.invalidated and d.translation is not null) or (:state='INVALID' and d.invalidated) or" +
                        " (:state='MISSING' and d.translation is null and not d.invalidated))",
                "d.translation_id", "d.source_language || ':' || d.word_key", "text",
                "'translationId',d.translation_id,'sourceLanguage',d.source_language,'targetLanguage',d" +
                        ".target_language,'word',d.word_key,'translation',d.translation,'provider',d.provider," +
                        "'acceptedMeanings',d.accepted_meanings,'version',d.translation_version,'origin',d.origin," +
                        "'invalidated',d.invalidated,'linkedCards',(select count(*) from student_vocabulary v where v" +
                        ".shared_translation_id=d.translation_id and not v.personal_meaning)",
                parameters, q, AdminDictionaryStore.Translation.class);
    }

    public CursorPage<AdminDictionaryStore.Card> supportVocabulary(UUID owner, ListQuery q) {
        q.states("ALL");
        users.findById(owner).filter(u -> u.getRole() != com.languageapp.backend.enums.Role.DELETED)
                .orElseThrow(() -> new ResourceNotFoundException("A felhasználó nem található vagy törölt."));
        var parameters = args(q);
        parameters.put("owner", owner);
        return read("student_vocabulary v join courses c on c.course_id=v.course_id", "v.user_id=:owner and " +
                        searchWithIds(q, parameters, search("v.word", "v.translation", "c.title"), "v.vocabulary_id",
                                "v.course_id"), "v.vocabulary_id", "v.word", "text",
                "'vocabularyId',v.vocabulary_id,'userId',v.user_id,'courseId',v.course_id,'courseTitle',c.title," +
                        "'word',v.word,'translation',v.translation,'manuallyAdded',v.manually_added," +
                        "'personalMeaning',v.personal_meaning,'version',v.content_version,'srsLevel',v.srs_level," +
                        "'nextPracticeAt',v.next_practice_at,'suspended',(not v.personal_meaning and exists(select 1 " +
                        "from dictionary_translations d where d.translation_id=v.shared_translation_id and d" +
                        ".invalidated))",
                parameters, q, AdminDictionaryStore.Card.class);
    }

    public CursorPage<ChallengeRow> challenges(String email, boolean history, ListQuery q) {
        q.states("ALL");
        var user = users.findByEmail(email).orElseThrow(() -> new ResourceNotFoundException("User not found"));
        var args = args(q);
        args.put("owner", user.getUserId());
        return read(
                "challenges c join users a on a.user_id=c.challenger_id join users b on b.user_id=c.opponent_id join " +
                        "lessons l on l.lesson_id=c.lesson_id join lesson_topics t on t.topic_id=l.topic_id join " +
                        "courses co on co.course_id=t.course_id left join users w on w.user_id=c.winner_id",
                "(c.challenger_id=:owner or c.opponent_id=:owner) and " +
                        (history ? "c.status in ('COMPLETED','DECLINED','EXPIRED')" :
                                "c.status in ('DRAFT','PENDING') and c.end_time>current_timestamp")
                        + " and " + search("a.name", "b.name", "l.title"), "c.challenge_id",
                "coalesce(c.end_time,c.start_time,'epoch'::timestamptz)", "timestamptz",
                "'challengeId',c.challenge_id,'lessonId',l.lesson_id,'challengerName',a.name,'opponentName',b.name," +
                        "'lessonTitle',l.title,'difficulty',c.target_difficulty,'status',c.status,'isMyTurn',((c" +
                        ".status='DRAFT' and c.challenger_id=:owner) or (c.status='PENDING' and c.opponent_id=:owner)" +
                        "),'expiresAt',c.end_time,'startTime',c.start_time,'completedAt',c.completed_at,'winnerName'," +
                        "case when w.user_id is not null then w.name when c.status='COMPLETED' then 'Döntetlen' else " +
                        "null end,'courseCode',co.language_code,'courseId',co.course_id,'courseName',co.title,"
                        + "'challengerId',a.user_id,'opponentId',b.user_id,'winnerId',w.user_id,"
                        + "'challengerPictureUrl',a.profile_picture_url,'opponentPictureUrl',b.profile_picture_url,"
                        + "'challengerAvailable',a.is_active and a.is_verified and a.role<>'DELETED',"
                        + "'opponentAvailable',b.is_active and b.is_verified and b.role<>'DELETED'", args, q,
                ChallengeRow.class);
    }
}
