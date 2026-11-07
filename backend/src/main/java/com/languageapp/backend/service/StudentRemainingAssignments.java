package com.languageapp.backend.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

/** One aggregate over current student access, independent of published historical scores. */
@Component @RequiredArgsConstructor
public class StudentRemainingAssignments {
    private final JdbcTemplate jdbc;
    public int count(UUID classroom,String email,Instant now) {
        return jdbc.queryForObject("""
            select count(*) from classroom_assignments a
            join classrooms c on c.classroom_id=a.classroom_id
            join courses course on course.course_id=c.course_id
            join classroom_members m on m.classroom_id=c.classroom_id and m.status='ACCEPTED'
            join users u on u.user_id=m.user_id
            left join assignment_accommodations ac on ac.assignment_id=a.assignment_id and ac.user_id=u.user_id
            where c.classroom_id=? and u.email=? and c.is_active and a.is_active
            and not exists(select 1 from assignment_sessions done where done.assignment_id=a.assignment_id and done.user_id=u.user_id and done.finished_at is not null)
            and (
                exists(select 1 from assignment_sessions s where s.assignment_id=a.assignment_id and s.user_id=u.user_id and s.finished_at is null
                    and (a.allow_latesubmission or
                        least(case when s.timing_initialized then s.effective_available_until else a.available_until end,
                            s.started_at + (case when s.timing_initialized then s.effective_time_limit_minutes
                                when a.time_limit_minutes>0 then a.time_limit_minutes end) * interval '1 minute') is null or
                        least(case when s.timing_initialized then s.effective_available_until else a.available_until end,
                            s.started_at + (case when s.timing_initialized then s.effective_time_limit_minutes
                                when a.time_limit_minutes>0 then a.time_limit_minutes end) * interval '1 minute') > ?))
                or (
                    not exists(select 1 from assignment_sessions s where s.assignment_id=a.assignment_id and s.user_id=u.user_id and s.finished_at is null)
                    and (a.available_from is null or a.available_from<=?)
                    and (coalesce(ac.available_until_override,a.available_until) is null or coalesce(ac.available_until_override,a.available_until)>?)
                    and (a.max_attempts is null or a.max_attempts>0)
                    and (course.status='PUBLISHED' or (course.status='ARCHIVED' and exists(select 1 from course_enrollments e where e.course_id=course.course_id and e.user_id=u.user_id)))
                )
            )
            """,Integer.class,classroom,email,Timestamp.from(now),Timestamp.from(now),Timestamp.from(now));
    }
}
