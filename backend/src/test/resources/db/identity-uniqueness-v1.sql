-- Existing data must pass the guarded preflight. No automatic identity merges or rewrites.
CREATE UNIQUE INDEX IF NOT EXISTS uk_r16_email_key ON users (lower(btrim(email)));
-- Role-deleted and legacy password-sentinel-anonymized accounts intentionally share the anonymized display identity; they cannot be looked up socially.
CREATE UNIQUE INDEX IF NOT EXISTS uk_r16_name_tag ON users (btrim(name),user_tag) WHERE role<>'DELETED' AND password_hash IS DISTINCT FROM 'DELETED';
