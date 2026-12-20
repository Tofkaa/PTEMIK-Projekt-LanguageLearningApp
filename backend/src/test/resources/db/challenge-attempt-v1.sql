-- Missing historical markers are false; new writes default true. No historical data are deleted or merged.
ALTER TABLE lesson_attempts ADD COLUMN IF NOT EXISTS challenge_guarded boolean NOT NULL DEFAULT false;
ALTER TABLE results ADD COLUMN IF NOT EXISTS challenge_guarded boolean NOT NULL DEFAULT false;
ALTER TABLE lesson_attempts ALTER COLUMN challenge_guarded SET DEFAULT true;
ALTER TABLE results ALTER COLUMN challenge_guarded SET DEFAULT true;
CREATE UNIQUE INDEX IF NOT EXISTS uk_r09_attempt_participant ON lesson_attempts(challenge_id,user_user_id) WHERE challenge_id IS NOT NULL AND challenge_guarded;
CREATE UNIQUE INDEX IF NOT EXISTS uk_r09_result_participant ON results(challenge_id,user_id) WHERE challenge_id IS NOT NULL AND challenge_guarded;
