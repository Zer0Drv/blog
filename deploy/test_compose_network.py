"""Validate resolved development and production Compose without accessing a real .env or starting services."""
import json
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import unittest


class ComposeNetworkTest(unittest.TestCase):
    def config(self, production, password):
        base = Path(__file__).resolve().parents[1]
        with TemporaryDirectory() as directory:
            Path(directory, ".env").touch()
            command = ["docker", "compose"]
            for name in ["docker-compose.yml", *(["docker-compose.prod.yml"] if production else [])]:
                Path(directory, name).write_bytes((base / name).read_bytes())
                command.extend(["-f", name])
            return subprocess.run([*command, "config", "--format", "json"], cwd=directory,
                                  env=dict(os.environ, REDIS_PASSWORD=password, DB_PASSWORD="fixture",
                                           MINIO_ACCESS_KEY="fixture", MINIO_SECRET_KEY="fixture"),
                                  capture_output=True, text=True)

    def test_redis_password_is_mandatory(self):
        result = self.config(False, "")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("REDIS_PASSWORD", result.stderr)

    def test_only_gateway_is_public_and_runtime_settings_match(self):
        for production in [False, True]:
            with self.subTest(production=production):
                result = self.config(production, "fixture")
                self.assertEqual(0, result.returncode, result.stderr)
                services = json.loads(result.stdout)["services"]
                for name, service in services.items():
                    if name != "gateway":
                        for port in service.get("ports", []):
                            self.assertEqual("127.0.0.1", port["host_ip"], name)
                redis = services["redis"]
                self.assertEqual("fixture", redis["environment"]["REDIS_PASSWORD"])
                self.assertIn("--requirepass", redis["command"][-1])
                self.assertIn("REDISCLI_AUTH", redis["healthcheck"]["test"][-1])
                gateway = services["gateway"]
                expected = "backend:8082 resolve" if production else "host.docker.internal:8082"
                self.assertEqual(expected, gateway["environment"]["BLOG_BACKEND_UPSTREAM"])
                if production:
                    backend = services["backend"]
                    self.assertEqual("8082", backend["ports"][0]["published"])
                    self.assertEqual("fixture", backend["environment"]["SPRING_DATA_REDIS_PASSWORD"])
