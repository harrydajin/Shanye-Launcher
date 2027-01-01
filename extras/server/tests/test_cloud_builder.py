import contextlib
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import types
import unittest
from unittest.mock import patch
import zipfile

HERE = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(HERE))
import cloud_builder as cb
import token_store
import tts_providers


HOST = "cloud.example.com"
FRESH = dict(domain=HOST, action="install")
FULL = {**FRESH, **{k: "sample-$VALUE-45" for k in cb.KEYS}}


class BuilderTests(unittest.TestCase):
    def test_gateway_policy_must_match_deployment(self):
        def open_policy(_url, timeout):
            return io.BytesIO(b'{"ok": true, "auth_required": false}')
        def closed_policy(url, timeout):
            raise cb.urllib.error.HTTPError(url, 401, "login", {}, io.BytesIO())
        with patch.object(cb.urllib.request, "build_opener") as make:
            make.return_value.open.side_effect = open_policy
            self.assertEqual(cb.check_https(HOST), "unsafe")
            self.assertEqual(cb.check_https(HOST, False), "direct")
            self.assertEqual(cb.check_https(HOST, None), "direct")
            make.return_value.open.side_effect = closed_policy
            self.assertEqual(cb.check_https(HOST), "ready")
            self.assertEqual(cb.check_https(HOST, None), "ready")
            self.assertEqual(cb.check_https(HOST, False), "mismatch")

    def test_safe_urls(self):
        self.assertEqual(cb.domain_name("https://CLOUD.example.com:443/"), HOST)
        for value in ("localhost", "http://example.com", "127.0.0.1", "host.invalid/a", "a.invalid:8888",
                      "domain.invalid;bad", "user:pass@example.invalid", "*.example.org", "test.invalid\n:80"):
            with self.subTest(value=value), self.assertRaises(cb.BuildError):
                cb.domain_name(value)
        for item in ("-oProxyCommand=example", "name;hello", "me@host command", "user@x@x"):
            with self.assertRaises(cb.BuildError):
                cb.ssh_args(HOST, login=item)
        for endpoint in ("http://demo.test", "https://u:p@demo.test", "https://demo.test/?key=secret"):
            with self.assertRaises(cb.BuildError):
                cb.configure(dict(FULL, AI_API_URL=endpoint))

    def test_tts_wav_transcoding(self):
        import wave
        try:
            import lameenc, miniaudio  # noqa: F401
        except ImportError:
            self.skipTest("Install the server audio dependencies")
        data = io.BytesIO()
        with wave.open(data, "wb") as wav:
            wav.setparams((1, 2, 24000, 0, "NONE", "none"))
            wav.writeframes(bytes(24000))
        encoded = tts_providers.transcode_audio_to_mp3(data.getvalue())
        self.assertIsInstance(encoded, bytes)
        self.assertTrue(tts_providers.looks_like_mp3(encoded))
        self.assertTrue(tts_providers.decode_mp3_to_pcm16k(encoded))

    def test_optional_services_and_supported_voice(self):
        self.assertEqual(len(cb.enabled(cb.configure(FRESH))), 2)
        cfg = cb.configure(FULL)
        self.assertEqual(cfg["AI_THINKING_MODE"], "disabled")
        self.assertEqual(len(cb.enabled(cfg)), 6)
        voice = tts_providers.validate_config(tts_providers.config_from_env(cfg))
        self.assertEqual(voice["provider"], "bailian")
        self.assertEqual(voice["voice"], cb.VOICE)
        self.assertIn("讯飞播报", cb.enabled(cb.configure(dict(FULL, TTS_API_KEY=""))))
        cfg = cb.configure(dict(FULL, TTS_MODEL="qwen3-tts-flash", TTS_VOICE="Cherry"))
        self.assertTrue(tts_providers.bailian_is_multimodal(cfg["TTS_MODEL"]))

    def test_reject_bad_configuration(self):
        for data in [dict(FRESH, XF_APIKEY="partial"), dict(FRESH, AI_API_KEY="value\nbad"),
                     dict(FRESH, AMAP_KEY="abc'foo"), dict(FULL, TTS_MODEL="tts-realtime"),
                     dict(FULL, TTS_MODEL="qwen3-tts-flash"), dict(FULL, TTS_REGION="wrong")]:
            with self.assertRaises(cb.BuildError):
                cb.configure(data)

    def test_reconfigure_does_not_move_secrets(self):
        cfg = cb.configure(FULL)
        self.assertEqual(cb.configure(FRESH, cfg), cfg)
        for changed in [dict(domain="second.example.com"), dict(AI_API_URL="https://another.example.org/v1"),
                        dict(TTS_BASE_URL="https://another.example.org/api/v1"), dict(TTS_REGION="singapore")]:
            with self.assertRaises(cb.BuildError):
                cb.configure({**FRESH, **changed}, cfg)

    def test_whitelisted_executable_and_cli(self):
        archive = cb.bundle()
        with zipfile.ZipFile(io.BytesIO(archive)) as z:
            self.assertEqual(set(z.namelist()), set(cb.RUNTIME) | {"__main__.py", "cloud_ui.py", "cloud_builder.py"})
            self.assertNotIn("carcloud.env", z.namelist())
        with tempfile.TemporaryDirectory() as folder:
            app = Path(folder) / "app.pyz"
            app.write_bytes(archive)
            run = subprocess.run([sys.executable, "-I", str(app), "--help"], capture_output=True)
            self.assertEqual(run.returncode, 0, run.stderr)
            self.assertIn(b"--gui", run.stdout)

    def test_remote_request_uses_stdin_and_preflight_is_secret_free(self):
        response = subprocess.CompletedProcess([], 0, json.dumps({"host": HOST}).encode(), b"")
        with patch.object(cb.subprocess, "run", return_value=response) as remote:
            for action in ["preflight", "install", "accounts"]:
                cb.run_remote(dict(FULL, action=action), {})
                args, kwargs = remote.call_args
                self.assertIn("StrictHostKeyChecking=yes", args[0])
                self.assertNotIn(FULL["AI_API_KEY"], str(args))
                size, data = kwargs["input"].split(b"\n", 1)
                sent = json.loads(data[int(size):])
                self.assertEqual("AI_API_KEY" in sent, action == "install")
                self.assertTrue(zipfile.is_zipfile(io.BytesIO(data[:int(size)])))
                if action == "accounts":
                    with zipfile.ZipFile(io.BytesIO(data[:int(size)])) as application:
                        self.assertEqual(set(application.namelist()), {"__main__.py", "cloud_builder.py"})

    def test_actual_ssh_loader_with_local_pipe(self):
        data = cb.bundle()
        body = str(len(data)).encode() + b"\n" + data + b"{}"
        # An invalid request must fail closed, never touching Docker or any home directory.
        run = subprocess.run([sys.executable, "-c", cb.BOOTSTRAP], input=body, capture_output=True)
        self.assertEqual(run.returncode, 0, run.stderr)
        self.assertIn("error", json.loads(run.stdout))

    def test_seed_does_not_replace_an_existing_release(self):
        with tempfile.TemporaryDirectory() as folder:
            target = Path(folder)
            (target / "version.json").write_bytes(b"existing")
            with patch.object(cb, "has_apps", return_value=False):
                cb.seed_content(target, HOST)
            self.assertEqual((target / "version.json").read_bytes(), b"existing")
            self.assertEqual(json.loads((target / "wallpapers/catalog.json").read_bytes()), {"wallpapers": []})

    def test_create_first_account_without_resetting_it(self):
        with tempfile.TemporaryDirectory() as folder:
            db = str(Path(folder) / "tokens.db")
            with patch.dict(os.environ, CARCLOUD_TOKEN_DB=db):
                for pwd, expected in [("MockInitialPassword", "created"), ("MockNewPassword", "existing")]:
                    f = io.StringIO()
                    with contextlib.redirect_stdout(f), patch.object(sys, "stdin", io.StringIO(json.dumps({"password":pwd}))):
                        exec(cb.ACCOUNT_CODE, {})
                    self.assertEqual(f.getvalue().strip(), expected)
            store = token_store.TokenStore(db)
            self.assertIsNotNone(store.verify_credentials("driver", "MockInitialPassword")[0])
            self.assertIsNone(store.verify_credentials("driver", "MockNewPassword")[0])

    def test_custom_first_account_and_management(self):
        with tempfile.TemporaryDirectory() as folder:
            db = str(Path(folder) / "tokens.db")
            def execute(code, data):
                output = io.StringIO()
                with patch.dict(os.environ, CARCLOUD_TOKEN_DB=db), contextlib.redirect_stdout(output), \
                        patch.object(sys, "stdin", io.StringIO(data.decode())):
                    exec(code, {})
                return output.getvalue().strip()
            def manage(op, **values):
                return cb.manage_accounts(dict(values, op=op, domain=HOST), execute)["accounts"]
            user = cb.account_input("  Car.OwNer ", "示例密码-123", "示例密码-123")
            self.assertEqual(execute(cb.ACCOUNT_CODE, json.dumps(user).encode()), "created")
            row, = manage("list")
            self.assertEqual(set(row), {"id", "username", "status", "active_sessions"})
            self.assertEqual(row["username"], "car.owner")
            self.assertEqual(len(manage("create", username="guest01", password="sample-pwd")), 2)
            with self.assertRaises(cb.BuildError):
                manage("create", username="GUEST01", password="sample-pwd")
            uid = row["id"]
            manage("reset", id=uid, username=row["username"], password="changed-pwd")
            store = token_store.TokenStore(db)
            self.assertIsNone(store.verify_credentials(row["username"], user["password"])[0])
            self.assertIsNotNone(store.verify_credentials(row["username"], "changed-pwd")[0])
            manage("logout", id=uid)
            manage("disable", id=uid)
            self.assertEqual(store.get_account(uid)["status"], "revoked")
            manage("enable", id=uid)
            self.assertEqual(store.get_account(uid)["status"], "active")
            with self.assertRaises(cb.BuildError):
                manage("delete", id=uid)

    def test_account_validation(self):
        for args in (("a", "password"), ("user", "short"), ("user", "password ", "password "),
                     ("user", "password", "password2"), ("user", "abc\ndef"), ("a;b", "password")):
            with self.assertRaises(cb.BuildError):
                cb.account_input(*args)

    def test_revisions_rollback_and_env_roundtrip(self):
        with tempfile.TemporaryDirectory() as folder:
            base = Path(folder) / "mock"
            calls = []
            fail = False

            def fake(stage, *args, **kw):
                calls.append((stage, args))
                if fail and args[0] == "up" and "--no-build" in args:
                    raise cb.BuildError("deliberate startup failure")
                if cb.ACCOUNT_CODE in args:
                    return "existing" if (base / "current").exists() else "created"
                return ""

            lock = types.SimpleNamespace(LOCK_EX=1, LOCK_NB=2, flock=lambda *args: None)
            with patch.dict(sys.modules, fcntl=lock), patch.object(cb, "preflight"), patch.object(cb, "compose", fake):
                first = cb.deploy(FULL, base)
                self.assertTrue(first["password"])
                self.assertTrue(first["require_login"])
                previous = cb.active_stage(base)
                self.assertEqual(cb.read_previous(previous), cb.configure(FULL))
                anon = cb.configure(dict(FRESH, require_login=False), cb.read_previous(previous))
                self.assertEqual(anon["CARCLOUD_REQUIRE_TOKEN"], "0")
                self.assertEqual(cb.configure(FRESH, anon)["CARCLOUD_REQUIRE_TOKEN"], "0")
                self.assertEqual(cb.configure(dict(FRESH, require_login=True), anon)["CARCLOUD_REQUIRE_TOKEN"], "1")
                with self.assertRaises(cb.BuildError):
                    cb.configure(dict(FRESH, require_login="0"))
                self.assertNotIn(FULL["XF_APIKEY"], (previous / "docker-compose.yml").read_text())
                if sys.platform != "win32":
                    self.assertEqual((previous / "carcloud.env").stat().st_mode & 0o777, 0o600)
                fail = True
                with self.assertRaisesRegex(cb.BuildError, "已恢复"):
                    cb.deploy(dict(FRESH, AI_API_KEY="second"), base)
                self.assertEqual(cb.active_stage(base), previous)
                self.assertIn((previous, ("up", "-d", "--build")), calls)
                fail = False
                second = cb.deploy(FRESH, base)
                self.assertEqual(second["password"], "")
                self.assertEqual(cb.read_previous(cb.active_stage(base)), cb.configure(FULL))


if __name__ == "__main__":
    unittest.main()
