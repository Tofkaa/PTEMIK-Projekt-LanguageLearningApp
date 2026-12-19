"""Create a PostgreSQL archive or restore it into a new, isolated verification database."""
import argparse
from datetime import datetime, timezone
import os
from pathlib import Path
import secrets
import subprocess
import tempfile


ROOT = Path(__file__).resolve().parents[1]


def backup(db, directory):
    directory.mkdir(mode=0o700, parents=True, exist_ok=True)
    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    destination = directory / f"languageapp-{stamp}-{secrets.token_hex(4)}.dump"
    with tempfile.TemporaryDirectory(dir=directory) as work:
        archive = Path(work) / "pending.dump"
        with archive.open("wb") as stream:
            db('pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc', stdout=stream)
            stream.flush()
            os.fsync(stream.fileno())
        with archive.open("rb") as stream:
            db("pg_restore --list", stdin=stream, stdout=subprocess.DEVNULL)
        archive.replace(destination)
    print(destination)


def restore(db, archive):
    # Keep the source database untouched. Only restore trusted archives from this installation.
    name = "languageapp_restore_" + secrets.token_hex(8)
    owner = db('psql -XAt -U "$POSTGRES_USER" -d "$POSTGRES_DB" '
               '-c "SELECT rolname FROM pg_namespace JOIN pg_roles ON nspowner=pg_roles.oid '
               'WHERE nspname=\'public\' AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb"',
               capture_output=True, text=True).stdout.strip()
    if not owner:
        raise SystemExit("Cannot determine the application database owner.")
    with archive.open("rb") as stream:
        db('createdb -U "$POSTGRES_USER" "$1"', name)
        print("Verification database:", name, flush=True)
        db('psql -X -U "$POSTGRES_USER" -d "$2" -v ON_ERROR_STOP=1 -v owner="$1"', owner, name,
           text=True, input= """
               SELECT format('REVOKE ALL ON DATABASE %I FROM PUBLIC',current_database())
               \\gexec
               ALTER SCHEMA public OWNER TO :"owner";
               REVOKE ALL ON SCHEMA public FROM PUBLIC;
           """)
        db('pg_restore -U "$POSTGRES_USER" --role="$1" -d "$2" '
           '--exit-on-error --single-transaction --no-owner --no-acl', owner, name, stdin=stream)
    db('psql -X -U "$POSTGRES_USER" -d "$1" -v ON_ERROR_STOP=1', name, text=True, input="""
        SELECT (SELECT count(*) FROM users) AS users, (SELECT count(*) FROM courses) AS courses,
               (SELECT count(*) FROM lessons) AS lessons, (SELECT count(*) FROM exercises) AS exercises,
               (SELECT count(*) FROM flyway_schema_history WHERE success) AS migrations;
    """)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--project", default="languageapp-release")
    parser.add_argument("--env-file", type=Path, default=ROOT / ".env.release")
    commands = parser.add_subparsers(dest="action", required=True)
    commands.add_parser("backup").add_argument("directory", type=Path)
    commands.add_parser("restore-check").add_argument("archive", type=Path)
    args = parser.parse_args()
    compose = ["docker", "compose", "-p", args.project, "--env-file", str(args.env_file.resolve()),
               "-f", "docker-compose.yml", "-f", "docker-compose.release.yml", "exec", "-T", "db"]

    def db(command, *parameters, **options):
        return subprocess.run([*compose, "sh", "-ec", command, "backup", *parameters],
                              check=True, cwd=ROOT, **options)

    if args.action == "backup":
        backup(db, args.directory.resolve())
    else:
        restore(db, args.archive.resolve())


if __name__ == "__main__":
    main()
