"""Create or verify an independently retained digest of a LanguageApp audit prefix."""

import argparse
from datetime import datetime
import hashlib
import hmac
import json
import os
from pathlib import Path
import re
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[1]
ALGORITHM = "sha256-pg-jsonb-blocks-v1"
HEX = re.compile(r"[0-9a-f]{64}")
LABEL = re.compile(r"[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}")
MAX_EVENT_NUMBER = 2**63 - 1
DATABASE_DIGEST = "encode(sha256(convert_to(current_database(), 'UTF8')), 'hex')"


class IntegrityError(ValueError):
    """An operator-facing failure that contains no database diagnostics or row data."""


def psql(container, statement):
    if not LABEL.fullmatch(container):
        raise IntegrityError("Invalid Docker container name or ID.")
    command = [
        "docker", "exec", "-i", container, "sh", "-ec",
        'export PGPASSWORD="$POSTGRES_PASSWORD"; '
        'exec psql -X -qAt -w -h 127.0.0.1 -U "$POSTGRES_USER" '
        '-d "${POSTGRES_DB:-$POSTGRES_USER}" -v ON_ERROR_STOP=1',
    ]
    try:
        result = subprocess.run(command, input=statement, encoding="utf-8",
                                stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=90, check=True)
        return [json.loads(line) for line in result.stdout.splitlines()]
    except (OSError, UnicodeError, subprocess.SubprocessError, json.JSONDecodeError):
        raise IntegrityError(
            "The audit query failed. Check the selected database, audit migration and lock availability."
        ) from None


def capture_boundary(container):
    # SHARE waits for earlier inserts and holds later ones only while the indexed max is read.
    rows = psql(container, f"""
        BEGIN;
        SET LOCAL search_path = pg_catalog;
        SET LOCAL lock_timeout = '5s';
        SET LOCAL statement_timeout = '10s';
        LOCK TABLE public.audit_events IN SHARE MODE;
        SELECT json_build_object('database', {DATABASE_DIGEST},
            'cutoff', coalesce((select max(event_number) from public.audit_events), 0),
            'captured_at', to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'));
        COMMIT;
    """)
    if len(rows) != 1 or not valid_boundary(rows[0]):
        raise IntegrityError("The database did not provide a valid audit boundary.")
    return rows[0]


def digest_query(cutoff):
    if not valid_cutoff(cutoff):
        raise IntegrityError("Invalid audit cutoff.")
    # Fixed-size row digests limit each aggregate to at most 1024 rows. The outer
    # aggregate keeps just one digest per occupied block and never returns raw rows.
    return f"""
        WITH blocks AS (
            SELECT (event_number - 1) / 1024 AS block, count(*) AS row_count,
                encode(sha256(convert_to(string_agg(
                    encode(sha256(convert_to(jsonb_build_array(
                        event_number, event_id, occurred_at, actor_id, actor_system, subject_id, action,
                        object_type, object_id, outcome, before_state, after_state, reason
                    )::text, 'UTF8')), 'hex'),
                    '' ORDER BY event_number
                ), 'UTF8')), 'hex') AS block_digest
            FROM public.audit_events
            WHERE event_number <= {cutoff}
            GROUP BY (event_number - 1) / 1024
        )
        SELECT json_build_object('database', {DATABASE_DIGEST},
            'rows', coalesce(sum(row_count), 0),
            'digest', encode(sha256(convert_to(
                coalesce(string_agg(block_digest, '' ORDER BY block), ''), 'UTF8'
            )), 'hex'))
        FROM blocks;
    """


def snapshot(container, cutoffs):
    queries = "\n".join(digest_query(cutoff) for cutoff in cutoffs)
    rows = psql(container, f"""
        BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
        SET LOCAL search_path = pg_catalog;
        SET LOCAL TimeZone = 'UTC';
        SET LOCAL DateStyle = 'ISO, YMD';
        SET LOCAL lock_timeout = '5s';
        SET LOCAL statement_timeout = '30s';
        {queries}
        COMMIT;
    """)
    if len(rows) != len(cutoffs) or any(
        not valid_digest(row, cutoff) for row, cutoff in zip(rows, cutoffs)
    ):
        raise IntegrityError("The database returned invalid audit digests.")
    return rows


def valid_cutoff(value):
    return type(value) is int and 0 <= value <= MAX_EVENT_NUMBER


def valid_hex(value):
    return isinstance(value, str) and HEX.fullmatch(value) is not None


def valid_boundary(value):
    if not isinstance(value, dict) or not valid_hex(value.get("database")) or not valid_cutoff(value.get("cutoff")):
        return False
    timestamp = value.get("captured_at")
    if not isinstance(timestamp, str) or not timestamp.endswith("Z"):
        return False
    try:
        datetime.fromisoformat(timestamp)
    except ValueError:
        return False
    return True


def valid_digest(value, cutoff):
    return (
        isinstance(value, dict) and valid_hex(value.get("database")) and valid_hex(value.get("digest"))
        and valid_cutoff(value.get("rows")) and value["rows"] <= cutoff
    )


def read_checkpoint(path, scope):
    try:
        with path.open("rb") as source:
            raw = source.read(8193)
        if len(raw) > 8192:
            raise ValueError("Checkpoint too large")
        value = json.loads(raw)
    except (OSError, UnicodeError, ValueError):
        raise IntegrityError("The external checkpoint is missing or invalid.") from None
    if (
        not valid_boundary(value) or not valid_digest(value, value["cutoff"])
        or value.get("algorithm") != ALGORITHM or value.get("scope") != scope
        or "previous_sha256" not in value
        or (value["previous_sha256"] is not None and not valid_hex(value["previous_sha256"]))
    ):
        raise IntegrityError("The checkpoint format or installation label does not match.")
    return value, hashlib.sha256(raw).hexdigest()


def require_match(checkpoint, digest):
    if (
        checkpoint["database"] != digest["database"] or checkpoint["rows"] != digest["rows"]
        or not hmac.compare_digest(checkpoint["digest"], digest["digest"])
    ):
        raise IntegrityError("Audit integrity mismatch in the checkpointed prefix.")


def create_checkpoint(container, scope, path, previous_path):
    previous, previous_hash = read_checkpoint(previous_path, scope) if previous_path else (None, None)
    boundary = capture_boundary(container)
    cutoff = boundary["cutoff"]
    if previous and (previous["database"] != boundary["database"] or previous["cutoff"] > cutoff):
        raise IntegrityError("The database or audit boundary does not match the previous checkpoint.")
    cutoffs = [previous["cutoff"], cutoff] if previous else [cutoff]
    digests = snapshot(container, cutoffs)
    if previous:
        require_match(previous, digests[0])
    if digests[-1]["database"] != boundary["database"]:
        raise IntegrityError("The database changed while taking the checkpoint.")
    checkpoint = {
        "algorithm": ALGORITHM, "scope": scope, **boundary, **digests[-1],
        "previous_sha256": previous_hash,
    }
    try:
        # Exclusive creation avoids overwriting any earlier manifest or following a final symlink.
        with path.open("x", encoding="utf-8", newline="\n") as target:
            json.dump(checkpoint, target, sort_keys=True, indent=2)
            target.write("\n")
            target.flush()
            os.fsync(target.fileno())
    except OSError:
        raise IntegrityError("Cannot write a new external checkpoint. Existing files are preserved.") from None


def external_path(path):
    if not path.is_absolute():
        raise IntegrityError("Use an absolute path in the independently controlled checkpoint storage.")
    if path.resolve().is_relative_to(ROOT) or path.parent.resolve().is_relative_to(ROOT):
        raise IntegrityError("Checkpoint storage must be outside the repository.")
    return path


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--container", required=True, help="Docker database container name or ID")
    parser.add_argument("--scope", required=True, help="Stable label unique to this installation")
    commands = parser.add_subparsers(dest="command", required=True)
    create = commands.add_parser("checkpoint")
    create.add_argument("file", type=Path, help="New checkpoint file in trusted external storage")
    source = create.add_mutually_exclusive_group(required=True)
    source.add_argument("--initialize", action="store_true", help="Explicitly begin a new checkpoint history")
    source.add_argument("--previous", type=Path, help="Latest trusted checkpoint file")
    verify = commands.add_parser("verify")
    verify.add_argument("file", type=Path, help="Trusted external checkpoint file")
    args = parser.parse_args(argv)
    try:
        if not LABEL.fullmatch(args.scope):
            raise IntegrityError("Invalid installation label.")
        path = external_path(args.file)
        if args.command == "checkpoint":
            previous = external_path(args.previous) if args.previous else None
            create_checkpoint(args.container, args.scope, path, previous)
            print("Audit checkpoint created.")
        else:
            checkpoint, _ = read_checkpoint(path, args.scope)
            digest, = snapshot(args.container, [checkpoint["cutoff"]])
            require_match(checkpoint, digest)
            print("Checkpointed audit prefix verified.")
    except (IntegrityError, OSError) as failure:
        print(str(failure) if isinstance(failure, IntegrityError) else "External checkpoint storage is unavailable.",
              file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
