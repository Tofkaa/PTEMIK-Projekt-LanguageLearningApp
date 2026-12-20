-- Run inside the dedicated release database as the bootstrap administrator.
-- Do not print role names, password hashes, application data or environment values.
\set ON_ERROR_STOP on
BEGIN READ ONLY;
DO $verify$
DECLARE
    migrator name := (SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='public');
    runtime name;
BEGIN
    IF (SELECT count(*) FROM pg_roles WHERE rolcanlogin) <> 3 OR migrator = current_user
        OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=migrator AND rolcanlogin)
        OR NOT EXISTS (SELECT FROM pg_database WHERE datname=current_database() AND datdba=current_user::regrole)
        OR EXISTS (SELECT FROM pg_roles WHERE rolcanlogin AND rolname<>current_user AND
                  (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls
                   OR oid IN (SELECT member FROM pg_auth_members)))
    THEN RAISE EXCEPTION 'Unexpected login roles, memberships or database owner'; END IF;

    SELECT rolname INTO STRICT runtime FROM pg_roles
    WHERE rolcanlogin AND rolname NOT IN (current_user, migrator);
    IF has_database_privilege(runtime, current_database(), 'CREATE,TEMP')
        OR has_database_privilege(migrator, current_database(), 'CREATE')
        OR has_schema_privilege(runtime, 'public', 'CREATE')
        OR has_table_privilege(runtime, 'public.flyway_schema_history', 'INSERT,UPDATE,DELETE,TRUNCATE')
        OR EXISTS (SELECT FROM pg_tables WHERE schemaname='public' AND
                   (tableowner<>migrator OR has_table_privilege(runtime, format('public.%I',tablename),
                                                               'TRUNCATE,TRIGGER,REFERENCES')))
        OR EXISTS (SELECT FROM pg_database WHERE datname<>current_database() AND datallowconn
                   AND has_database_privilege(runtime, oid, 'CONNECT'))
    THEN RAISE EXCEPTION 'Unexpected schema, table or database permissions'; END IF;
END $verify$;
SELECT count(*) AS successful_migrations FROM public.flyway_schema_history WHERE success;
SELECT (SELECT count(*) FROM public.users) AS users, (SELECT count(*) FROM public.courses) AS courses,
       (SELECT count(*) FROM public.lessons) AS lessons, (SELECT count(*) FROM public.exercises) AS exercises;
COMMIT;
