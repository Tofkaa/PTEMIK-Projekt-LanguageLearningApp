"""Validate the resolved base/dev network and resource budgets with synthetic environment values only."""

import argparse
import base64
import json
import os
import secrets
import subprocess
import tempfile
from pathlib import Path
import quality_gate as q


def check():
    values = {
        "DB_USER": "bootstrap_admin",
        "DB_PASSWORD": secrets.token_urlsafe(40),
        "DB_NAME": "runtime_fixture",
        "APP_DB_USER": "app_runtime",
        "MIGRATION_DB_USER": "schema_owner",
        "MIGRATION_DB_PASSWORD": secrets.token_urlsafe(40),
        "APP_DB_PASSWORD": secrets.token_urlsafe(40),
        "APP_DB_CONNECTION_LIMIT": "16",
        "APP_DB_POOL_MAX": "12",
        "JWT_SECRET": base64.b64encode(secrets.token_bytes(48)).decode(),
        "MAIL_OUTBOX_KEY": base64.b64encode(secrets.token_bytes(32)).decode(),
        "APP_TOTP_KEY": base64.b64encode(secrets.token_bytes(32)).decode(),
        "APP_BOOTSTRAP_SEED_VERSION": "2",
        "SMTP_HOST": "127.0.0.1",
        "SMTP_PORT": "9",
        "SMTP_USERNAME": "fixture",
        "SMTP_PASSWORD": secrets.token_urlsafe(32),
        "SMTP_FROM_ADDRESS": "sender@example.test",
        "RELEASE_INGRESS_NETWORK": "languageapp-release-fixture-ingress",
        "RELEASE_TRUSTED_PROXY_ADDRESS": "192.0.2.9",
        "FRONTEND_URL": "https://localhost",
        "CLOUDINARY_URL": "cloudinary://fixture:fixture@example",
        "GOOGLE_CLIENT_ID": "fixture",
        "GOOGLE_CLIENT_SECRET": "fixture",
        "DISCORD_CLIENT_ID": "fixture",
        "DISCORD_CLIENT_SECRET": "fixture",
        "VITE_APP_SECURITY_EXERCISE_SALT": "public-fixture",
    }
    with tempfile.TemporaryDirectory(prefix="languageapp-r27-compose-") as directory:
        temporary = Path(directory).resolve()
        assert temporary.is_relative_to(Path(tempfile.gettempdir()).resolve())
        envfile = temporary / "fixture.env"
        envfile.write_text("".join(k + "=" + v + "\n" for k, v in values.items()), encoding="utf-8")

        def config(dev=False, release=False, tunnel=False):
            args = [
                "docker",
                "compose",
                "--project-directory",
                str(q.ROOT),
                "--env-file",
                str(envfile),
                "-f",
                str(q.ROOT / "docker-compose.yml"),
            ]
            if dev:
                args += ["-f", str(q.ROOT / "docker-compose.dev.yml")]
            if release:
                args += ["-p", "languageapp-release-check", "-f", str(q.ROOT / "docker-compose.release.yml")]
            if tunnel:
                args += ["-f", str(q.ROOT / "docker-compose.tunnel.yml"), "--profile", "tunnel"]
            result = subprocess.run(
                args + ["config", "--format", "json"],
                cwd=q.ROOT,
                env=q.child_environment(),
                text=True,
                capture_output=True,
                check=True,
            )
            return json.loads(result.stdout)

        base = config()
        dev = config(True)
        release = config(release=True)
        release_services = release["services"]
        tunneled = config(release=True, tunnel=True)["services"]
        connector = tunneled["cloudflared"]
        assert connector["image"] == "languageapp-release-check-cloudflared"
        assert Path(connector["build"]["context"]).resolve() == (q.ROOT / "tunnel").resolve()
        assert connector["pull_policy"] == "never"
        assert set(connector["networks"]) == {"ingress"}
        assert connector["networks"]["ingress"]["ipv4_address"] == values["RELEASE_TRUSTED_PROXY_ADDRESS"]
        assert connector["read_only"] and not connector.get("environment")
        assert connector["secrets"][0]["source"] == "tunnel_token"
        assert "--token-file" in connector["command"]
        assert not any(service.get("ports") for service in tunneled.values())
        assert all(not tunneled[name].get("secrets") for name in release_services)
        assert {k for k, v in tunneled.items() if "ingress" in v["networks"]} == {"frontend", "cloudflared"}
        migration = release_services["migrate"]
        assert set(migration["networks"]) == {"data"}
        assert migration["command"] == ["--migrate-only"]
        assert migration["environment"]["SPRING_DATASOURCE_PASSWORD"] == values["MIGRATION_DB_PASSWORD"]
        assert release_services["backend"]["depends_on"]["migrate"]["condition"] == "service_completed_successfully"
        assert release_services["backend"]["environment"]["APP_DATABASE_VALIDATE_ONLY"] == "true"
        for service in ("backend", "frontend"):
            for key in ("DB_PASSWORD", "MIGRATION_DB_PASSWORD"):
                assert values[key] not in json.dumps(release_services[service])
        assert release_services["db"]["environment"]["POSTGRES_USER"] == values["DB_USER"]
        assert release_services["db-bootstrap"]["environment"]["POSTGRES_APP_USER"] == values["APP_DB_USER"]
        assert release_services["backend"]["environment"]["SPRING_DATASOURCE_USERNAME"] == values["APP_DB_USER"]
        assert release["networks"]["data"]["internal"]
        assert set(release_services["frontend"]["build"]["args"]) == {
            "VITE_OAUTH_AUTHORIZATION_BASE_URL", "VITE_APP_SECURITY_EXERCISE_SALT"
        }
        assert set(release_services["frontend"]["environment"]) == {"RELEASE_TRUSTED_PROXY_ADDRESS"}
        assert all(not service.get("ports") and not service.get("container_name") for service in release_services.values())
        assert not release_services["frontend"].get("volumes")
        assert release_services["frontend"]["build"]["target"] == "release"
        assert release_services["frontend"]["image"] == "languageapp-release-check-frontend"
        assert release_services["frontend"]["networks"]["ingress"]["aliases"] == ["languageapp-release-check-frontend"]
        assert set(release_services["frontend"]["networks"]) == {"edge", "ingress"}
        assert set(release_services["backend"]["networks"]) == {"edge", "data"}
        assert set(release_services["db"]["networks"]) == {"data"}
        assert release["networks"]["ingress"]["external"]
        assert release["volumes"]["postgres_data"]["name"] == "languageapp-release-check_postgres_data"
        assert release_services["backend"]["environment"]["OAUTH_AUTHORIZATION_BASE_URL"] == values["FRONTEND_URL"]
        assert release_services["backend"]["environment"]["APP_BOOTSTRAP_SEED_VERSION"] == "2"
        assert release_services["backend"]["environment"]["APP_TOTP_KEY"] == values["APP_TOTP_KEY"]
        assert release_services["frontend"]["build"]["args"]["VITE_OAUTH_AUTHORIZATION_BASE_URL"] == values["FRONTEND_URL"]
        services = base["services"]
        assert services["backend"]["environment"]["SMTP_FROM_ADDRESS"] == "sender@example.test"
        assert dev["services"]["backend"]["environment"]["SMTP_FROM_ADDRESS"] == "sender@example.test"
        assert not services["db"].get("ports") and not services["backend"].get("ports")
        assert {p["target"] for p in services["frontend"]["ports"]} == {80, 443}
        assert (
            base["networks"]["data"]["internal"]
            and set(services["db"]["networks"]) == {"data"}
            and set(services["frontend"]["networks"]) == {"edge"}
        )
        assert set(services["backend"]["networks"]) == {"data", "edge"} and set(
            services["db-bootstrap"]["networks"]
        ) == {"data"}
        assert (
            services["backend"]["depends_on"]["db-bootstrap"]["condition"] == "service_completed_successfully"
        )
        assert services["frontend"]["depends_on"]["backend"]["condition"] == "service_healthy"
        assert services["db"]["healthcheck"]["test"][0] == "CMD-SHELL"
        assert services["backend"]["read_only"] and "ALL" in services["backend"]["cap_drop"]
        assert (
            int(services["backend"]["mem_limit"]) == 1536 * 1024 * 1024
            and float(services["backend"]["cpus"]) == 2
            and int(services["backend"]["pids_limit"]) == 256
        )
        assert (
            int(services["db"]["mem_limit"]) == 768 * 1024 * 1024
            and int(services["frontend"]["mem_limit"]) == 256 * 1024 * 1024
        )
        assert (
            services["backend"]["environment"]["SPRING_DATASOURCE_USERNAME"]
            != services["db"]["environment"]["POSTGRES_USER"]
        )
        assert (
            services["backend"]["environment"]["SPRING_DATASOURCE_PASSWORD"]
            != services["db"]["environment"]["POSTGRES_PASSWORD"]
        )
        assert services["backend"]["environment"]["JWT_ACCESS_TOKEN_TTL_MS"] == "900000"
        assert dev["services"]["backend"]["environment"]["JWT_ACCESS_TOKEN_TTL_MS"] == "900000"
        assert int(services["backend"]["environment"]["APP_DB_POOL_MAX"]) + 3 <= int(
            services["db-bootstrap"]["environment"]["POSTGRES_APP_CONNECTION_LIMIT"]
        )
        for name, target in [("db", 5432), ("backend", 8080)]:
            ports = dev["services"][name]["ports"]
            assert len(ports) == 1 and ports[0]["host_ip"] == "127.0.0.1" and ports[0]["target"] == target
        assert services["backend"]["environment"]["OAUTH_AUTHORIZATION_BASE_URL"] == "https://localhost"
        assert (
            dev["services"]["backend"]["environment"]["OAUTH_AUTHORIZATION_BASE_URL"]
            == "http://localhost:8080"
        )
        assert (
            services["frontend"]["build"]["args"]["VITE_OAUTH_AUTHORIZATION_BASE_URL"] == "https://localhost"
        )
        assert (
            dev["services"]["frontend"]["build"]["args"]["VITE_OAUTH_AUTHORIZATION_BASE_URL"]
            == "http://localhost:8080"
        )
        values["JWT_ACCESS_TOKEN_TTL_MS"] = "60000"
        envfile.write_text("".join(k + "=" + v + "\n" for k, v in values.items()), encoding="utf-8")
        assert config()["services"]["backend"]["environment"]["JWT_ACCESS_TOKEN_TTL_MS"] == "60000"
        values["JWT_ACCESS_TOKEN_TTL_MS"] = ""
        envfile.write_text("".join(k + "=" + v + "\n" for k, v in values.items()), encoding="utf-8")
        assert config()["services"]["backend"]["environment"]["JWT_ACCESS_TOKEN_TTL_MS"] == ""
    return {
        "base": "only HTTP redirect/HTTPS ports published",
        "dev": "database/backend on loopback only",
        "databaseNetwork": "internal, inaccessible to the edge service",
        "bootstrapDependency": "completion required before backend; readiness required before frontend",
        "backendBudget": {
            "memoryBytes": 1536 * 1024 * 1024,
            "cpus": 2,
            "pids": 256,
            "pool": 12,
            "roleConnections": 16,
        },
        "checks": "passed",
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    report = check()
    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(report, indent=2), encoding="utf-8")
    print("R27 resolved Compose network/resource/credential separation checks passed")
