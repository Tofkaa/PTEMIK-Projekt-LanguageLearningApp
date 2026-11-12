import contextlib
import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from audit_integrity import ALGORITHM, ROOT, main


class AuditIntegrityTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.boundary = {"database": "a" * 64, "cutoff": 3, "captured_at": "2026-01-02T10:00:00.000000Z"}
        self.digest = {"database": "a" * 64, "rows": 2, "digest": "b" * 64}

    def invoke(self, *args, scope="test"):
        messages = io.StringIO()
        with contextlib.redirect_stdout(messages), contextlib.redirect_stderr(messages):
            code = main(["--container", "fixture", "--scope", scope, *map(str, args)])
        return code, messages.getvalue()

    def test_checkpoint_only_keeps_digest_metadata_and_cannot_be_replaced(self):
        target = self.root / "trusted.json"
        with patch("audit_integrity.capture_boundary", return_value=self.boundary), \
                patch("audit_integrity.snapshot", return_value=[self.digest]):
            self.assertEqual(self.invoke("checkpoint", target, "--initialize")[0], 0)
            contents = target.read_bytes()
            self.assertEqual(json.loads(contents), {
                **self.boundary, **self.digest, "algorithm": ALGORITHM,
                "scope": "test", "previous_sha256": None,
            })
            self.assertEqual(self.invoke("checkpoint", target, "--initialize")[0], 1)
            self.assertEqual(target.read_bytes(), contents)

    def test_missing_malformed_wrong_scope_or_repo_checkpoint_fails_before_query(self):
        target = self.root / "trusted.json"
        with patch("audit_integrity.snapshot") as database:
            self.assertEqual(self.invoke("verify", target)[0], 1)
            target.write_text("{broken", encoding="utf-8")
            self.assertEqual(self.invoke("verify", target)[0], 1)
            target.write_text(json.dumps({
                **self.boundary, **self.digest, "algorithm": ALGORITHM,
                "scope": "another-installation", "previous_sha256": None,
            }), encoding="utf-8")
            self.assertEqual(self.invoke("verify", target)[0], 1)
            self.assertEqual(self.invoke("verify", ROOT / "ignored-checkpoint.json")[0], 1)
            database.assert_not_called()

    def test_query_failures_do_not_print_postgres_diagnostics(self):
        target = self.root / "trusted.json"
        failure = subprocess.CalledProcessError(1, "docker", stderr="sensitive fixture")
        with patch("audit_integrity.subprocess.run", side_effect=failure):
            code, messages = self.invoke("checkpoint", target, "--initialize")
        self.assertEqual(code, 1)
        self.assertNotIn("sensitive fixture", messages)
        self.assertFalse(target.exists())


@unittest.skipUnless(os.environ.get("AUDIT_INTEGRITY_DOCKER_TEST") == "1", "isolated PostgreSQL is opt-in")
class AuditIntegrityPostgresTest(unittest.TestCase):
    def test_detects_edit_deletion_backfill_and_allows_regular_appends(self):
        from quality_gate import DisposablePostgres

        with DisposablePostgres() as database, tempfile.TemporaryDirectory() as folder:
            def sql(statement, target=database):
                target.sql("\\connect app_user\n" + statement)

            def run(*args, target=database):
                messages = io.StringIO()
                with contextlib.redirect_stdout(messages), contextlib.redirect_stderr(messages):
                    code = main(["--container", target.identifier, "--scope", "test",
                                 *map(str, args)])
                return code, messages.getvalue()

            sql((ROOT / "backend/src/main/resources/db/migration/V11__audit_events.sql").read_text(encoding="utf-8"))
            sql("""
                INSERT INTO public.audit_events(action,object_type,outcome,after_state)
                VALUES ('EDIT','LESSON','SUCCEEDED','{"content":"private fixture marker"}');
                SELECT setval(pg_get_serial_sequence('public.audit_events','event_number'), 2);
                INSERT INTO public.audit_events(action,object_type,outcome)
                VALUES ('EDIT','COURSE','SUCCEEDED');
            """)
            first = Path(folder) / "first.json"
            second = Path(folder) / "second.json"
            rejected = Path(folder) / "rejected.json"
            self.assertEqual(run("checkpoint", first, "--initialize")[0], 0)
            initial = first.read_text(encoding="utf-8")
            self.assertNotIn("private fixture marker", initial)
            self.assertEqual(json.loads(initial)["cutoff"], 3)

            sql("INSERT INTO public.audit_events(action,object_type,outcome) VALUES ('UPDATE','COURSE','SUCCEEDED');")
            self.assertEqual(run("verify", first)[0], 0)
            self.assertEqual(run("checkpoint", second, "--previous", first)[0], 0)
            latest = json.loads(second.read_text(encoding="utf-8"))
            self.assertEqual(latest["rows"], 3)

            # Use only the IDs of the two owned test containers and restore into
            # the same database name so that its checkpoint scope is preserved.
            archive = subprocess.run(
                ["docker", "exec", database.identifier, "pg_dump", "-U", "app_user", "-d", "app_user", "-Fc"],
                capture_output=True, check=True, timeout=30,
            ).stdout
            with DisposablePostgres() as restored:
                subprocess.run(
                    ["docker", "exec", "-i", restored.identifier, "pg_restore", "-U", "app_user",
                     "-d", "app_user", "--exit-on-error"],
                    input=archive, capture_output=True, check=True, timeout=30,
                )
                code, messages = run("verify", second, target=restored)
                self.assertEqual(code, 0, messages)
                sql("INSERT INTO public.audit_events(action,object_type,outcome) VALUES ('UPDATE','COURSE','SUCCEEDED');",
                    target=restored)
                after_restore = Path(folder) / "restored.json"
                code, messages = run("checkpoint", after_restore, "--previous", second, target=restored)
                self.assertEqual(code, 0, messages)
                restored_checkpoint = json.loads(after_restore.read_text(encoding="utf-8"))
                self.assertEqual(restored_checkpoint["cutoff"], latest["cutoff"] + 1)
                self.assertEqual(restored_checkpoint["rows"], latest["rows"] + 1)
                self.assertEqual(run("verify", after_restore, target=restored)[0], 0)

            sql("UPDATE public.audit_events SET actor_system='other' WHERE event_number=1;")
            code, messages = run("verify", first)
            self.assertEqual(code, 1)
            self.assertIn("integrity mismatch", messages)
            self.assertEqual(run("checkpoint", rejected, "--previous", second)[0], 1)
            self.assertFalse(rejected.exists())

            sql("UPDATE public.audit_events SET actor_system=NULL WHERE event_number=1;")
            self.assertEqual(run("verify", second)[0], 0)
            sql("DELETE FROM public.audit_events WHERE event_number=4;")
            self.assertEqual(run("verify", second)[0], 1)
            self.assertEqual(run("verify", first)[0], 0)
            sql("""
                INSERT INTO public.audit_events(event_number,action,object_type,outcome) OVERRIDING SYSTEM VALUE
                VALUES (2,'UPDATE','COURSE','SUCCEEDED');
            """)
            self.assertEqual(run("verify", first)[0], 1)


if __name__ == "__main__":
    unittest.main()
