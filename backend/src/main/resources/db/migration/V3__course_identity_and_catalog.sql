-- Preserve UUIDs and all course-owned data; a language is no longer a course identifier.
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '45s';
ALTER TABLE courses DROP CONSTRAINT courses_language_code_key;
ALTER TABLE courses ALTER COLUMN language_code TYPE varchar(64);
ALTER TABLE courses ADD COLUMN title varchar(150);
UPDATE courses SET title = language_name;
ALTER TABLE courses ALTER COLUMN title SET NOT NULL;
ALTER TABLE courses ADD COLUMN is_default boolean NOT NULL DEFAULT false;
ALTER TABLE courses ADD CONSTRAINT courses_default_active_check CHECK (NOT is_default OR is_active);
CREATE UNIQUE INDEX uk_courses_default ON courses (is_default) WHERE is_default;
CREATE INDEX idx_courses_language ON courses (language_code, course_id);
CREATE INDEX idx_courses_catalog ON courses ((CASE WHEN is_default THEN '0' ELSE '1' END || lower(title)), course_id) WHERE is_active;

-- Preserve the former English default on upgrade; runtime selection is entirely data-driven.
UPDATE courses SET is_default = true WHERE course_id = (
    SELECT course_id FROM courses WHERE is_active
    ORDER BY CASE WHEN language_code = 'en' THEN 0 ELSE 1 END, lower(title), course_id LIMIT 1
);
