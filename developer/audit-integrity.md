# Audit checkpoint verification

The audit checkpoint tool compares the structured audit rows in PostgreSQL with a digest kept under independent control. It writes only the installation label, database-name digest, sequence boundary, row count, digest, capture time and the previous manifest's file digest. An audit export serves a separate purpose and contains event data.

## Storage and setup

Choose a stable installation label and an absolute directory on storage administered independently from the PostgreSQL server and application. Give the checkpoint operator permission to create manifests and use storage controls to preserve existing files. Keep the latest trusted manifest and its predecessors in that storage. A Docker volume or a directory accessible to the same database administrator does not provide independent evidence.

Run the tool from a trusted host with Python 3.11 or later and Docker access. It uses the selected PostgreSQL container's configured credentials internally and runs bounded queries. Use the actual database container name and replace the example checkpoint paths with your independent storage paths. Initialize once after migration and after checking that this is the intended installation.

```powershell
python scripts/audit_integrity.py --container language_app_db --scope production checkpoint "X:\LanguageAppAudit\initial.json" --initialize
python scripts/audit_integrity.py --container language_app_db --scope production verify "X:\LanguageAppAudit\initial.json"
python scripts/audit_integrity.py --container language_app_db --scope production checkpoint "X:\LanguageAppAudit\next.json" --previous "X:\LanguageAppAudit\initial.json"
```

Each subsequent checkpoint verifies the previous one before saving the new manifest. Keep filenames unique. Start with one checkpoint per day and verify the matching checkpoint after each restore test. Configure a job failure alert for nonzero exit. A timeout, inaccessible storage, invalid manifest or integrity mismatch all fail verification. Preserve the existing manifests on a failure and investigate before creating further checkpoints. Review the trusted storage's latest file when choosing the previous manifest.

## Evidence and limitations

The tool briefly takes a PostgreSQL SHARE lock to capture the highest committed audit sequence number. The digest includes each event field and its sequence number in a consistent read snapshot. A later event with a higher sequence number can be appended while the old manifest remains valid. Edits, deletions and additions inside a checkpointed prefix change the evidence. Sequence gaps caused by rolled-back transactions are allowed. Keep the identity sequence increasing with its default cache of one and let PostgreSQL assign event numbers.

The check establishes whether the checkpointed rows match the external manifest. Changes made before the first checkpoint or to newer rows before the next checkpoint can become part of the baseline. The check also depends on a trusted PostgreSQL connection and trusted external manifests. It does not prove that the application emitted an event for every business mutation or detect an attacker who controls both the database and checkpoint evidence.

Verify a restored copy in an isolated PostgreSQL container with the original database name and the matching external manifest. The restored database must include the whole checkpointed prefix. Verify around PostgreSQL upgrades because the digest uses PostgreSQL's JSONB text representation. Removing structured audit rows from a checkpointed prefix invalidates verification against its manifest. Coordinate archive verification and any approved purge with the applicable retention policy before deleting rows.

## Test

Run the unit tests with `python -m unittest discover -s scripts -p test_audit_integrity.py`. Set `AUDIT_INTEGRITY_DOCKER_TEST=1` to also check the database queries, append, edit, deletion and backfill against a disposable PostgreSQL container.
