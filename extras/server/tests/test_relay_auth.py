import asyncio
import json
import os
import sys
import tempfile
import unittest
from unittest.mock import patch
import urllib.error
import urllib.parse
import urllib.request

SERVER_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, SERVER_DIR)
os.environ.setdefault("XF_APPID", "test")
os.environ.setdefault("XF_APIKEY", "test")
os.environ.setdefault("XF_APISECRET", "test")
os.environ.pop("CARCLOUD_TOKEN_DB", None)
os.environ.pop("CARCLOUD_CLIENT_TOKEN", None)
import relay  # noqa: E402
import token_store  # noqa: E402
from mini_schema import validate  # noqa: E402


def load_schema(name):
    with open(os.path.join(SERVER_DIR, "..", "..", "docs", "protocol", name), "r", encoding="utf-8") as fh:
        return json.load(fh)


class RelayAuthTests(unittest.TestCase):
    def test_explicit_anonymous_mode_is_reversible(self):
        async def scenario():
            server, port = await self._start()
            try:
                token, _ = self.store.issue("demo")
                with patch.dict(os.environ, CARCLOUD_REQUIRE_TOKEN="0"):
                    with patch.object(relay, "APPID", ""):
                        async with relay.serve(relay.handler, "127.0.0.1", 0) as socket:
                            ws_port = socket.sockets[0].getsockname()[1]
                            async with relay.connect(f"ws://127.0.0.1:{ws_port}/asr", proxy=None) as ws:
                                msg = json.loads(await asyncio.wait_for(ws.recv(), 3))
                                self.assertEqual(msg["code"], "unconfigured")
                    for path in ("/auth/verify", "/voice/ping"):
                        method = "GET" if path == "/auth/verify" else "POST"
                        status, _, body = await self._call(port, path, method=method)
                        self.assertEqual(status, 200)
                        self.assertIs(json.loads(body)["auth_required"], False)
                        self.assertNotIn("token", json.loads(body))
                        self.assertEqual((await self._call(port, path, method=method, token="bogus"))[0], 401)
                        self.assertEqual((await self._call(port, path, method=method, token=token))[0], 200)
                    for path in ("/voice/understand", "/voice/tts"):
                        status, _, _ = await self._call(port, path, {})
                        self.assertNotEqual(status, 401)
                    self.assertIs(relay._authenticate("")[0], token_store.ANONYMOUS)
                    self.assertNotEqual((await self._call(port, "/auth/login", {}))[0], 200)
                for value in ("", "1", "false", "unknown"):
                    with patch.dict(os.environ, CARCLOUD_REQUIRE_TOKEN=value):
                        self.assertEqual((await self._call(port, "/auth/verify", method="GET"))[0], 401)
            finally:
                server.close()
                await server.wait_closed()
        self._run(scenario())

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.store = token_store.TokenStore(os.path.join(self.tmp.name, "tokens.db"))
        self._old = (relay.TOKEN_STORE, relay.CLIENT_AUTH_TOKEN)
        relay.TOKEN_STORE = self.store
        relay.CLIENT_AUTH_TOKEN = ""
        relay.AI_REQUESTS.clear()
        relay.TTS_REQUESTS.clear()
        relay.AI_GLOBAL_REQUESTS.clear()
        relay.TTS_GLOBAL_REQUESTS.clear()
        relay.AI_GLOBAL_LIMIT_PER_MINUTE = 300
        relay.TTS_GLOBAL_LIMIT_PER_MINUTE = 300
        relay.QR_STARTS.clear()
        relay.QR_GLOBAL_STARTS.clear()
        relay.LOGIN_ATTEMPTS.clear()
        relay.LOGIN_GLOBAL_ATTEMPTS.clear()

    def tearDown(self):
        relay.TOKEN_STORE, relay.CLIENT_AUTH_TOKEN = self._old
        self.tmp.cleanup()

    def _run(self, coro):
        return asyncio.run(coro)

    async def _start(self):
        server = await asyncio.start_server(relay.understand_handler, "127.0.0.1", 0)
        port = server.sockets[0].getsockname()[1]
        return server, port

    async def _call(self, port, path, payload=None, token=None, method="POST"):
        loop = asyncio.get_running_loop()

        def do_call():
            data = None
            if payload is not None:
                data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            req = urllib.request.Request("http://127.0.0.1:%d%s" % (port, path), data=data, method=method)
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

        return await loop.run_in_executor(None, do_call)

    def test_empty_database_is_not_anonymous(self):
        async def scenario():
            server, port = await self._start()
            try:
                for path in ("/voice/ping", "/voice/understand", "/voice/tts", "/auth/verify"):
                    status, _, _ = await self._call(port, path, {})
                    self.assertEqual(status, 401, path)
                self.assertIsNone(relay._authenticate("")[0])
                self.assertIsNone(relay._authenticate("not-issued")[0])
            finally:
                server.close()
                await server.wait_closed()
        self._run(scenario())

    def test_missing_db_still_denies_anonymous_clients(self):
        relay.TOKEN_STORE = None
        self.assertIsNone(relay._authenticate("")[0])
        self.assertIsNone(relay._authenticate("not-issued")[0])
    def test_asr_requires_token_even_before_upstream_is_configured(self):
        token, _ = self.store.issue("driver")
        async def scenario():
            async with relay.serve(relay.handler, "127.0.0.1", 0) as server:
                port = server.sockets[0].getsockname()[1]
                for supplied, expected in [(None, "unauthorized"), ("invalid", "unauthorized"),
                                           (token, "unconfigured")]:
                    headers = {"X-CarCloud-Token": supplied} if supplied else {}
                    async with relay.connect(f"ws://127.0.0.1:{port}/asr",
                                             additional_headers=headers, proxy=None) as ws:
                        msg = json.loads(await asyncio.wait_for(ws.recv(), 3))
                        self.assertEqual(msg["code"], expected)
                        await asyncio.wait_for(ws.wait_closed(), 3)
                        self.assertEqual(ws.close_code, 1008)
        old = relay.APPID
        try:
            relay.APPID = ""
            self._run(scenario())
        finally:
            relay.APPID = old

    def test_upstreams_deny_insecure_or_embedded_credentials(self):
        for url in ["http://test.invalid", "https://usr:pw@test.invalid", "file:///tmp/abc"]:
            with self.assertRaises(ValueError):
                relay.urlopen(url, timeout=1)
        failure = relay._failure("ai", "upstream_error", "private upstream response")
        self.assertNotIn("private upstream response", str(failure.payload()))

    def test_ping_auth_and_token_info(self):
        token, rec = self.store.issue(
            "车主车机", subject="车主", plan="friend", expires_days=30, limits={"ai_daily": 2}
        )
        ping_schema = load_schema("voice-ping.v1.schema.json")

        async def scenario():
            server, port = await self._start()
            try:
                status, _, _ = await self._call(port, "/voice/ping", {}, token=None)
                self.assertEqual(status, 401)
                status, _, _ = await self._call(port, "/voice/ping", {}, token="cct_wrong_secret")
                self.assertEqual(status, 401)
                status, _, body = await self._call(port, "/voice/ping", {}, token=token)
                self.assertEqual(status, 200)
                obj = json.loads(body.decode("utf-8"))
                validate(obj, ping_schema)
                self.assertTrue(obj["auth_required"])
                self.assertEqual(obj["token"]["id"], rec["id"])
                self.assertEqual(obj["token"]["subject"], "车主")
                self.assertEqual(obj["token"]["plan"], "friend")
                self.assertEqual(obj["token"]["expires_at"], rec["expires_at"])
                self.assertEqual(obj["usage"]["ai"]["remaining"], 2)
                # ping 不计入日用量
                self.assertEqual(self.store.usage(self.store.authenticate(token)[0])["ai"]["used"], 0)
            finally:
                server.close()
                await server.wait_closed()
        self._run(scenario())

    def test_gateway_verify_protects_account_services(self):
        token, rec = self.store.issue("账号车机", subject="好友", plan="friend")
        revoked, revoked_rec = self.store.issue("已撤销账号")
        self.store.revoke(revoked_rec["id"], "test")

        async def scenario():
            server, port = await self._start()
            try:
                status, _, _ = await self._call(port, "/auth/verify", method="GET")
                self.assertEqual(status, 401)
                status, _, _ = await self._call(port, "/auth/verify", method="GET", token="bad")
                self.assertEqual(status, 401)
                status, _, body = await self._call(port, "/auth/verify", method="GET", token=token)
                self.assertEqual(status, 200)
                obj = json.loads(body.decode("utf-8"))
                self.assertTrue(obj["ok"])
                self.assertEqual(obj["token"]["id"], rec["id"])
                self.assertEqual(obj["token"]["subject"], "好友")
                status, _, _ = await self._call(port, "/auth/verify", method="GET", token=revoked)
                self.assertEqual(status, 401)
            finally:
                server.close()
                await server.wait_closed()
        self._run(scenario())

    def test_legacy_shared_token_still_works(self):
        relay.CLIENT_AUTH_TOKEN = "legacy-shared-secret"
        token, _ = self.store.issue("device")
        async def scenario():
            server, port = await self._start()
            try:
                status, _, body = await self._call(port, "/voice/ping", {}, token="legacy-shared-secret")
                self.assertEqual(status, 200)
                self.assertTrue(json.loads(body)["auth_required"])
                status, _, _ = await self._call(port, "/voice/ping", {}, token=token)
                self.assertEqual(status, 200)
                status, _, _ = await self._call(port, "/voice/ping", {}, token="bad")
                self.assertEqual(status, 401)
            finally:
                server.close()
                await server.wait_closed()
        self._run(scenario())

    def test_context_is_bounded_and_untrusted(self):
        pair = {"user": "推荐两个景点", "assistant": "珏山和皇城相府"}
        data = {"history": [pair] * 6, "state": {"choices": ["珏山"], "volume": 0}, "style": "brief"}
        validate({"text": "第一个呢", "context": data}, load_schema("voice-understand.request.v1.schema.json"))
        messages = relay.ai_messages("第一个呢", data)
        self.assertEqual([m["role"] for m in messages], ["system"] + ["user", "assistant"] * 6 + ["user"])
        self.assertEqual(json.loads(messages[2]["content"]), {"status":"answer", "reply":pair["assistant"], "actions":[]})
        self.assertEqual(json.loads(messages[-1]["content"]), {"text": "第一个呢", "state": data["state"], "style": "brief"})
        self.assertEqual(relay.ai_messages("你好")[-1]["content"], "你好")
        for bad in [None, [], {"history": [pair] * 7}, {"history": [dict(pair, role="system")]},
                    {"history": [dict(pair, assistant=" ")]}, {"history": [dict(pair, user="a"*241)]},
                    {"state": {"location": "test"}}, {"state": {"volume": True}}, {"state": {"volume": 101}},
                    {"state": {"choices": ["x"] * 6}}, {"state": {"route": "a\nb"}},
                    {"model": "fake"}, {"style": "system"}, {"history": [{"actions": []}]}]:
            self.assertFalse(relay.valid_ai_context(bad), bad)

    def test_places_only_when_listed_in_order_and_opted_in(self):
        answer = {"status": "answer", "reply": "推荐珏山、皇城相府。", "actions": [], "places": ["珏山", "皇城相府"]}
        output = relay.ai_context_result(answer, {})
        self.assertEqual(output["places"], answer["places"])
        validate(output, load_schema("voice-understand.response.v1.schema.json"))
        self.assertNotIn("places", relay.ai_context_result(answer, None))
        for names in [["北京"], ["珏山", "珏山"], ["皇城相府", "珏山"], [5], [], "珏山"]:
            self.assertNotIn("places", relay.ai_context_result(dict(answer, places=names), {}))

    def test_corrupt_output_retries_once_and_never_executes_partial_commands(self):
        from unittest.mock import patch
        def envelope(value):
            return json.dumps({"choices": [{"message": {"content": value}}]}).encode()
        broken = envelope('{"status":"execute","actions":[{"type":"home"}],"reply":"ok"}extra')
        good = envelope('{"status":"answer","actions":[],"reply":"珏山"}')
        with patch.multiple(relay, AI_API_URL="https://example.invalid", AI_API_KEY="fake", AI_MODEL="test",
                            AI_THINKING_MODE="", AI_TIMEOUT=14):
            with patch.object(relay, "_ai_completion", side_effect=[broken,good]) as api:
                output = relay.ask_ai("第二个呢", {})
                self.assertEqual(api.call_count, 2)
                self.assertEqual(output["actions"], [])
                self.assertEqual(output["reply"], "珏山")
            with patch.object(relay, "_ai_completion", side_effect=[broken,broken]) as api:
                with self.assertRaises(relay.service_health.ProviderError):
                    relay.ask_ai("第二个呢", {})
                self.assertEqual(api.call_count, 2)

    def test_context_http_is_stateless_and_rejects_bad_input_before_quota(self):
        token, _ = self.store.issue("device-context", limits={"ai_daily": 2, "ai_per_min": 5})
        called = []
        def mock(text, context=None):
            called.append((text, context))
            return {"status": "answer", "reply": "好的", "actions": []}
        ctx = {"history": [{"user": "最近听什么", "assistant": "试试民谣"}]}
        async def scenario():
            server, port = await self._start()
            try:
                for data, expected in [({"context": {"role": "system"}}, 400), ({"context": None}, 400),
                                       ({"context": ctx}, 200), ({}, 200)]:
                    status, _, _ = await self._call(port, "/voice/understand", dict(data, text="接着说"), token=token)
                    self.assertEqual(status, expected)
            finally:
                server.close()
                await server.wait_closed()
        from unittest.mock import patch
        with patch.object(relay, "ask_ai", mock):
            self._run(scenario())
        self.assertEqual(called, [("接着说", ctx), ("接着说", None)])

    def test_ai_daily_quota_and_audit(self):
        token, rec = self.store.issue("device-ai", limits={"ai_daily": 1, "ai_per_min": 5})
        old_ai = relay.ask_ai
        relay.ask_ai = lambda text: {"status": "answer", "reply": "模拟回答", "actions": []}
        try:
            async def scenario():
                server, port = await self._start()
                try:
                    status, _, body = await self._call(port, "/voice/understand", {"text": "你好"}, token=token)
                    self.assertEqual(status, 200)
                    validate(json.loads(body), load_schema("voice-understand.response.v1.schema.json"))
                    status, _, body = await self._call(port, "/voice/understand", {"text": "你好"}, token=token)
                    self.assertEqual(status, 429)
                    self.assertEqual(json.loads(body)["error"], "quota exceeded")
                finally:
                    server.close()
                    await server.wait_closed()
            self._run(scenario())
        finally:
            relay.ask_ai = old_ai
        principal, _ = self.store.authenticate(token)
        self.assertEqual(self.store.usage(principal)["ai"]["used"], 1)
        audit = self.store.audit_log(rec["id"])
        self.assertTrue(any(r["action"] == "ai" and r["ok"] == 1 for r in audit))

    def test_tts_content_type_and_quota(self):
        token, rec = self.store.issue("device-tts", limits={"tts_daily": 1})
        old_tts = relay.synthesize_tts
        async def fake_tts(text):
            return b"ID3fake-mp3"
        relay.synthesize_tts = fake_tts
        try:
            async def scenario():
                server, port = await self._start()
                try:
                    status, ctype, body = await self._call(port, "/voice/tts", {"text": "你好"}, token=token)
                    self.assertEqual(status, 200)
                    self.assertIn("audio/mpeg", ctype)
                    self.assertEqual(body, b"ID3fake-mp3")
                    status, _, body = await self._call(port, "/voice/tts", {"text": "你好"}, token=token)
                    self.assertEqual(status, 429)
                    self.assertEqual(json.loads(body)["error"], "quota exceeded")
                finally:
                    server.close()
                    await server.wait_closed()
            self._run(scenario())
        finally:
            relay.synthesize_tts = old_tts

    def test_qr_login_http_flow(self):
        token, rec = self.store.issue(
            "手机账号", subject="车主", plan="friend", limits={"ai_daily": 2},
            username="phoneuser", password="phonepass123",
        )
        async def scenario():
            server, port = await self._start()
            try:
                status, ctype, body = await self._call(
                    port, "/auth/qr/start", {"device_name": "测试车机", "platform": "android"}
                )
                self.assertEqual(status, 200)
                self.assertIn("application/json", ctype)
                info = json.loads(body.decode("utf-8"))
                self.assertTrue(info["ok"])
                self.assertEqual(len(info["confirm_code"]), 6)
                self.assertTrue(info["qr_png_base64"])
                self.assertTrue(info["qr_url"].startswith("http://127.0.0.1:%d/auth/qr/" % port))
                scan = info["qr_url"].rsplit("/", 1)[1]

                status, ctype, page = await self._call(port, "/auth/qr/" + scan, method="GET")
                self.assertEqual(status, 200)
                self.assertIn("text/html", ctype)
                self.assertIn("账号登录确认", page.decode("utf-8"))

                status, _, page = await self._call(port, "/auth/qr/" + scan, {
                    "confirm_code": info["confirm_code"],
                    "username": "phoneuser",
                    "password": "phonepass123",
                })
                self.assertEqual(status, 200)
                self.assertIn("已确认登录", page.decode("utf-8"))

                loop = asyncio.get_running_loop()
                def poll_once():
                    url = "http://127.0.0.1:%d/auth/qr/status?session_id=%s" % (
                        port, urllib.parse.quote(info["session_id"])
                    )
                    req = urllib.request.Request(url, method="GET")
                    req.add_header("X-CarCloud-QR-Poll", info["poll_secret"])
                    try:
                        with urllib.request.urlopen(req, timeout=4) as resp:
                            return resp.status, resp.read()
                    except urllib.error.HTTPError as exc:
                        try:
                            return exc.code, exc.read()
                        finally:
                            exc.close()

                status, body = await loop.run_in_executor(None, poll_once)
                self.assertEqual(status, 200)
                approved = json.loads(body.decode("utf-8"))
                self.assertEqual(approved["status"], "approved")
                self.assertEqual(approved["account"]["subject"], "车主")
                self.assertNotEqual(approved["token"], token)
                status, _ = await loop.run_in_executor(None, poll_once)
                self.assertEqual(status, 410)
                status, _, _ = await self._call(port, "/voice/ping", {}, token=approved["token"])
                self.assertEqual(status, 200)
            finally:
                server.close()
                await server.wait_closed()
        self._run(scenario())

    def test_password_login_and_logout_http(self):
        rec = self.store.create_account(
            "driver", "secret123", name="车主车机", subject="车主", plan="friend",
            limits={"ai_daily": 2},
        )

        async def scenario():
            server, port = await self._start()
            try:
                status, _, _ = await self._call(port, "/auth/login", {
                    "username": "driver", "password": "wrong", "device_name": "测试车机"
                })
                self.assertEqual(status, 401)
                status, _, _ = await self._call(port, "/voice/ping", {}, token="bad")
                self.assertEqual(status, 401)

                status, _, body = await self._call(port, "/auth/login", {
                    "username": "driver", "password": "secret123",
                    "device_name": "测试车机", "platform": "android",
                })
                self.assertEqual(status, 200)
                obj = json.loads(body.decode("utf-8"))
                self.assertTrue(obj["ok"])
                token = obj["token"]
                self.assertTrue(token.startswith("cct_"))
                self.assertEqual(obj["account"]["id"], rec["id"])
                self.assertEqual(obj["account"]["username"], "driver")
                self.assertEqual(obj["account"]["subject"], "车主")

                status, _, body = await self._call(port, "/voice/ping", {}, token=token)
                self.assertEqual(status, 200)
                self.assertEqual(json.loads(body)["usage"]["ai"]["remaining"], 2)

                # 退出登录：当前会话立即失效，账号密码仍可再次登录
                status, _, body = await self._call(port, "/auth/logout", {}, token=token)
                self.assertEqual(status, 200)
                self.assertTrue(json.loads(body)["ok"])
                status, _, body = await self._call(port, "/voice/ping", {}, token=token)
                self.assertEqual(status, 401)
                self.assertEqual(json.loads(body)["reason"], "revoked")

                status, _, body = await self._call(port, "/auth/login", {
                    "username": "driver", "password": "secret123"
                })
                self.assertEqual(status, 200)
                token2 = json.loads(body.decode("utf-8"))["token"]
                self.assertNotEqual(token, token2)
                status, _, _ = await self._call(port, "/voice/ping", {}, token=token2)
                self.assertEqual(status, 200)
            finally:
                server.close()
                await server.wait_closed()
        self._run(scenario())

    def test_revoked_token_rejected(self):
        token, rec = self.store.issue("revoked")
        self.store.revoke(rec["id"], "test")
        async def scenario():
            server, port = await self._start()
            try:
                status, _, body = await self._call(port, "/voice/ping", {}, token=token)
                self.assertEqual(status, 401)
                self.assertEqual(json.loads(body)["reason"], "revoked")
            finally:
                server.close()
                await server.wait_closed()
        self._run(scenario())


if __name__ == "__main__":
    unittest.main()
