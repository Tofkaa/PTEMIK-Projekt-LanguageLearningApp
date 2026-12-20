"""Exercise the shipped role bootstrap only in an owned, disposable PostgreSQL cluster."""

from pathlib import Path
import argparse
import concurrent.futures
import json
import os
import secrets
import subprocess
import quality_gate as q


def run():
    with q.DisposablePostgres() as pg:
        db = q.database_name("languageapp_runtime_check_", secrets.token_hex(6))
        pg.sql(f'CREATE DATABASE "{db}";')

        def sql(statement, user="app_user", password=None, check=True):
            env = dict(os.environ, PGPASSWORD=password or pg.password)
            return subprocess.run(
                [
                    "docker",
                    "exec",
                    "-i",
                    "-e",
                    "PGPASSWORD",
                    pg.identifier,
                    "psql",
                    "-X",
                    "-qAt",
                    "-h",
                    "127.0.0.1",
                    "-U",
                    user,
                    "-d",
                    db,
                    "-v",
                    "ON_ERROR_STOP=1",
                ],
                input=statement,
                text=True,
                capture_output=True,
                env=env,
                check=check,
            )

        sql(
            "create table retained(id int primary key,note text);insert into retained values(1,'unchanged');create function retained_fn() returns int language sql as $$ select 1 $$;"
        )
        role = "runtime_" + secrets.token_hex(5)
        password = secrets.token_urlsafe(40) + "'quote$dollar"

        def bootstrap(name=role, secret=password, limit="4", check=True):
            env = dict(
                os.environ,
                POSTGRES_APP_USER=name,
                POSTGRES_APP_PASSWORD=secret,
                POSTGRES_APP_CONNECTION_LIMIT=limit,
                PGPASSWORD=pg.password,
            )
            result = subprocess.run(
                [
                    "docker",
                    "exec",
                    "-e",
                    "POSTGRES_APP_USER",
                    "-e",
                    "POSTGRES_APP_PASSWORD",
                    "-e",
                    "POSTGRES_APP_CONNECTION_LIMIT",
                    "-e",
                    "PGPASSWORD",
                    "-e",
                    "PGHOST=127.0.0.1",
                    "-e",
                    "PGUSER=app_user",
                    "-e",
                    "PGDATABASE=" + db,
                    pg.identifier,
                    "/usr/local/bin/bootstrap-app-role",
                ],
                env=env,
                text=True,
                capture_output=True,
            )
            assert secret not in result.stdout + result.stderr, "Bootstrap exposed a credential"
            if check and result.returncode:
                raise RuntimeError("Bootstrap failed: " + result.stderr)
            return result

        bootstrap()
        bootstrap()
        with concurrent.futures.ThreadPoolExecutor(2) as workers:
            list(workers.map(lambda _: bootstrap(), range(2)))
        metadata = json.loads(
            sql(
                "select json_build_object('super',rolsuper,'createDb',rolcreatedb,'createRole',rolcreaterole,'replicate',rolreplication,'bypass',rolbypassrls,'inherit',rolinherit,'limit',rolconnlimit) from pg_roles where rolname=current_user;",
                role,
                password,
            ).stdout
        )
        assert metadata == {
            "super": False,
            "createDb": False,
            "createRole": False,
            "replicate": False,
            "bypass": False,
            "inherit": False,
            "limit": 4,
        }, metadata
        assert sql("select note from retained;select retained_fn();", role, password).stdout.splitlines() == [
            "unchanged",
            "1",
        ]
        sql(
            "create table app_owned(id int);insert into app_owned values(1);update app_owned set id=2;delete from app_owned;drop table app_owned;",
            role,
            password,
        )
        for forbidden in (
            "create role forbidden_role",
            "create database forbidden_database",
            "select pg_read_file('/etc/passwd')",
            "select rolpassword from pg_authid",
            "alter role app_user password 'forbidden'",
        ):
            result = sql(forbidden, role, password, False)
            assert result.returncode != 0, "Runtime role exceeded its authority"
        assert bootstrap(secret="short", check=False).returncode != 0
        assert bootstrap(secret=pg.password, check=False).returncode != 0
        assert bootstrap(name="pg_read_all_data", check=False).returncode != 0
        assert bootstrap(name="invalid-role;", check=False).returncode != 0
        sql("create role privileged_probe superuser login;")
        assert bootstrap(name="privileged_probe", check=False).returncode != 0
        sql("create role inherited_probe;grant pg_read_all_data to inherited_probe;")
        assert bootstrap(name="inherited_probe", check=False).returncode != 0
        sql("create role existing_runtime login;")
        bootstrap(name="existing_runtime")
        assert sql("select rolinherit from pg_roles where rolname='existing_runtime';").stdout.strip() == "f"
        assert sql("select count(*) from retained;").stdout.strip() == "1"
        # Hold exactly the role cap; a fifth connection fails while the administrator still connects.
        marker = "r27_cap_" + secrets.token_hex(4)
        env = dict(os.environ, PGPASSWORD=password, PGAPPNAME=marker)
        held = []
        try:
            for _ in range(4):
                held.append(
                    subprocess.Popen(
                        [
                            "docker",
                            "exec",
                            "-i",
                            "-e",
                            "PGPASSWORD",
                            "-e",
                            "PGAPPNAME",
                            pg.identifier,
                            "psql",
                            "-X",
                            "-qAt",
                            "-h",
                            "127.0.0.1",
                            "-U",
                            role,
                            "-d",
                            db,
                            "-c",
                            "select pg_sleep(30)",
                        ],
                        env=env,
                        stdout=subprocess.DEVNULL,
                        stderr=subprocess.DEVNULL,
                        creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
                    )
                )
            import time

            until = time.monotonic() + 10
            while time.monotonic() < until:
                if (
                    int(
                        sql(
                            "select count(*) from pg_stat_activity where application_name='" + marker + "';"
                        ).stdout
                    )
                    == 4
                ):
                    break
                time.sleep(0.05)
            else:
                raise RuntimeError("Role-cap barrier not reached")
            assert sql("select 1", role, password, False).returncode != 0
            assert sql("select 1").stdout.strip() == "1"
        finally:
            sql(
                "select pg_terminate_backend(pid) from pg_stat_activity where application_name='"
                + marker
                + "';",
                check=False,
            )
            for process in held:
                process.wait(timeout=10)
        assert sql("select 1", role, password).stdout.strip() == "1"
        report = {
            "bootstrap": "fresh/repeat/concurrent passed",
            "runtimeRole": metadata,
            "retainedRows": 1,
            "permissions": "CRUD/DDL allowed; cluster administration and server-file reads denied",
            "connectionCap": "4 held, fifth denied, administrator and recovery succeeded",
        }
        print("R27 isolated database-role bootstrap/permissions/cap checks passed", flush=True)
        return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    report = run()
    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(report, indent=2), encoding="utf-8")
