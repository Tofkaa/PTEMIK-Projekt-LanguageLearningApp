package com.languageapp.backend.service;

import com.languageapp.backend.enums.CourseStatus;
import com.languageapp.backend.exception.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * Enforces course lifecycle access when allocating new learning work.
 * <p>
 * Published courses accept learners; archived courses require an existing
 * enrollment. Draft and disabled courses reject new learning. Submission of an
 * already allocated assignment is authorized separately by the assignment flow.
 */
@Service
@RequiredArgsConstructor
public class CourseAccess {
    private final JdbcTemplate jdbc;

    public void requireLearning(UUID user, UUID course) {
        requireLearning(user, course, false);
    }

    /**
     * Checks access and optionally records participation in a published course.
     * Call with enrollment recording only when actual learning starts, rather
     * than when merely browsing a course. A caller transaction also rolls back
     * that participation record if allocation subsequently fails.
     *
     * @param user             learner identifier
     * @param course           course identifier, not a language code
     * @param recordEnrollment whether to record participation before checking access
     */
    public void requireLearning(UUID user, UUID course, boolean recordEnrollment) {
        if (course == null) throw new BadRequestException("Előbb válassz kurzust.");
        if (recordEnrollment) jdbc.update(
                "insert into course_enrollments(user_id,course_id) select ?,course_id from courses where course_id=? " +
                        "and status='PUBLISHED' on conflict do nothing",
                user, course);
        var rows = jdbc.queryForList(
                "select status,exists(select 1 from course_enrollments e where e.user_id=? and e.course_id=c" +
                        ".course_id) as enrolled from courses c where course_id=?",
                user, course);
        if (rows.isEmpty()) throw new ResourceNotFoundException("A kurzus nem található.");
        var row = rows.getFirst();
        CourseStatus status = CourseStatus.valueOf((String) row.get("status"));
        if (status == CourseStatus.PUBLISHED ||
                status == CourseStatus.ARCHIVED && Boolean.TRUE.equals(row.get("enrolled"))) return;
        throw new ForbiddenException(status == CourseStatus.ARCHIVED
                ? "Az archivált kurzust csak korábbi tanulói folytathatják."
                : "Ez a kurzus jelenleg nem indítható. A korábbi eredményeid megmaradtak.");
    }
}
