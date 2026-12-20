\set VERBOSITY terse
\getenv app_role POSTGRES_APP_USER
\getenv app_password POSTGRES_APP_PASSWORD
\getenv app_connections POSTGRES_APP_CONNECTION_LIMIT
BEGIN;
SET LOCAL lock_timeout='5s';
SET LOCAL statement_timeout='20s';
SELECT pg_advisory_xact_lock(72427001);
SELECT set_config('languageapp.bootstrap.role', :'app_role', true);
DO $bootstrap$ BEGIN
 IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname=current_setting('languageapp.bootstrap.role')
   AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls))
 OR EXISTS(SELECT 1 FROM pg_auth_members m JOIN pg_roles r ON r.oid=m.member WHERE r.rolname=current_setting('languageapp.bootstrap.role'))
 THEN RAISE EXCEPTION 'Refusing a privileged or inherited runtime role'; END IF;
 IF current_user=current_setting('languageapp.bootstrap.role') THEN RAISE EXCEPTION 'Bootstrap requires a separate administrator'; END IF;
END $bootstrap$;
SELECT format('CREATE ROLE %I LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS NOINHERIT', :'app_role')
 WHERE NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=:'app_role')
\gexec
SELECT format('ALTER ROLE %I LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS NOINHERIT CONNECTION LIMIT %s PASSWORD %L', :'app_role', :'app_connections'::integer, :'app_password')
\gexec
\if :split
\getenv migrator MIGRATION_DB_USER
\getenv migration_password MIGRATION_DB_PASSWORD
SELECT set_config('languageapp.bootstrap.migrator', :'migrator', true);
DO $guard$
BEGIN
 IF EXISTS (SELECT FROM pg_roles WHERE rolcanlogin AND rolname NOT IN
     (current_user, current_setting('languageapp.bootstrap.role'), current_setting('languageapp.bootstrap.migrator')))
 OR EXISTS (SELECT FROM pg_roles WHERE rolname=current_setting('languageapp.bootstrap.migrator')
     AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls
          OR oid IN (SELECT member FROM pg_auth_members)))
 OR EXISTS (SELECT FROM pg_database WHERE datname=current_database() AND datdba<>current_user::regrole)
 THEN RAISE EXCEPTION 'Expected a dedicated release cluster owned by the bootstrap administrator'; END IF;
END $guard$;
SELECT format('CREATE ROLE %I LOGIN NOINHERIT', :'migrator')
 WHERE NOT EXISTS(SELECT FROM pg_roles WHERE rolname=:'migrator')
\gexec
SELECT format('ALTER ROLE %I LOGIN NOINHERIT CONNECTION LIMIT 4 PASSWORD %L', :'migrator', :'migration_password')
\gexec
SELECT format('REVOKE ALL ON DATABASE %I FROM PUBLIC',datname)
 FROM pg_database WHERE datname IN (current_database(),'postgres','template1')
\gexec
SELECT format('GRANT CONNECT ON DATABASE %I TO %I, %I',current_database(),:'migrator',:'app_role')
\gexec
ALTER SCHEMA public OWNER TO :"migrator";
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO :"app_role";
\else
SELECT format('ALTER DATABASE %I OWNER TO %I',current_database(),:'app_role')
\gexec
ALTER SCHEMA public OWNER TO :"app_role";
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
-- Only this application's public schema is reassigned, never other databases or extension members.
SELECT format('ALTER %s %I.%I OWNER TO %I',
 CASE c.relkind WHEN 'S' THEN 'SEQUENCE' WHEN 'v' THEN 'VIEW' WHEN 'm' THEN 'MATERIALIZED VIEW' WHEN 'f' THEN 'FOREIGN TABLE' ELSE 'TABLE' END,
 n.nspname,c.relname,:'app_role')
 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
 WHERE n.nspname='public' AND c.relkind IN ('r','p','S','v','m','f')
 AND NOT EXISTS(SELECT 1 FROM pg_depend d WHERE d.classid='pg_class'::regclass AND d.objid=c.oid AND d.deptype='e')
 ORDER BY CASE WHEN c.relkind='S' THEN 1 ELSE 0 END,c.oid
\gexec
SELECT format('ALTER %s %I.%I(%s) OWNER TO %I',CASE p.prokind WHEN 'p' THEN 'PROCEDURE' WHEN 'a' THEN 'AGGREGATE' ELSE 'FUNCTION' END,
 n.nspname,p.proname,pg_get_function_identity_arguments(p.oid),:'app_role')
 FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public'
 AND NOT EXISTS(SELECT 1 FROM pg_depend d WHERE d.classid='pg_proc'::regclass AND d.objid=p.oid AND d.deptype='e')
\gexec
\endif
COMMIT;
