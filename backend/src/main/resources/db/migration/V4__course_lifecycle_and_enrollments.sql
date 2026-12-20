SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '45s';

ALTER TABLE courses ADD COLUMN status varchar(16) NOT NULL DEFAULT 'PUBLISHED';
UPDATE courses SET status='DISABLED' WHERE NOT is_active;
ALTER TABLE courses ADD COLUMN row_version bigint NOT NULL DEFAULT 0;
ALTER TABLE courses ADD COLUMN dictionary_enabled boolean NOT NULL DEFAULT true;
ALTER TABLE courses ADD COLUMN dictionary_language_code varchar(64);
ALTER TABLE courses ADD COLUMN dictionary_probe_word varchar(100);
ALTER TABLE courses ADD CONSTRAINT courses_status_check CHECK (status='DRAFT' OR status='PUBLISHED' OR status='ARCHIVED' OR status='DISABLED');
ALTER TABLE courses ADD CONSTRAINT courses_lifecycle_active_check CHECK (is_active = (status='PUBLISHED' OR status='ARCHIVED'));
ALTER TABLE courses ADD CONSTRAINT courses_default_published_check CHECK (NOT is_default OR status='PUBLISHED');

CREATE TABLE course_enrollments (
    user_id uuid NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,
    course_id uuid NOT NULL REFERENCES courses(course_id) ON DELETE CASCADE,
    joined_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id,course_id)
);
CREATE INDEX idx_course_enrollments_course ON course_enrollments(course_id,user_id);

-- Preserve provable prior access; no enrollment is reconstructed for GDPR-deleted accounts.
INSERT INTO course_enrollments(user_id,course_id)
SELECT DISTINCT owned.user_id,owned.course_id FROM (
    SELECT user_id,active_course_id AS course_id FROM users
    UNION SELECT user_id,course_id FROM student_vocabulary
    UNION SELECT p.user_id,t.course_id FROM progress p JOIN lessons l ON l.lesson_id=p.lesson_id JOIN lesson_topics t ON t.topic_id=l.topic_id
    UNION SELECT a.user_user_id,t.course_id FROM lesson_attempts a JOIN lessons l ON l.lesson_id=a.lesson_lesson_id JOIN lesson_topics t ON t.topic_id=l.topic_id
    UNION SELECT user_id,course_id FROM dynamic_practice_attempts
    UNION SELECT m.user_id,c.course_id FROM classroom_members m JOIN classrooms c ON c.classroom_id=m.classroom_id WHERE m.status='ACCEPTED'
    UNION SELECT teacher_id,course_id FROM classrooms
    UNION SELECT s.user_id,c.course_id FROM assignment_sessions s JOIN classroom_assignments a ON a.assignment_id=s.assignment_id JOIN classrooms c ON c.classroom_id=a.classroom_id
) owned JOIN users u ON u.user_id=owned.user_id
WHERE owned.course_id IS NOT NULL AND u.role<>'DELETED'
ON CONFLICT DO NOTHING;
