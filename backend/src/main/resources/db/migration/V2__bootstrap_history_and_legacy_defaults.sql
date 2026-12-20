-- Converge known R24 metadata differences without rewriting existing records.
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '45s';

ALTER TABLE achievements ALTER COLUMN is_active SET DEFAULT true;
ALTER TABLE classroom_assignments ALTER COLUMN allow_dictionary SET DEFAULT true;
ALTER TABLE classroom_assignments ALTER COLUMN allow_latesubmission SET DEFAULT true;
ALTER TABLE courses ALTER COLUMN course_id SET DEFAULT gen_random_uuid();
ALTER TABLE courses ALTER COLUMN is_active SET DEFAULT true;
ALTER TABLE email_change_tokens ALTER COLUMN id SET DEFAULT gen_random_uuid();
ALTER TABLE assignment_accommodations ALTER COLUMN extra_minutes SET DEFAULT 0;
ALTER TABLE assignment_accommodations ALTER COLUMN unlimited SET DEFAULT false;
ALTER TABLE users ALTER COLUMN auth_provider SET DEFAULT 'LOCAL';

DO $migration$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='users'::regclass AND conname='users_auth_provider_check') THEN
        ALTER TABLE users ADD CONSTRAINT users_auth_provider_check CHECK ((auth_provider)::text = ANY ((ARRAY['LOCAL'::character varying,'GOOGLE'::character varying,'DISCORD'::character varying])::text[]));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='assignment_accommodations'::regclass AND conname='assignment_accommodations_extra_minutes_check') THEN
        ALTER TABLE assignment_accommodations ADD CONSTRAINT assignment_accommodations_extra_minutes_check CHECK (extra_minutes >= 0);
    END IF;
END
$migration$;

-- The old manually managed schema already used CASCADE; retain it on both upgrade paths.
ALTER TABLE email_change_tokens DROP CONSTRAINT IF EXISTS fk23m460o85ijr4b1scx06vp4nj;
DO $migration$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='email_change_tokens'::regclass AND conname='fk_email_change_user') THEN
        ALTER TABLE email_change_tokens ADD CONSTRAINT fk_email_change_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE;
    END IF;
END
$migration$;

CREATE TABLE bootstrap_seed_history (
    seed_key varchar(200) PRIMARY KEY,
    checksum varchar(64) NOT NULL,
    entity_id uuid,
    outcome varchar(16) NOT NULL CHECK (outcome IN ('REGISTERED','CREATED','ADOPTED')),
    applied_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
