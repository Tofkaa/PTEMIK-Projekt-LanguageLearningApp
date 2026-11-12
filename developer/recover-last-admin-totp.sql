\set ON_ERROR_STOP on

begin;
set local lock_timeout = '5s';
set local languageapp.totp_recovery_target = :'target_user_id';
set local languageapp.totp_recovery_reason = :'recovery_reason';
select pg_advisory_xact_lock(hashtextextended('languageapp-admin-access', 0));

do $recovery$
declare
    target uuid := current_setting('languageapp.totp_recovery_target')::uuid;
    reason text := btrim(current_setting('languageapp.totp_recovery_reason'));
begin
    if length(reason) not between 1 and 500 then
        raise exception 'A recovery reason of 1 to 500 characters is required.';
    end if;
    if (select count(*) from users where role = 'ADMIN' and is_active and is_verified) <> 1 then
        raise exception 'Use the in-app recovery by another administrator.';
    end if;
    perform 1 from users
    where user_id = target and role = 'ADMIN' and is_active and is_verified
    for update;
    if not found then
        raise exception 'The target is not the last active, verified administrator.';
    end if;

    delete from totp_enrollments where user_id = target;
    delete from totp_factors where user_id = target;
    if not found then
        raise exception 'The target has no active authenticator.';
    end if;
    delete from refresh_tokens where user_id = target;

    insert into admin_logs(log_id, admin_id, target_user_id, action_type, details, logged_at)
    values (gen_random_uuid(), target, target, 'TOTP_OPERATOR_RECOVERY',
            format('Helyi üzemeltetői helyreállítás (%s). %s', session_user, reason), clock_timestamp());
    if to_regclass('public.audit_events') is not null then
        insert into public.audit_events
            (actor_system, action, object_type, object_id, outcome, before_state, after_state, reason)
        values ('RECOVER_LAST_ADMIN_TOTP', 'TOTP_OPERATOR_RECOVERY', 'ACCOUNT', target, 'SUCCEEDED',
                jsonb_build_object('enabled', true), jsonb_build_object('enabled', false), 'OPERATOR_RECOVERY');
    end if;
end
$recovery$;

commit;
