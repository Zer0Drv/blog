"""Disposable nginx/Docker DNS-change regression. Never accesses production containers."""
import importlib.util
import json
import urllib.request
from pathlib import Path
import subprocess
import time
import uuid
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("backup", Path(__file__).with_name("local-backup.py"))
backup = importlib.util.module_from_spec(spec)
spec.loader.exec_module(backup)

worker_spec = importlib.util.spec_from_file_location("restart_worker", Path(__file__).with_name("application-restart-worker.py"))
worker = importlib.util.module_from_spec(worker_spec)
worker_spec.loader.exec_module(worker)


def verify_worker_restart(root, upstream):
    """Exercise the real worker against this disposable container, never blog-backend."""
    operations = root / "operations"
    (operations / "request").mkdir(parents=True)
    job = str(uuid.uuid4())
    (operations / "request" / "request.json").write_text(json.dumps({
        "id": job, "operator": 7, "instance": "fixture-before", "requestedAt": "fixture"
    }))
    before = json.loads(docker("inspect", upstream))[0]["State"]["StartedAt"]
    original_run = subprocess.run
    calls = []

    def isolated_restart(args, **kwargs):
        if args[:2] == ["docker", "restart"]:
            assert args == ["docker", "restart", "--time", "30", "blog-backend"]
            calls.append(args)
            return original_run([*args[:-1], upstream], **kwargs)
        # Other calls in this harness must never target the production application.
        assert "blog-backend" not in args and "blog-gateway" not in args
        return original_run(args, **kwargs)

    def ready(name):
        assert name == "blog-backend"
        backup.wait_ready(upstream)

    with patch.object(worker.subprocess, "run", side_effect=isolated_restart), \
            patch.object(worker.backup, "wait_ready", side_effect=ready), \
            patch.object(worker.backup, "recover_gateway", side_effect=backup.recover_gateway):
        worker.process(operations, root / "deployment.lock")
        worker.process(operations, root / "deployment.lock")  # no request, no second restart
    report = json.loads((operations / (job + ".json")).read_text())
    after = json.loads(docker("inspect", upstream))[0]["State"]["StartedAt"]
    assert report["state"] == "RECOVERED" and before != after and len(calls) == 1
    assert report["operator"] == 7 and report["previousInstance"] == "fixture-before"
    assert not (operations / "request").exists() and not (root / "deployment.lock").exists()
    backup.verify_gateway()
    return {"state": report["state"], "containerRestarted": before != after,
            "restartCount": len(calls), "gatewayChecks": report["gatewayChecks"]}


def docker(*args):
    return subprocess.check_output(["docker", *args], stderr=subprocess.PIPE, timeout=90).decode().strip()


def wait_for_gateway(origin):
    for attempt in range(30):
        try:
            return backup.verify_gateway(origin)
        except Exception:
            if attempt == 29:
                raise
            time.sleep(1)


def verify_forwarding(origin):
    # The disposable upstream echoes only synthetic test metadata.
    for path in ("/api/site/config", "/uploads/example", "/ws", "/actuator/health", "/article/1"):
        request = urllib.request.Request(origin + path, headers={
            "X-Forwarded-For": "192.0.2.1", "X-Real-IP": "192.0.2.2",
            "Forwarded": "for=192.0.2.3", "X-Request-Id": "client-id",
        })
        with urllib.request.urlopen(request, timeout=5) as response:
            headers = response.headers
            assert headers["Seen-Client"] and headers["Seen-Client"] == headers["Seen-Real-IP"]
            assert "," not in headers["Seen-Client"] and "192.0.2." not in headers["Seen-Client"]
            assert headers["Seen-Forwarded"] is None
            assert headers["Seen-Request-Id"] and headers["Seen-Request-Id"] != "client-id"


def main():
    prefix = "blog-gateway-it-" + uuid.uuid4().hex[:10]
    root = Path("target", prefix).resolve()
    files = root / "www"
    (files / "blog-frontend" / "assets").mkdir(parents=True)
    (files / "site").mkdir()
    html = '<html><div id="app"></div><script type="module" src="/assets/app.js"></script></html>'
    (files / "blog-frontend" / "index.html").write_text(html)
    (files / "blog-frontend" / "assets" / "app.js").write_text('export {};')
    (files / "blog-frontend" / "release.json").write_text(json.dumps({"schemaVersion":1,"sha":"0"*40}))
    (files / "site" / "config").write_text('{"code":"200","data":{"site.name":"Fixture"}}')
    (files / "articles").write_text('{"code":"200","data":{"records":[{"id":1}]}}')
    (root / "upstream.conf").write_text("""
        server {
            listen 9000;
            listen 8082;
            root /usr/share/nginx/html;
            add_header Seen-Client $http_x_forwarded_for;
            add_header Seen-Real-IP $http_x_real_ip;
            add_header Seen-Forwarded $http_forwarded;
            add_header Seen-Request-Id $http_x_request_id;
            location = /site/config { default_type application/json; }
            location = /articles { default_type application/json; }
            location = /article/1 { default_type text/html; alias /usr/share/nginx/html/blog-frontend/index.html; }
            location /uploads/ { return 200 "upload"; }
            location = /ws { return 200 "ws"; }
            location = /actuator/health { return 200 "up"; }
        }
    """)
    template = Path(__file__).resolve().with_name("nginx.conf")
    upstream, gateway, blocker = prefix+"-upstream", prefix+"-gateway", prefix+"-blocker"
    containers = []
    created_network = False
    try:
        docker("network", "create", prefix); created_network = True
        def start_upstream():
            docker("run", "-d", "--name", upstream, "--network", prefix, "--network-alias", "minio", "--network-alias", "backend",
                   "--health-cmd", "wget -Y off -q -O /dev/null http://127.0.0.1:9000/blog-frontend/index.html || exit 1", "--health-interval", "1s", "--health-retries", "30",
                   "-v", str(files)+":/usr/share/nginx/html:ro", "-v", str(root/"upstream.conf")+":/etc/nginx/conf.d/default.conf:ro", "nginx:1.29-alpine")
            if upstream not in containers: containers.append(upstream)
        start_upstream()
        old = json.loads(docker("inspect", upstream))[0]["NetworkSettings"]["Networks"][prefix]["IPAddress"]
        docker("run", "-d", "--name", gateway, "--network", prefix, "-p", "127.0.0.1::80",
               "-e", "BLOG_BACKEND_UPSTREAM=backend:8082 resolve", "-e", "NGINX_ENVSUBST_FILTER=^BLOG_BACKEND_UPSTREAM$",
               "-v", str(template)+":/etc/nginx/templates/default.conf.template:ro", "nginx:1.29-alpine")
        containers.append(gateway)
        port = json.loads(docker("inspect", gateway))[0]["NetworkSettings"]["Ports"]["80/tcp"][0]["HostPort"]
        origin = "http://127.0.0.1:"+port
        wait_for_gateway(origin)
        verify_forwarding(origin)
        docker("rm", "-f", upstream)
        docker("run", "-d", "--name", blocker, "--network", prefix, "--ip", old, "nginx:1.29-alpine", "sleep", "300")
        containers.append(blocker)
        try: backup.verify_gateway(origin)
        except Exception: reproduced = True
        else: raise AssertionError("Offline upstream must fail the smoke test")
        start_upstream()
        new = json.loads(docker("inspect", upstream))[0]["NetworkSettings"]["Networks"][prefix]["IPAddress"]
        assert old != new
        # Both backend and MinIO must follow Docker DNS, even without an explicit reload.
        dns_checks = wait_for_gateway(origin)
        verify_forwarding(origin)
        original_command, original_smoke = backup.command, backup.verify_gateway
        backup.command = lambda args, **kw: original_command([gateway if value == "blog-gateway" else value for value in args], **kw)
        backup.verify_gateway = lambda: original_smoke(origin)
        checks = backup.recover_gateway()
        report = {"oldIp":old,"newIp":new,"failureReproduced":reproduced,"recoveryChecks":checks,
                  "dnsRecoveryChecks":dns_checks,"forwardingVerified":True,"ok":True}
        report["workerRestart"] = verify_worker_restart(root, upstream)
        (root / "report.json").write_text(json.dumps(report,indent=2))
        print(json.dumps(report))
    finally:
        for container in reversed(containers):
            try: docker("rm", "-f", container)
            except subprocess.CalledProcessError: pass
        if created_network: docker("network", "rm", prefix)


if __name__ == "__main__": main()
