#!/usr/bin/env python3
"""自托管/联调用的最小 mock 服务端（不调用任何第三方云服务）。

- HTTP（默认 8890）：/voice/ping、/voice/understand、/voice/tts、/geo、/car/*
- WebSocket（默认 8891）：/asr，兼容桌面语音识别协议
- 鉴权：传入 --token 或 MOCK_TOKEN 后，全部云端接口（语音、/geo、/car/*、/auth/verify）校验 X-CarCloud-Token
- 返回内容均满足 docs/protocol/ 下的 v1 协议 Schema，用于客户端联调与契约测试
"""
import argparse
import asyncio
import base64
import hashlib
import json
import os
import secrets
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, quote, unquote, urlsplit

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import qr_login

MOCK_APK = b"MOCK-APK-CONTENT-NOT-INSTALLABLE"
MOCK_TOOL = b"MOCK-TOOL-APK-CONTENT"
MOCK_WALLPAPER = b"MOCK-WALLPAPER-PACKAGE-CONTENT"
MOCK_PNG = base64.b64decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAusB9Y9Zl1sAAAAASUVORK5CYII="
)
MOCK_MP3 = b"ID3\x03\x00\x00\x00\x00\x00\x00" + b"\xff\xfb\x90\x00" + b"\x00" * 32

_QR_LOCK = threading.Lock()
_QR_SESSIONS = {}


def _qr_clean_expired():
    now = int(time.time())
    for sid in [k for k, v in _QR_SESSIONS.items() if v["expires_at"] < now - 86400]:
        _QR_SESSIONS.pop(sid, None)


def _sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def _manifest(version_name: str, url: str, data: bytes) -> dict:
    return {
        "versionCode": 1,
        "versionName": version_name,
        "url": url,
        "size": len(data),
        "sha256": _sha256(data),
        "note": "mock build for contract testing",
        "publishedAt": "2026-01-01",
    }


def _mock_wallpaper_catalog() -> dict:
    return {
        "wallpapers": [
            {
                "id": "mock-1",
                "title": "模拟壁纸",
                "description": "仅用于联调的占位壁纸包",
                "url": "mock-1.jpg",
                "previewUrl": "mock-1.png",
                "kind": "image",
                "sha256": _sha256(MOCK_WALLPAPER),
                "size": len(MOCK_WALLPAPER),
                "category": "mock",
            }
        ]
    }


def _understand(text: str) -> dict:
    clean = text.strip()
    if "导航" in clean:
        target = clean.split("导航", 1)[1].strip(" 到去") or "模拟目的地"
        target = target[:80]
        return {
            "status": "execute",
            "reply": ("好的，已为您规划去%s的路线" % target)[:120],
            "actions": [{"type": "navigate", "target": target}],
        }
    if clean.startswith("打开"):
        target = clean[2:].strip()[:40] or "模拟应用"
        return {
            "status": "execute",
            "reply": ("好的，已为您打开%s" % target)[:120],
            "actions": [{"type": "open_app", "target": target}],
        }
    if "播放" in clean or "放歌" in clean:
        return {
            "status": "execute",
            "reply": "好的，已为您继续播放",
            "actions": [{"type": "media_play"}],
        }
    if "音量" in clean and "%" in clean:
        digits = "".join(ch for ch in clean if ch.isdigit())
        value = max(0, min(100, int(digits or "50")))
        return {
            "status": "execute",
            "reply": "好的，已为您把音量调到%d%%" % value,
            "actions": [{"type": "volume_set", "value": value}],
        }
    return {
        "status": "answer",
        "reply": "这是模拟语音服务，未命中固定规则。",
        "actions": [],
    }


class MockHandler(BaseHTTPRequestHandler):
    server_version = "CarCloudMock/1.0"
    token = ""
    username = "mock"
    password = "mock-password"

    def log_message(self, fmt, *args):
        if getattr(self.server, "verbose", False):
            sys.stderr.write("[mock] " + (fmt % args) + "\n")

    def _send_json(self, status: int, obj: dict):
        payload = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self._send_bytes(status, "application/json; charset=utf-8", payload)

    def _send_bytes(self, status: int, content_type: str, payload: bytes, extra_headers=None):
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(payload)))
        self.send_header("Cache-Control", "no-store")
        for key, value in (extra_headers or []):
            self.send_header(key, value)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(payload)

    def _send_html(self, status: int, html_text: str, extra_headers=None):
        self._send_bytes(
            status, "text/html; charset=utf-8", html_text.encode("utf-8"), extra_headers
        )

    def _authorized(self) -> bool:
        if not self.token:
            return True
        supplied = (self.headers.get("X-CarCloud-Token") or "").strip()
        return supplied == self.token

    def _account_info(self) -> dict:
        return {
            "id": "mock",
            "username": self.username,
            "name": "mock-account",
            "subject": "mock",
            "plan": "mock",
        }

    def _read_body(self, limit=8192):
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            return None
        if length < 1 or length > limit:
            return None
        try:
            return self.rfile.read(length)
        except Exception:
            return None

    def _read_json(self):
        raw = self._read_body(4096)
        if raw is None:
            return None
        try:
            return json.loads(raw.decode("utf-8"))
        except Exception:
            return None

    # ------------------------------------------------------------ 扫码登录 mock
    def _qr_base(self):
        env = os.environ.get("CARCLOUD_PUBLIC_BASE_URL", "").strip().rstrip("/")
        if env:
            return env
        host = (self.headers.get("Host") or "127.0.0.1").strip()
        proto = "https" if (self.headers.get("X-Forwarded-Proto") or "").lower() == "https" else "http"
        return "%s://%s" % (proto, host)

    def _qr_find_scan(self, scan_token):
        with _QR_LOCK:
            for sess in _QR_SESSIONS.values():
                if sess["scan_token"] == scan_token:
                    return dict(sess)
        return None

    def _handle_qr_start(self):
        body = self._read_json()
        if not isinstance(body, dict):
            self._send_json(400, {"error": "invalid request"})
            return
        device_name = str(body.get("device_name") or "Android 设备").strip()[:64] or "Android 设备"
        platform = str(body.get("platform") or "android").strip()[:32]
        now = int(time.time())
        sid = secrets.token_hex(12)
        scan = secrets.token_urlsafe(24)
        poll = secrets.token_urlsafe(24)
        code = qr_login.new_confirm_code()
        ttl = qr_login.QR_TTL_SECONDS
        sess = {
            "session_id": sid,
            "scan_token": scan,
            "poll_secret": poll,
            "confirm_code": code,
            "device_name": device_name,
            "platform": platform,
            "created_at": now,
            "expires_at": now + ttl,
            "status": "pending",
            "attempts": 0,
        }
        with _QR_LOCK:
            _qr_clean_expired()
            _QR_SESSIONS[sid] = sess
        url = "%s/auth/qr/%s" % (self._qr_base(), quote(scan, safe=""))
        try:
            png = qr_login.qr_png_base64(url)
        except Exception:
            self._send_json(503, {"error": "qr login unavailable"})
            return
        self._send_json(200, {
            "ok": True,
            "session_id": sid,
            "poll_secret": poll,
            "confirm_code": code,
            "qr_url": url,
            "qr_png_base64": png,
            "expires_in": ttl,
            "poll_interval_ms": qr_login.QR_POLL_INTERVAL_MS,
        })

    def _handle_qr_status(self, parsed):
        session_id = (parse_qs(parsed.query).get("session_id") or [""])[0].strip()
        poll_secret = (self.headers.get("X-CarCloud-QR-Poll") or "").strip()
        if not session_id or not poll_secret:
            self._send_json(401, {"error": "unauthorized"})
            return
        with _QR_LOCK:
            sess = _QR_SESSIONS.get(session_id)
            if sess is None or sess["poll_secret"] != poll_secret:
                self._send_json(401, {"error": "unauthorized"})
                return
            now = int(time.time())
            if sess["status"] == "pending" and now >= sess["expires_at"]:
                sess["status"] = "expired"
            state = sess["status"]
            if state == "pending":
                self._send_json(200, {
                    "ok": True,
                    "status": "pending",
                    "expires_in": max(0, sess["expires_at"] - now),
                })
                return
            if state in ("expired", "locked"):
                self._send_json(200, {"ok": False, "status": "expired", "error": "expired"})
                return
            if state == "consumed":
                self._send_json(410, {"ok": False, "status": "consumed", "error": "already consumed"})
                return
            if state == "approved":
                sess["status"] = "consumed"
                token = self.token or "mock-token"
                self._send_json(200, {
                    "ok": True,
                    "status": "approved",
                    "token": token,
                    "account": self._account_info(),
                })
                return
        self._send_json(503, {"error": "qr login unavailable"})

    def _handle_qr_page_get(self, scan_token):
        sess = self._qr_find_scan(scan_token)
        if sess is None:
            self._send_html(404, qr_login.render_confirm_page("invalid"))
            return
        now = int(time.time())
        state = sess["status"]
        if state == "pending" and now >= sess["expires_at"]:
            state = "expired"
        if state in ("approved", "consumed"):
            self._send_html(200, qr_login.render_confirm_page(state, session=sess))
        elif state in ("expired", "locked"):
            self._send_html(200, qr_login.render_confirm_page("expired"))
        else:
            self._send_html(200, qr_login.render_confirm_page("pending", session=sess))

    def _handle_qr_page_post(self, scan_token):
        raw = self._read_body(8192)
        if raw is None:
            self._send_html(413, qr_login.render_confirm_page("invalid"))
            return
        ctype = (self.headers.get("Content-Type") or "").lower()
        if "application/json" in ctype:
            try:
                body = json.loads(raw.decode("utf-8"))
            except Exception:
                body = None
            if not isinstance(body, dict):
                self._send_html(400, qr_login.render_confirm_page("invalid"))
                return
            confirm_code = str(body.get("confirm_code") or "").strip()
            username = str(body.get("username") or "").strip()
            password = str(body.get("password") or "")
        else:
            form = parse_qs(raw.decode("utf-8"), keep_blank_values=True)
            confirm_code = (form.get("confirm_code") or [""])[0].strip()
            username = (form.get("username") or [""])[0].strip()
            password = (form.get("password") or [""])[0]
        with _QR_LOCK:
            sess = None
            for candidate in _QR_SESSIONS.values():
                if candidate["scan_token"] == scan_token:
                    sess = candidate
                    break
            if sess is None:
                self._send_html(404, qr_login.render_confirm_page("invalid"))
                return
            now = int(time.time())
            if sess["status"] in ("approved", "consumed"):
                self._send_html(200, qr_login.render_confirm_page(sess["status"], session=sess))
                return
            if sess["status"] in ("expired", "locked") or now >= sess["expires_at"]:
                sess["status"] = "expired"
                self._send_html(200, qr_login.render_confirm_page("expired"))
                return
            if username.strip().lower() != self.username.strip().lower() or password != self.password:
                self._send_html(400, qr_login.render_confirm_page(
                    "pending", session=sess, error="账号或密码不正确", username=username
                ))
                return
            if confirm_code != sess["confirm_code"]:
                sess["attempts"] += 1
                if sess["attempts"] >= qr_login.QR_MAX_ATTEMPTS:
                    sess["status"] = "locked"
                    self._send_html(200, qr_login.render_confirm_page("expired"))
                else:
                    self._send_html(400, qr_login.render_confirm_page(
                        "pending", session=sess,
                        error="确认码不正确，请核对车机屏幕上的 6 位数字后重试",
                        username=username,
                    ))
                return
            sess["status"] = "approved"
        self._send_html(200, qr_login.render_confirm_page("approved", session=sess))

    def do_HEAD(self):
        self.do_GET()

    def do_GET(self):
        parsed = urlsplit(self.path)
        path = parsed.path
        if path == "/auth/qr/status":
            self._handle_qr_status(parsed)
            return
        if path.startswith("/auth/qr/") and path not in ("/auth/qr/start", "/auth/qr/status"):
            scan_token = unquote(path[len("/auth/qr/"):]).strip("/")
            if not scan_token or "/" in scan_token:
                self._send_html(404, qr_login.render_confirm_page("invalid"))
            else:
                self._handle_qr_page_get(scan_token)
            return
        if not self._authorized():
            self._send_json(401, {"error": "unauthorized"})
            return
        if path == "/auth/verify":
            self._send_json(200, {"ok": True, "auth_required": bool(self.token), "token": self._account_info()})
            return
        if path == "/geo":
            q = parse_qs(parsed.query).get("q", [""])[0].strip()
            if not q:
                self._send_json(200, {"ok": False, "err": "empty"})
                return
            try:
                n = max(1, min(10, int(parse_qs(parsed.query).get("n", ["5"])[0])))
            except ValueError:
                n = 5
            items = [
                {
                    "name": q if i == 0 else "%s（候选%d）" % (q, i + 1),
                    "lat": 35.4907 + i * 0.01,
                    "lon": 112.8513 + i * 0.01,
                    "addr": "模拟省模拟市模拟路%d号" % (i + 1),
                    "type": "mock",
                }
                for i in range(min(n, 2))
            ]
            self._send_json(200, {"ok": True, "list": items, "count": len(items), "city": "模拟城市"})
            return
        if path == "/car/version.json":
            self._send_json(200, _manifest("0.0.1-mock", "/car/app.apk", MOCK_APK))
            return
        if path.startswith("/car/channels/") and path.endswith("/version.json"):
            channel = path[len("/car/channels/"):-len("/version.json")] or "beta"
            self._send_json(200, _manifest("0.0.1-mock-%s" % channel, "/car/app.apk", MOCK_APK))
            return
        if path == "/car/app.apk":
            self._send_bytes(200, "application/vnd.android.package-archive", MOCK_APK)
            return
        if path.startswith("/car/tools/") and path.endswith(".json"):
            tool_id = path[len("/car/tools/"):-len(".json")]
            if not tool_id or "/" in tool_id or ".." in tool_id:
                self._send_json(404, {"error": "not found"})
                return
            self._send_json(200, _manifest("1.0.0-mock", "/car/tools/%s.apk" % tool_id, MOCK_TOOL))
            return
        if path.startswith("/car/tools/") and path.endswith(".apk"):
            self._send_bytes(200, "application/vnd.android.package-archive", MOCK_TOOL)
            return
        if path == "/car/wallpapers/catalog.json":
            self._send_json(200, _mock_wallpaper_catalog())
            return
        if path == "/car/wallpapers/mock-1.jpg":
            self._send_bytes(200, "application/octet-stream", MOCK_WALLPAPER)
            return
        if path == "/car/wallpapers/mock-1.png":
            self._send_bytes(200, "image/png", MOCK_PNG)
            return
        self._send_json(404, {"error": "not found"})

    def do_POST(self):
        path = urlsplit(self.path).path
        if path == "/auth/login":
            body = self._read_json()
            if not isinstance(body, dict):
                self._send_json(400, {"error": "invalid request"})
                return
            username = str(body.get("username") or "").strip()
            password = str(body.get("password") or "")
            if username.lower() != self.username.lower() or password != self.password:
                self._send_json(401, {"ok": False, "error": "unauthorized", "reason": "invalid"})
                return
            self._send_json(200, {
                "ok": True,
                "token": self.token or "mock-token",
                "account": self._account_info(),
            })
            return
        if path == "/auth/logout":
            self._send_json(200, {"ok": True})
            return
        if path == "/auth/qr/start":
            self._handle_qr_start()
            return
        if path.startswith("/auth/qr/") and path not in ("/auth/qr/start", "/auth/qr/status"):
            scan_token = unquote(path[len("/auth/qr/"):]).strip("/")
            if not scan_token or "/" in scan_token:
                self._send_html(404, qr_login.render_confirm_page("invalid"))
            else:
                self._handle_qr_page_post(scan_token)
            return
        if path not in ("/voice/ping", "/voice/understand", "/voice/tts"):
            self._send_json(404, {"error": "not found"})
            return
        # 必须先读完请求体，避免客户端在 keep-alive/错误路径上卡住
        body = self._read_json()
        if not self._authorized():
            self._send_json(401, {"error": "unauthorized"})
            return
        if path == "/voice/ping":
            self._send_json(200, {
                "ok": True,
                "auth_required": bool(self.token),
                "token": self._account_info(),
            })
            return
        text = (body or {}).get("text") if isinstance(body, dict) else None
        if not isinstance(text, str) or not text.strip():
            self._send_json(400, {"error": "invalid text"})
            return
        if path == "/voice/tts":
            if len(text.strip()) > 120:
                self._send_json(400, {"error": "invalid text"})
                return
            self._send_bytes(200, "audio/mpeg", MOCK_MP3)
            return
        if len(text.strip()) > 240:
            self._send_json(400, {"error": "invalid text"})
            return
        self._send_json(200, _understand(text))


def _ws_header(ws, name: str) -> str:
    request = getattr(ws, "request", None)
    headers = getattr(request, "headers", None) if request is not None else None
    if headers is not None:
        return (headers.get(name) or "").strip()
    headers = getattr(ws, "request_headers", None) or {}
    return (headers.get(name) or "").strip()


async def _ws_handler(ws, token: str = ""):
    from websockets.exceptions import ConnectionClosed
    if token and _ws_header(ws, "X-CarCloud-Token") != token:
        await ws.close(code=1008, reason="unauthorized")
        return
    sent_partial = False
    try:
        async for message in ws:
            if isinstance(message, str):
                if message.strip().upper() == "END":
                    await ws.send(json.dumps({"t": "f", "text": "模拟识别结果"}, ensure_ascii=False))
                    return
                if message.strip().upper().startswith("START"):
                    await ws.send(json.dumps({"t": "p", "text": "模拟"}, ensure_ascii=False))
                    sent_partial = True
            elif not sent_partial:
                await ws.send(json.dumps({"t": "p", "text": "模拟"}, ensure_ascii=False))
                sent_partial = True
    except ConnectionClosed:
        pass


def run_ws_server(host: str, port: int, token: str):
    from websockets.asyncio.server import serve

    async def _main():
        async with serve(lambda ws: _ws_handler(ws, token), host, port, max_size=None, ping_interval=20):
            print("[mock] ws://%s:%d/asr ready" % (host, port), flush=True)
            await asyncio.Future()

    asyncio.run(_main())


def main(argv=None):
    parser = argparse.ArgumentParser(description="CarCloud mock HTTP/WS server")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--http-port", type=int, default=8890)
    parser.add_argument("--ws-port", type=int, default=8891)
    parser.add_argument("--token", default=os.environ.get("MOCK_TOKEN", ""))
    parser.add_argument("--username", default=os.environ.get("MOCK_USERNAME", "mock"))
    parser.add_argument("--password", default=os.environ.get("MOCK_PASSWORD", "mock-password"))
    parser.add_argument("--http-only", action="store_true")
    parser.add_argument("--verbose", action="store_true")
    args = parser.parse_args(argv)

    MockHandler.token = args.token.strip()
    MockHandler.username = args.username.strip() or "mock"
    MockHandler.password = args.password
    httpd = ThreadingHTTPServer((args.host, args.http_port), MockHandler)
    httpd.verbose = args.verbose
    thread = threading.Thread(target=httpd.serve_forever, name="mock-http", daemon=True)
    thread.start()
    print("[mock] http://%s:%d ready (token_required=%s)"
          % (args.host, args.http_port, bool(MockHandler.token)), flush=True)
    try:
        if args.http_only:
            thread.join()
        else:
            run_ws_server(args.host, args.ws_port, MockHandler.token)
    except KeyboardInterrupt:
        pass
    finally:
        httpd.shutdown()
        httpd.server_close()
    return 0


if __name__ == "__main__":
    sys.exit(main())