"""Check release inputs using Compose interpolation. Never print configuration values."""
import argparse
import base64
import ipaddress
import re
import subprocess
from pathlib import Path
from urllib.parse import urlsplit


ROOT = Path(__file__).resolve().parents[1]


def invalid_fields(values):
    required = """
        DB_NAME DB_USER DB_PASSWORD APP_DB_USER APP_DB_PASSWORD MIGRATION_DB_USER MIGRATION_DB_PASSWORD JWT_SECRET
        APP_TOTP_KEY MAIL_OUTBOX_KEY APP_BOOTSTRAP_SEED_VERSION FRONTEND_URL
        RELEASE_INGRESS_NETWORK RELEASE_TRUSTED_PROXY_ADDRESS SMTP_HOST SMTP_PORT
        SMTP_FROM_ADDRESS SMTP_USERNAME SMTP_PASSWORD CLOUDINARY_URL GOOGLE_TRANSLATE_API_KEY
        GOOGLE_CLIENT_ID GOOGLE_CLIENT_SECRET DISCORD_CLIENT_ID DISCORD_CLIENT_SECRET
        VITE_APP_SECURITY_EXERCISE_SALT
    """.split()
    errors = {name for name in required if not values.get(name, "").strip()}
    if values.get("APP_BOOTSTRAP_SEED_VERSION") != "2":
        errors.add("APP_BOOTSTRAP_SEED_VERSION")
    reserved = {"postgres", "root", "admin", "app_user", "languageapp_user", "languageapp_runtime",
                "bootstrap_admin", "app_runtime", "public"}
    roles = ("DB_USER", "APP_DB_USER", "MIGRATION_DB_USER")
    for name in roles:
        role = values.get(name, "")
        if not re.fullmatch(r"[a-z_][a-z0-9_]{0,62}", role) or role.startswith("pg_") or role in reserved:
            errors.add(name)
        if any(role == values.get(other) for other in roles if name != other):
            errors.add(name)
    if not re.fullmatch(r"[a-z_][a-z0-9_]{0,62}", values.get("DB_NAME", "")) or values.get("DB_NAME") in {
        "postgres", "template0", "template1"
    }:
        errors.add("DB_NAME")
    for name in ("DB_PASSWORD", "APP_DB_PASSWORD", "MIGRATION_DB_PASSWORD"):
        if len(values.get(name, "").strip()) < 32:
            errors.add(name)
    keys = ["DB_PASSWORD", "APP_DB_PASSWORD", "MIGRATION_DB_PASSWORD", "JWT_SECRET", "APP_TOTP_KEY", "MAIL_OUTBOX_KEY"]
    if values.get("MAIL_OUTBOX_PREVIOUS_KEY"):
        keys.append("MAIL_OUTBOX_PREVIOUS_KEY")
    # These build arguments are available to every visitor. Reject accidental secret reuse.
    sensitive = keys + ["GOOGLE_CLIENT_SECRET", "DISCORD_CLIENT_SECRET", "GOOGLE_TRANSLATE_API_KEY",
                        "CLOUDINARY_URL", "SMTP_PASSWORD"]
    for field in ("FRONTEND_URL", "VITE_APP_SECURITY_EXERCISE_SALT"):
        public = values.get(field, "")
        if any(values.get(key) and values[key] in public for key in sensitive):
            errors.add(field)
    for name in keys:
        value = values.get(name, "")
        if any(value == values.get(other) for other in keys if other != name):
            errors.add(name)
        if name.endswith("_PASSWORD"):
            continue
        try:
            size = len(base64.b64decode(value, validate=True))
            if size < 32 or (name != "JWT_SECRET" and size != 32):
                errors.add(name)
        except ValueError:
            errors.add(name)
    try:
        origin = urlsplit(values.get("FRONTEND_URL", ""))
        if (origin.scheme != "https" or not origin.hostname or origin.username is not None
                or origin.path or origin.query or origin.fragment or origin.port == 0
                or origin.hostname == "localhost" or origin.hostname.endswith((".localhost", ".test", ".invalid"))
                or origin.hostname in ("127.0.0.1", "::1")):
            errors.add("FRONTEND_URL")
    except ValueError:
        errors.add("FRONTEND_URL")
    try:
        proxy = ipaddress.ip_address(values.get("RELEASE_TRUSTED_PROXY_ADDRESS", ""))
        if proxy.is_loopback or proxy.is_unspecified or proxy.is_multicast:
            errors.add("RELEASE_TRUSTED_PROXY_ADDRESS")
    except ValueError:
        errors.add("RELEASE_TRUSTED_PROXY_ADDRESS")
    if values.get("SMTP_HOST", "").lower() in ("localhost", "127.0.0.1", "sandbox.smtp.mailtrap.io"):
        errors.add("SMTP_HOST")
    if not re.fullmatch(r"[^@\s]+@[^@\s]+\.[^@\s]+", values.get("SMTP_FROM_ADDRESS", "")):
        errors.add("SMTP_FROM_ADDRESS")
    port = values.get("SMTP_PORT", "")
    if not re.fullmatch(r"[0-9]{1,5}", port) or not 1 <= int(port) <= 65535:
        errors.add("SMTP_PORT")
    if not re.fullmatch(r"cloudinary://[^:/\s]+:[^@\s]+@[^/\s]+", values.get("CLOUDINARY_URL", "")):
        errors.add("CLOUDINARY_URL")
    return sorted(errors)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--env-file", type=Path, default=ROOT / ".env.release")
    args = parser.parse_args()
    compose = ["docker", "compose", "-p", "languageapp-release", "--env-file", str(args.env_file.resolve())]
    # Resolve quoted values and shell overrides even when the real overlay requires missing inputs.
    result = subprocess.run(compose + ["-f", "-", "config", "--environment"], cwd=ROOT,
                            input="services: {}\n", capture_output=True, text=True, encoding="utf-8")
    if result.returncode:
        raise SystemExit("Cannot read the release environment with Docker Compose.")
    values = dict(line.split("=", 1) for line in result.stdout.splitlines() if "=" in line)
    errors = invalid_fields(values)
    if errors:
        raise SystemExit("Missing or invalid release settings: " + ", ".join(errors))
    result = subprocess.run(compose + ["-f", "docker-compose.yml", "-f", "docker-compose.release.yml",
                                      "config", "--quiet"], cwd=ROOT, capture_output=True)
    if result.returncode:
        raise SystemExit("Invalid release Compose configuration.")
    print("Release configuration passed local checks. External credentials still require live verification.")


if __name__ == "__main__":
    main()
