-- Run with psql -X -v user_id=<verified UUID> on the private, freshly deployed database.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL lock_timeout = '5s';
SET LOCAL search_path = pg_catalog, public;
LOCK TABLE public.users IN SHARE ROW EXCLUSIVE MODE;
SELECT set_config('languageapp.initial_admin', :'user_id'::uuid::text, true);
DO $promotion$
DECLARE
    target uuid := current_setting('languageapp.initial_admin')::uuid;
BEGIN
    IF EXISTS (SELECT 1 FROM public.users WHERE role = 'ADMIN') THEN
        RAISE EXCEPTION 'An administrator already exists';
    END IF;
    UPDATE public.users SET role = 'ADMIN', row_version = row_version + 1
    WHERE user_id = target AND role = 'STUDENT' AND is_active AND is_verified;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Expected an active, verified student account';
    END IF;
    DELETE FROM public.refresh_tokens WHERE user_id = target;
    DELETE FROM public.totp_trusted_devices WHERE user_id = target;
    DELETE FROM public.totp_login_challenges WHERE user_id = target;
END
$promotion$;
COMMIT;
