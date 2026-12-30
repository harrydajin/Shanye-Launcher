import asyncio
import hashlib
import json
import os
import socket
import subprocess
import sys
import time
import unittest
import urllib.error
import urllib.request

SERVER_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, SERVER_DIR)
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from mini_schema import validate  # noqa: E402


def load_schema(name):
    with open(os.path.join(SERVER_DIR, "..", "..", "docs", "protocol", name), "r", encoding="utf-8") as fh:
        return json.load(fh)


def free_port():
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def wait_port(port, timeout=6.0):
    deadline = time.time() + timeout
    while time.time() < deadline:
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
            s.settimeout(0.2)
            if s.connect_ex(("127.0.0.1", port)) == 0:
                return True
        time.sleep(0.05)
    return False


class MockContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.http_port = free_port()
        cls.ws_port = free_port()
        cls.token = "mock-token-contract"
        cls.proc = subprocess.Popen(
            [sys.executable, os.path.join(SERVER_DIR, "mock_server.py"),
             "--host", "127.0.0.1", "--http-port", str(cls.http_port),
             "--ws-port", str(cls.ws_port), "--token", cls.token],
            stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
        )
        if not (wait_port(cls.http_port) and wait_port(cls.ws_port)):
            cls.proc.kill()
            out, err = cls.proc.communicate(timeout=3)
            raise RuntimeError("mock server did not start: %s %s" % (out, err))

    @classmethod
    def tearDownClass(cls):
        cls.proc.terminate()
        try:
            cls.proc.wait(timeout=3)
        except subprocess.TimeoutExpired:
            cls.proc.kill()
        if cls.proc.stdout:
            cls.proc.stdout.close()
        if cls.proc.stderr:
            cls.proc.stderr.close()

    def _req(self, path, payload=None, token=None, method=None):
        data = None
        if payload is not None:
            data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        req = urllib.request.Request(
            "http://127.0.0.1:%d%s" % (self.http_port, path),
            data=data, method=method or ("POST" if payload is not None else "GET"),
        )
        if data is not None:
            req.add_header("Content-Type", "application/json")
        if token is not None:
            req.add_header("X-CarCloud-Token", token)
        try:
            with urllib.request.urlopen(req, timeout=4) as resp:
                return resp.status, resp.headers.get("Content-Type", ""), resp.read()
        except urllib.error.HTTPError as exc:
            try:
                return exc.code, exc.headers.get("Content-Type", ""), exc.read()
            finally:
                exc.close()

    def test_ping_requires_token(self):
        status, _, _ = self._req("/voice/ping", {}, token=None)
        self.assertEqual(status, 401)
        status, _, body = self._req("/voice/ping", {}, token=self.token)
        self.assertEqual(status, 200)
        obj = json.loads(body)
        validate(obj, load_schema("voice-ping.v1.schema.json"))
        self.assertTrue(obj["auth_required"])

    def test_auth_verify_contract(self):
        status, _, _ = self._req("/auth/verify", token=None)
        self.assertEqual(status, 401)
        status, _, body = self._req("/auth/verify", token=self.token)
        self.assertEqual(status, 200)
        obj = json.loads(body)
        self.assertTrue(obj["ok"])
        self.assertTrue(obj["auth_required"])

    def test_geo_and_car_require_account_token(self):
        status, _, _ = self._req("/geo?q=%E6%99%8B%E5%9F%8E&n=2")
        self.assertEqual(status, 401)
        status, _, _ = self._req("/car/version.json")
        self.assertEqual(status, 401)
        status, _, _ = self._req("/car/wallpapers/catalog.json")
        self.assertEqual(status, 401)

    def test_understand_contract(self):
        req_schema = load_schema("voice-understand.request.v1.schema.json")
        resp_schema = load_schema("voice-understand.response.v1.schema.json")
        cases = [
            ("导航到晋城市人民政府", "execute", "navigate"),
            ("打开微信", "execute", "open_app"),
            ("播放音乐", "execute", "media_play"),
            ("把音量调到50%", "execute", "volume_set"),
            ("今天天气怎么样", "answer", None),
        ]
        for text, expected_status, expected_action in cases:
            payload = {"text": text}
            validate(payload, req_schema)
            status, _, body = self._req("/voice/understand", payload, token=self.token)
            self.assertEqual(status, 200, text)
            obj = json.loads(body)
            validate(obj, resp_schema)
            self.assertEqual(obj["status"], expected_status)
            if expected_action:
                self.assertEqual(obj["actions"][0]["type"], expected_action)
        status, _, _ = self._req("/voice/understand", {"text": ""}, token=self.token)
        self.assertEqual(status, 400)
        long_text = "啊" * 241
        status, _, _ = self._req("/voice/understand", {"text": long_text}, token=self.token)
        self.assertEqual(status, 400)

    def test_tts_contract(self):
        req_schema = load_schema("voice-tts.request.v1.schema.json")
        validate({"text": "你好"}, req_schema)
        status, ctype, body = self._req("/voice/tts", {"text": "你好"}, token=self.token)
        self.assertEqual(status, 200)
        self.assertIn("audio/mpeg", ctype)
        self.assertTrue(body.startswith(b"ID3"))
        status, _, _ = self._req("/voice/tts", {"text": "长" * 121}, token=self.token)
        self.assertEqual(status, 400)

    def test_geo_contract(self):
        schema = load_schema("geo-response.v1.schema.json")
        status, _, body = self._req("/geo?q=%E6%99%8B%E5%9F%8E&n=2", token=self.token)
        self.assertEqual(status, 200)
        obj = json.loads(body)
        validate(obj, schema)
        self.assertTrue(obj["ok"])
        self.assertEqual(len(obj["list"]), 2)
        self.assertEqual(obj["list"][0]["name"], "晋城")
        status, _, body = self._req("/geo?q=", token=self.token)
        self.assertEqual(status, 200)
        self.assertFalse(json.loads(body)["ok"])

    def test_release_tool_and_wallpaper_manifests(self):
        status, _, body = self._req("/car/version.json", token=self.token)
        self.assertEqual(status, 200)
        manifest = json.loads(body)
        validate(manifest, load_schema("release-manifest.v1.schema.json"))
        status, _, apk = self._req(manifest["url"], token=self.token)
        self.assertEqual(status, 200)
        self.assertEqual(len(apk), manifest["size"])
        self.assertEqual(hashlib.sha256(apk).hexdigest(), manifest["sha256"])

        status, _, body = self._req("/car/channels/beta/version.json", token=self.token)
        self.assertEqual(status, 200)
        validate(json.loads(body), load_schema("release-manifest.v1.schema.json"))

        status, _, body = self._req("/car/tools/voice.json", token=self.token)
        self.assertEqual(status, 200)
        tool = json.loads(body)
        validate(tool, load_schema("tool-manifest.v1.schema.json"))
        status, _, tool_apk = self._req(tool["url"], token=self.token)
        self.assertEqual(status, 200)
        self.assertEqual(hashlib.sha256(tool_apk).hexdigest(), tool["sha256"])

        status, _, body = self._req("/car/wallpapers/catalog.json", token=self.token)
        self.assertEqual(status, 200)
        catalog = json.loads(body)
        validate(catalog, load_schema("wallpaper-catalog.v1.schema.json"))
        item = catalog["wallpapers"][0]
        status, _, pack = self._req("/car/wallpapers/" + item["url"], token=self.token)
        self.assertEqual(status, 200)
        self.assertEqual(len(pack), item["size"])
        self.assertEqual(hashlib.sha256(pack).hexdigest(), item["sha256"])
        status, ctype, preview = self._req("/car/wallpapers/" + item["previewUrl"], token=self.token)
        self.assertEqual(status, 200)
        self.assertIn("image/png", ctype)
        self.assertTrue(preview.startswith(b"\x89PNG"))

    def test_asr_websocket_contract(self):
        from websockets.asyncio.client import connect
        from websockets.exceptions import ConnectionClosed
        schema = load_schema("asr-message.v1.schema.json")

        async def scenario():
            url = "ws://127.0.0.1:%d/asr" % self.ws_port
            async with connect(url, additional_headers={"X-CarCloud-Token": self.token}) as ws:
                await ws.send(b"\x00" * 1280)
                partial = json.loads(await asyncio.wait_for(ws.recv(), timeout=3))
                validate(partial, schema)
                self.assertEqual(partial["t"], "p")
                await ws.send("END")
                final = json.loads(await asyncio.wait_for(ws.recv(), timeout=3))
                validate(final, schema)
                self.assertEqual(final["t"], "f")
                self.assertTrue(final["text"])
            try:
                async with connect(url, additional_headers={"X-CarCloud-Token": "bad-token"}) as bad:
                    await asyncio.wait_for(bad.recv(), timeout=3)
                self.fail("unauthorized websocket should be closed")
            except ConnectionClosed as exc:
                self.assertEqual(exc.rcvd.code, 1008)
        asyncio.run(scenario())


if __name__ == "__main__":
    unittest.main()