"""Linux CI only. Real Compose stack, throwaway loopback TLS, no provider keys."""
from __future__ import annotations

import http.client
import json
from pathlib import Path
import ssl
import sys
import tempfile
import time
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import cloud_builder as cb


def local_stage(folder, cfg):
    make_stage(folder, {**cfg, "CARCLOUD_DOMAIN": "localhost"})
    path = folder / "docker-compose.yml"
    text = path.read_text()
    assert '"80:80"' in text and '"443:443"' in text
    path.write_text(text.replace('      - "80:80"\n', "").replace('"443:443"', '"127.0.0.1::443"'))
    gateway = folder / "Caddyfile.example"
    gateway.write_text(gateway.read_text().replace("{$CARCLOUD_DOMAIN} {", "localhost {\n    tls internal"))


make_stage = cb.stage_build


def check(folder, password):
    port = int(cb.compose(folder, "port", "caddy", "443").strip().rsplit(":", 1)[1])
    for i in range(20):
        try:
            ca = cb.compose(folder, "exec", "-T", "caddy", "cat",
                            "/data/caddy/pki/authorities/local/root.crt")
            ctx = ssl.create_default_context(cadata=ca)
            break
        except (cb.BuildError, ssl.SSLError):
            time.sleep(1)
    else:
        raise RuntimeError("local CA unavailable")

    def fetch(path, expected, token="", data=None):
        conn = http.client.HTTPSConnection("localhost", port, context=ctx, timeout=6)
        headers = {"Content-Type": "application/json"}
        if token:
            headers["X-CarCloud-Token"] = token
        try:
            conn.request("POST" if data is not None else "GET", path,
                         None if data is None else json.dumps(data), headers)
            resp = conn.getresponse()
            raw = resp.read()
            assert resp.status == expected, (path, resp.status, expected)
            if expected == 200:
                return json.loads(raw)
        finally:
            conn.close()

    for path in ("/auth/verify", "/geo?q=example", "/car/wallpapers/catalog.json"):
        fetch(path, 401)
    token = fetch("/auth/login", 200, data={"username": "driver", "password": password})["token"]
    assert fetch("/voice/ping", 200, token, {})["auth_required"]
    assert fetch("/car/wallpapers/catalog.json", 200, token)["wallpapers"] == []
    fetch("/geo?q=example", 503, token)
    fetch("/auth/logout", 200, token, {})
    fetch("/auth/verify", 401, token)


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as temp:
        root = Path(temp) / "cloud"
        try:
            with patch.object(cb, "preflight"), patch.object(cb, "stage_build", local_stage):
                result = cb.deploy({"domain": "cloud.example.com", "action": "install"}, root)
            check(cb.active_stage(root), result["password"])
            print("Docker Compose, Caddy TLS, login and route guards passed")
        finally:
            stage = cb.active_stage(root)
            if stage:
                cb.compose(stage, "down", "--volumes", timeout=100)
