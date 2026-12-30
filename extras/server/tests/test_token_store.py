import os
import sqlite3
import sys
import tempfile
import time
import unittest
from contextlib import closing

SERVER_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, SERVER_DIR)
import token_store  # noqa: E402


class TokenStoreTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.db_path = os.path.join(self.tmp.name, "tokens.db")
        self.store = token_store.TokenStore(self.db_path)

    def tearDown(self):
        self.tmp.cleanup()

    def test_remove_legacy_plain_password_preserves_login(self):
        self.store.create_account("migrate", "samplepass", name="migration")
        with closing(sqlite3.connect(self.db_path)) as conn:
            conn.execute("ALTER TABLE accounts ADD COLUMN password_plain TEXT NOT NULL DEFAULT ''")
            conn.execute("UPDATE accounts SET password_plain='samplepass'")
            conn.commit()
        migrated = token_store.TokenStore(self.db_path)
        self.assertIsNotNone(migrated.verify_credentials("migrate", "samplepass")[0])
        row = migrated.list_accounts()[0]
        self.assertFalse({"password", "password_plain", "password_hash"}.intersection(row))
        with closing(sqlite3.connect(self.db_path)) as conn:
            self.assertNotIn("samplepass", conn.execute("SELECT * FROM accounts").fetchone())

    def test_create_account_login_and_sessions(self):
        rec = self.store.create_account(
            "DriVer", "secret123", name="车主车机", subject="车主", plan="custom",
            limits={"ai_daily": 3},
        )
        self.assertEqual(rec["username"], "driver")
        self.assertTrue(rec["has_password"])
        self.assertNotIn("password_hash", rec)
        with closing(sqlite3.connect(self.db_path)) as conn:
            stored = conn.execute(
                "SELECT password_hash FROM accounts WHERE id=?", (rec["id"],)
            ).fetchone()[0]
            audits = [r[0] for r in conn.execute("SELECT action FROM audit").fetchall()]
        self.assertNotIn("secret123", stored)
        self.assertTrue(stored.startswith("pbkdf2_sha256$"))
        self.assertIn("create_account", audits)

        principal, reason = self.store.verify_credentials("driver", "wrong-pass")
        self.assertIsNone(principal)
        self.assertEqual(reason, "invalid")
        principal, reason = self.store.verify_credentials("DRIVER", "secret123", "10.0.0.2")
        self.assertIsNotNone(principal)
        self.assertEqual(reason, "")
        self.assertEqual(principal.username, "driver")
        self.assertEqual(principal.limit_daily("ai"), 3)

        token1 = self.store.issue_session(rec["id"], "车机", "android", "10.0.0.2")
        token2 = self.store.issue_session(rec["id"], "手机", "android", "10.0.0.3")
        self.assertIsNotNone(token1)
        self.assertIsNotNone(token2)
        self.assertNotEqual(token1, token2)
        p1, _ = self.store.authenticate(token1, "10.0.0.2")
        p2, _ = self.store.authenticate(token2, "10.0.0.3")
        self.assertEqual(p1.id, rec["id"])
        self.assertEqual(p2.id, rec["id"])
        self.assertNotEqual(p1.session_id, p2.session_id)
        self.assertEqual(self.store.get_account(rec["id"])["active_sessions"], 2)

        # 退出当前设备只撤销该会话，另一台设备仍在线；账号密码仍可重新登录
        self.assertTrue(self.store.revoke_session_by_token(token1, "logout"))
        self.assertIsNone(self.store.authenticate(token1)[0])
        self.assertEqual(self.store.authenticate(token1)[1], "revoked")
        self.assertIsNotNone(self.store.authenticate(token2)[0])
        self.assertFalse(self.store.revoke_session_by_token(token1, "logout"))

        self.assertEqual(self.store.revoke_sessions(rec["id"], "logout-all"), 1)
        self.assertEqual(self.store.authenticate(token2)[1], "revoked")
        token3 = self.store.issue_session(rec["id"], "车机", "android")
        self.assertIsNotNone(self.store.authenticate(token3)[0])

    def test_issue_helper_returns_working_session(self):
        token, rec = self.store.issue(
            "车主车机", subject="车主", plan="hosted", username="helper-user", password="helper123"
        )
        self.assertTrue(token.startswith("cct_"))
        self.assertTrue(self.store.has_any_tokens())
        principal, reason = self.store.authenticate(token, "10.0.0.2")
        self.assertIsNotNone(principal)
        self.assertEqual(reason, "")
        self.assertEqual(principal.id, rec["id"])
        self.assertEqual(principal.subject, "车主")
        self.assertEqual(principal.username, "helper-user")

    def test_revoke_expire_and_restore(self):
        token, rec = self.store.issue("device-1", expires_days=1, username="dev1", password="pass1234")
        self.assertTrue(self.store.revoke(rec["id"], "lost"))
        principal, reason = self.store.authenticate(token)
        self.assertIsNone(principal)
        self.assertEqual(reason, "revoked")
        self.assertEqual(self.store.verify_credentials("dev1", "pass1234")[1], "revoked")
        self.assertFalse(self.store.revoke(rec["id"]))
        self.assertTrue(self.store.restore(rec["id"], "back"))
        # 恢复账号不会恢复已撤销的旧会话，必须重新登录
        self.assertIsNone(self.store.authenticate(token)[0])
        relogin = self.store.issue_session(rec["id"], "车机", "android")
        self.assertIsNotNone(self.store.authenticate(relogin)[0])

        token2, rec2 = self.store.issue("device-2", expires_days=1, username="dev2", password="pass1234")
        with closing(sqlite3.connect(self.db_path)) as conn:
            conn.execute("UPDATE accounts SET expires_at=? WHERE id=?",
                         (int(time.time()) - 10, rec2["id"]))
            conn.commit()
        principal2, reason2 = self.store.authenticate(token2)
        self.assertIsNone(principal2)
        self.assertEqual(reason2, "expired")
        self.assertEqual(self.store.verify_credentials("dev2", "pass1234")[1], "expired")

    def test_daily_quota_and_remaining(self):
        token, rec = self.store.issue(
            "quota", limits={"ai_daily": 2, "ai_per_min": 5}, username="quota", password="quota123"
        )
        principal, _ = self.store.authenticate(token)
        self.assertTrue(self.store.consume(principal, "ai")[0])
        ok, remaining = self.store.consume(principal, "ai")
        self.assertTrue(ok)
        self.assertEqual(remaining, 0)
        allowed, remaining2 = self.store.consume(principal, "ai")
        self.assertFalse(allowed)
        self.assertEqual(remaining2, 0)
        usage = self.store.usage(principal)
        self.assertEqual(usage["ai"]["used"], 2)
        self.assertEqual(usage["ai"]["remaining"], 0)
        self.assertEqual(usage["tts"]["remaining"], -1)
        self.assertTrue(self.store.consume(principal, "tts")[0])

    def test_usage_resets_on_new_day(self):
        token, rec = self.store.issue(
            "daily", limits={"tts_daily": 1}, username="daily", password="daily123"
        )
        principal, _ = self.store.authenticate(token)
        self.assertTrue(self.store.consume(principal, "tts")[0])
        self.assertFalse(self.store.consume(principal, "tts")[0])
        with closing(sqlite3.connect(self.db_path)) as conn:
            conn.execute("UPDATE accounts SET usage_day='2000-01-01', tts_used=1 WHERE id=?", (rec["id"],))
            conn.commit()
        self.assertTrue(self.store.consume(principal, "tts")[0])
        self.assertEqual(self.store.usage(principal)["tts"]["used"], 1)

    def test_set_limits_and_unknown_principal(self):
        token, rec = self.store.issue("limits", username="limits", password="limits123")
        self.assertTrue(self.store.set_limits(rec["id"], {"asr_per_min": 4, "asr_daily": 9}))
        principal, _ = self.store.authenticate(token)
        self.assertEqual(principal.limit_per_min("asr"), 4)
        self.assertEqual(principal.limit_daily("asr"), 9)
        self.assertFalse(self.store.set_limits("missing", {"asr_per_min": 1}))
        self.assertFalse(self.store.set_limits(rec["id"], {"bogus": 1}))

    def test_update_account_and_list_accounts(self):
        token, rec = self.store.issue(
            "旧名称", subject="旧主体", plan="custom",
            username="olduser", password="oldpass123",
        )
        future = int(time.time()) + 30 * 86400
        ok = self.store.update_account(
            rec["id"],
            username="DriVer",
            password="newpass456",
            name="车主车机",
            subject="车主",
            plan="vip",
            expires_at=future,
            limits={"ai_per_min": 12, "tts_daily": 300, "asr_per_min": 7},
        )
        self.assertTrue(ok)
        account = self.store.get_account(rec["id"])
        self.assertNotIn("password_hash", account)
        self.assertEqual(account["username"], "driver")
        self.assertTrue(account["has_password"])
        self.assertEqual(account["name"], "车主车机")
        self.assertEqual(account["subject"], "车主")
        self.assertEqual(account["plan"], "vip")
        self.assertEqual(account["expires_at"], future)
        self.assertEqual(account["status"], "active")
        self.assertEqual(account["ai_per_min"], 12)
        self.assertEqual(account["tts_daily"], 300)
        self.assertIn("usage", account)
        self.assertIsNone(self.store.verify_credentials("olduser", "oldpass123")[0])
        self.assertIsNone(self.store.verify_credentials("driver", "oldpass123")[0])
        self.assertIsNotNone(self.store.verify_credentials("driver", "newpass456")[0])
        principal, _ = self.store.authenticate(token)
        self.assertEqual(principal.plan, "vip")
        self.assertEqual(principal.limit_per_min("ai"), 12)
        accounts = self.store.list_accounts()
        self.assertEqual(len(accounts), 1)
        self.assertNotIn("password_hash", accounts[0])
        self.assertIn("active_sessions", accounts[0])
        self.assertTrue(any(r["action"] == "update" for r in self.store.audit_log(rec["id"])))

        other = self.store.create_account("other", "other123", name="另一个")
        with self.assertRaises(ValueError):
            self.store.update_account(other["id"], username="driver")

        self.assertTrue(self.store.update_account(rec["id"], expires_at=None))
        self.assertIsNone(self.store.get_account(rec["id"])["expires_at"])
        self.assertTrue(self.store.update_account(rec["id"], expires_at=int(time.time()) - 5))
        self.assertEqual(self.store.get_account(rec["id"])["status"], "expired")
        self.assertFalse(self.store.update_account("missing", name="x"))
        with self.assertRaises(ValueError):
            self.store.update_account(rec["id"], limits={"ai_daily": -2})
        with self.assertRaises(ValueError):
            self.store.update_account(rec["id"], name="   ")
        self.assertTrue(self.store.revoke(rec["id"], "test"))
        self.assertEqual(self.store.get_account(rec["id"])["status"], "revoked")
        self.assertTrue(self.store.restore(rec["id"], "test restore"))
        self.assertIsNone(self.store.get_account(rec["id"])["revoked_at"])
        self.assertFalse(self.store.restore(rec["id"], "already active"))

    def test_credentials_validation(self):
        with self.assertRaises(ValueError):
            self.store.create_account("a", "123456")
        with self.assertRaises(ValueError):
            self.store.create_account("bad name", "123456")
        with self.assertRaises(ValueError):
            self.store.create_account("gooduser", "123")
        self.store.create_account("gooduser", "123456", name="测试")
        with self.assertRaises(ValueError):
            self.store.create_account("gooduser", "123456", name="重复")

    def test_migrate_legacy_tokens_table(self):
        legacy_path = os.path.join(self.tmp.name, "legacy.db")
        with closing(sqlite3.connect(legacy_path)) as conn:
            conn.executescript(
                """
                CREATE TABLE tokens (
                    id TEXT PRIMARY KEY, name TEXT NOT NULL, subject TEXT NOT NULL DEFAULT '',
                    token_hash TEXT NOT NULL UNIQUE, token_prefix TEXT NOT NULL,
                    plan TEXT NOT NULL DEFAULT 'custom', created_at INTEGER NOT NULL,
                    expires_at INTEGER, revoked_at INTEGER, revoked_reason TEXT NOT NULL DEFAULT '',
                    ai_per_min INTEGER NOT NULL DEFAULT -1, tts_per_min INTEGER NOT NULL DEFAULT -1,
                    asr_per_min INTEGER NOT NULL DEFAULT -1, ai_daily INTEGER NOT NULL DEFAULT -1,
                    tts_daily INTEGER NOT NULL DEFAULT -1, asr_daily INTEGER NOT NULL DEFAULT -1,
                    ai_used INTEGER NOT NULL DEFAULT 0, tts_used INTEGER NOT NULL DEFAULT 0,
                    asr_used INTEGER NOT NULL DEFAULT 0, usage_day TEXT NOT NULL DEFAULT '',
                    last_seen_at INTEGER, last_ip TEXT NOT NULL DEFAULT ''
                );
                """
            )
            old_token = "cct_legacy_oldsecret"
            conn.execute(
                "INSERT INTO tokens(id, name, subject, token_hash, token_prefix, plan, created_at, expires_at) VALUES (?,?,?,?,?,?,?,?)",
                ("abcd1234", "旧车机", "车主", token_store.token_hash(old_token),
                 old_token[:12], "custom", int(time.time()) - 100, None),
            )
            conn.commit()
        migrated = token_store.TokenStore(legacy_path)
        accounts = migrated.list_accounts()
        self.assertEqual(len(accounts), 1)
        self.assertEqual(accounts[0]["id"], "abcd1234")
        self.assertEqual(accounts[0]["username"], "user_abcd1234")
        self.assertFalse(accounts[0]["has_password"])
        # 旧令牌不再作为登录会话有效
        self.assertIsNone(migrated.authenticate(old_token)[0])
        self.assertEqual(migrated.verify_credentials("user_abcd1234", "anything")[1], "no_password")

    def test_qr_login_flow(self):
        rec = self.store.create_account(
            "driver", "secret123", name="手机账号", subject="车主",
            plan="friend", limits={"ai_daily": 3},
        )
        account = self.store.get_record(rec["id"])
        qr = self.store.create_qr_login("车机", "android", "127.0.0.1", ttl=120)
        self.assertEqual(len(qr["confirm_code"]), 6)
        self.assertIsNotNone(self.store.find_qr_login_by_scan(qr["scan_token"]))

        status, data = self.store.poll_qr_login(qr["session_id"], qr["poll_secret"])
        self.assertEqual(status, "pending")
        self.assertIn("expires_in", data)
        bad_status, _ = self.store.poll_qr_login(qr["session_id"], "wrong-poll")
        self.assertEqual(bad_status, "unauthorized")

        wrong_code = "%06d" % ((int(qr["confirm_code"]) + 1) % 1000000)
        bad, _ = self.store.confirm_qr_login(qr["scan_token"], wrong_code, account["id"])
        self.assertEqual(bad, "bad_code")
        approved, _ = self.store.confirm_qr_login(
            qr["scan_token"], qr["confirm_code"], account["id"], "127.0.0.1"
        )
        self.assertEqual(approved, "approved")

        status, issued = self.store.poll_qr_login(qr["session_id"], qr["poll_secret"])
        self.assertEqual(status, "approved")
        new_token = issued["token"]
        principal = issued["principal"]
        self.assertEqual(principal.username, "driver")
        self.assertEqual(principal.subject, "车主")
        self.assertEqual(principal.plan, "friend")
        self.assertEqual(principal.limit_daily("ai"), 3)
        self.assertIsNotNone(self.store.authenticate(new_token)[0])
        status, _ = self.store.poll_qr_login(qr["session_id"], qr["poll_secret"])
        self.assertEqual(status, "consumed")
        # 车机退出后 QR 登录会话同样失效
        self.assertTrue(self.store.revoke_session_by_token(new_token, "logout"))
        self.assertIsNone(self.store.authenticate(new_token)[0])


if __name__ == "__main__":
    unittest.main()