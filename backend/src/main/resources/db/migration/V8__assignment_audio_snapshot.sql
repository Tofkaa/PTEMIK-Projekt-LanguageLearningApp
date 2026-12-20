SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '45s';
ALTER TABLE assignment_sessions ADD COLUMN allocated_audio_exercises text;
