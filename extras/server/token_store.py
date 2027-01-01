#!/usr/bin/env python3
"""CarCloud 账号、登录会话与限额管理（SQLite）。

模型：
- ``accounts``：账号本体，保存用户名、密码摘要、套餐、有效期、限额与用量；
- ``device_sessions``：每次登录签发一枚设备会话令牌（``cct_<session_id>_<secret>``），
  数据库只保存 SHA-256 摘要与可展示前缀，不保存明文；
- 退出登录/撤销会话只会让当前设备登录失效；账号本身仍可通过账号密码重新登录。

该模块同时被 relay.py 与 token_admin.py 使用。
"""
import datetime as _dt
import hashlib
import hmac
import os
import re
import secrets
import sqlite3
import time
from contextlib import contextmanager
from dataclasses import dataclass
from typing import Dict, Optional, Tuple

DEFAULT_DB = "/opt/carcloud/tokens.db"
KINDS = ("ai", "tts", "asr")
_UNSET = object()
LIMIT_COLUMNS = {
    "ai": ("ai_per_min", "ai_daily"),
    "tts": ("tts_per_min", "tts_daily"),
    "asr": ("asr_per_min", "asr_daily"),
}
USED_COLUMNS = {"ai": "ai_used", "tts": "tts_used", "asr": "asr_used"}
USERNAME_RE = re.compile(r"^[A-Za-z0-9_.@-]{2,32}$")
PASSWORD_MIN_LENGTH = 6
PASSWORD_MAX_LENGTH = 128
PBKDF2_ITERATIONS = 200_000
_DUMMY_PASSWORD_HASH = "pbkdf2_sha256$%d$%s$%s" % (
    PBKDF2_ITERATIONS,
    "00" * 16,
    "00" * 32,
)


def resolve_db_path(explicit: Optional[str] = None) -> str:
    """环境变量优先；否则仅当默认路径已存在时启用，避免本地测试误建文件。"""
    path = (explicit or os.environ.get("CARCLOUD_TOKEN_DB", "")).strip()
    if path:
        return path
    if os.path.exists(DEFAULT_DB):
        return DEFAULT_DB
    return ""


def token_hash(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def token_prefix(token: str) -> str:
    return token[:12]


def normalize_username(username: str) -> str:
    return (username or "").strip().lower()


def validate_username(username: str) -> str:
    clean = normalize_username(username)
    if not clean:
        raise ValueError("username is required")
    if not USERNAME_RE.match(clean):
        raise ValueError("username must be 2-32 chars of letters, digits, _ . @ -")
    return clean


def validate_password(password: str) -> str:
    raw = password or ""
    if len(raw) < PASSWORD_MIN_LENGTH:
        raise ValueError("password must be at least %d chars" % PASSWORD_MIN_LENGTH)
    if len(raw) > PASSWORD_MAX_LENGTH:
        raise ValueError("password is too long (max %d)" % PASSWORD_MAX_LENGTH)
    if raw.strip() != raw:
        raise ValueError("password cannot start or end with whitespace")
    return raw


def hash_password(password: str, salt_hex: Optional[str] = None) -> str:
    salt = bytes.fromhex(salt_hex) if salt_hex else secrets.token_bytes(16)
    digest = hashlib.pbkdf2_hmac(
        "sha256", password.encode("utf-8"), salt, PBKDF2_ITERATIONS
    )
    return "pbkdf2_sha256$%d$%s$%s" % (
        PBKDF2_ITERATIONS,
        salt.hex(),
        digest.hex(),
    )


def verify_password(password: str, stored: str) -> bool:
    raw = stored or ""
    parts = raw.split("$")
    if len(parts) != 4 or parts[0] != "pbkdf2_sha256":
        return False
    try:
        iterations = int(parts[1])
        salt = bytes.fromhex(parts[2])
        expected = bytes.fromhex(parts[3])
    except (TypeError, ValueError):
        return False
    if iterations <= 0 or iterations > 2_000_000:
        return False
    digest = hashlib.pbkdf2_hmac("sha256", password.encode("utf-8"), salt, iterations)
    return hmac.compare_digest(digest, expected)


def _today() -> str:
    return _dt.datetime.now(_dt.timezone.utc).strftime("%Y-%m-%d")


def _generate_token(session_id: str) -> str:
    return "cct_%s_%s" % (session_id, secrets.token_urlsafe(24))


@dataclass
class Principal:
    id: str
    name: str
    subject: str
    token_prefix: str
    plan: str
    limits: Dict[str, int]
    legacy: bool = False
    username: str = ""
    session_id: str = ""

    def limit_per_min(self, kind: str) -> int:
        return int(self.limits.get(kind + "_per_min", -1))

    def limit_daily(self, kind: str) -> int:
        return int(self.limits.get(kind + "_daily", -1))


ANONYMOUS = Principal(
    id="anonymous",
    name="anonymous",
    subject="",
    token_prefix="",
    plan="anonymous",
    limits={},
    legacy=True,
)

LEGACY_SHARED = Principal(
    id="shared",
    name="shared-client-token",
    subject="shared",
    token_prefix="",
    plan="shared",
    limits={},
    legacy=True,
)


class TokenStore:
    def __init__(self, db_path: str):
        self.db_path = db_path
        parent = os.path.dirname(os.path.abspath(db_path))
        if parent:
            os.makedirs(parent, exist_ok=True)
        self._init_schema()

    @contextmanager
    def _connect(self):
        conn = sqlite3.connect(self.db_path, timeout=10)
        conn.row_factory = sqlite3.Row
        conn.execute("PRAGMA foreign_keys=ON")
        try:
            yield conn
            conn.commit()
        except Exception:
            conn.rollback()
            raise
        finally:
            conn.close()

    def _init_schema(self) -> None:
        with self._connect() as conn:
            conn.executescript(
                """
                CREATE TABLE IF NOT EXISTS accounts (
                    id TEXT PRIMARY KEY,
                    username TEXT NOT NULL UNIQUE,
                    password_hash TEXT NOT NULL DEFAULT '',
                    name TEXT NOT NULL,
                    subject TEXT NOT NULL DEFAULT '',
                    plan TEXT NOT NULL DEFAULT 'custom',
                    created_at INTEGER NOT NULL,
                    expires_at INTEGER,
                    revoked_at INTEGER,
                    revoked_reason TEXT NOT NULL DEFAULT '',
                    ai_per_min INTEGER NOT NULL DEFAULT -1,
                    tts_per_min INTEGER NOT NULL DEFAULT -1,
                    asr_per_min INTEGER NOT NULL DEFAULT -1,
                    ai_daily INTEGER NOT NULL DEFAULT -1,
                    tts_daily INTEGER NOT NULL DEFAULT -1,
                    asr_daily INTEGER NOT NULL DEFAULT -1,
                    ai_used INTEGER NOT NULL DEFAULT 0,
                    tts_used INTEGER NOT NULL DEFAULT 0,
                    asr_used INTEGER NOT NULL DEFAULT 0,
                    usage_day TEXT NOT NULL DEFAULT '',
                    last_seen_at INTEGER,
                    last_ip TEXT NOT NULL DEFAULT ''
                );
                CREATE TABLE IF NOT EXISTS device_sessions (
                    id TEXT PRIMARY KEY,
                    account_id TEXT NOT NULL,
                    token_hash TEXT NOT NULL UNIQUE,
                    token_prefix TEXT NOT NULL,
                    device_name TEXT NOT NULL DEFAULT '',
                    platform TEXT NOT NULL DEFAULT '',
                    created_at INTEGER NOT NULL,
                    expires_at INTEGER,
                    revoked_at INTEGER,
                    revoked_reason TEXT NOT NULL DEFAULT '',
                    last_seen_at INTEGER,
                    last_ip TEXT NOT NULL DEFAULT '',
                    FOREIGN KEY(account_id) REFERENCES accounts(id) ON DELETE CASCADE
                );
                CREATE INDEX IF NOT EXISTS idx_device_sessions_account
                    ON device_sessions(account_id, revoked_at);
                CREATE TABLE IF NOT EXISTS audit (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    ts INTEGER NOT NULL,
                    token_id TEXT NOT NULL DEFAULT '',
                    action TEXT NOT NULL,
                    ip TEXT NOT NULL DEFAULT '',
                    ok INTEGER NOT NULL DEFAULT 1,
                    detail TEXT NOT NULL DEFAULT ''
                );
                CREATE INDEX IF NOT EXISTS idx_audit_token_ts ON audit(token_id, ts);
                CREATE TABLE IF NOT EXISTS qr_login_sessions (
                    session_id TEXT PRIMARY KEY,
                    scan_token_hash TEXT NOT NULL UNIQUE,
                    poll_secret_hash TEXT NOT NULL,
                    confirm_code_hash TEXT NOT NULL,
                    device_name TEXT NOT NULL DEFAULT '',
                    platform TEXT NOT NULL DEFAULT '',
                    created_at INTEGER NOT NULL,
                    expires_at INTEGER NOT NULL,
                    status TEXT NOT NULL DEFAULT 'pending',
                    attempts INTEGER NOT NULL DEFAULT 0,
                    source_token_id TEXT NOT NULL DEFAULT '',
                    issued_token_id TEXT NOT NULL DEFAULT '',
                    confirmed_at INTEGER,
                    consumed_at INTEGER,
                    client_ip TEXT NOT NULL DEFAULT ''
                );
                CREATE INDEX IF NOT EXISTS idx_qr_login_expires ON qr_login_sessions(expires_at);
                """
            )
            columns = {str(r["name"]) for r in conn.execute("PRAGMA table_info(accounts)").fetchall()}
            if "password_plain" in columns:
                # 升级旧库时保留密码摘要和有效会话。旧 SQLite 无法删列时仅保留空列。
                conn.execute("PRAGMA secure_delete=ON")
                conn.execute("UPDATE accounts SET password_plain='' WHERE password_plain<>''")
                if sqlite3.sqlite_version_info >= (3, 35, 0):
                    conn.execute("ALTER TABLE accounts DROP COLUMN password_plain")
        self._migrate_legacy_tokens()

    def _migrate_legacy_tokens(self) -> None:
        """把旧版“令牌即账号”记录迁移成账号（不保留旧令牌作为登录会话）。

        旧令牌可能来自构建期内置或历史签发，迁移后不再通过 authenticate 校验；
        管理员需在发布中心为账号设置用户名和登录密码，用户再通过账号密码或扫码登录。
        """
        with self._connect() as conn:
            if conn.execute("SELECT 1 FROM accounts LIMIT 1").fetchone():
                return
            legacy = conn.execute(
                "SELECT name FROM sqlite_master WHERE type='table' AND name='tokens'"
            ).fetchone()
            if legacy is None:
                return
            rows = conn.execute("SELECT * FROM tokens ORDER BY created_at").fetchall()
            if not rows:
                return
            now = int(time.time())
            for row in rows:
                data = dict(row)
                account_id = str(data.get("id") or secrets.token_hex(4))
                username = "user_%s" % account_id
                conn.execute(
                    """
                    INSERT OR IGNORE INTO accounts(
                        id, username, password_hash, name, subject, plan,
                        created_at, expires_at, revoked_at, revoked_reason,
                        ai_per_min, tts_per_min, asr_per_min,
                        ai_daily, tts_daily, asr_daily,
                        ai_used, tts_used, asr_used, usage_day,
                        last_seen_at, last_ip
                    ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """,
                    (
                        account_id,
                        username,
                        "",
                        str(data.get("name") or "未命名账号"),
                        str(data.get("subject") or ""),
                        str(data.get("plan") or "custom"),
                        int(data.get("created_at") or now),
                        data.get("expires_at"),
                        data.get("revoked_at"),
                        str(data.get("revoked_reason") or ""),
                        int(data.get("ai_per_min", -1)),
                        int(data.get("tts_per_min", -1)),
                        int(data.get("asr_per_min", -1)),
                        int(data.get("ai_daily", -1)),
                        int(data.get("tts_daily", -1)),
                        int(data.get("asr_daily", -1)),
                        int(data.get("ai_used", 0)),
                        int(data.get("tts_used", 0)),
                        int(data.get("asr_used", 0)),
                        str(data.get("usage_day") or ""),
                        data.get("last_seen_at"),
                        str(data.get("last_ip") or ""),
                    ),
                )
            conn.execute(
                "INSERT INTO audit(ts, token_id, action, ip, ok, detail) VALUES (?,?,?,?,?,?)",
                (now, "", "migrate_accounts", "", 1, "legacy_tokens=%d" % len(rows)),
            )

    @staticmethod
    def _login_hash(value: str) -> str:
        return hashlib.sha256((value or "").encode("utf-8")).hexdigest()

    @staticmethod
    def _qr_session_public(row: sqlite3.Row) -> Dict[str, object]:
        rec = dict(row)
        for key in ("scan_token_hash", "poll_secret_hash", "confirm_code_hash"):
            rec.pop(key, None)
        return rec

    def _add_audit(self, conn, token_id: str, action: str, ip: str = "",
                   ok: bool = True, detail: str = "", now: Optional[int] = None) -> None:
        conn.execute(
            "INSERT INTO audit(ts, token_id, action, ip, ok, detail) VALUES (?,?,?,?,?,?)",
            (
                int(now if now is not None else time.time()),
                token_id or "",
                action,
                (ip or "")[:64],
                1 if ok else 0,
                (detail or "")[:500],
            ),
        )

    # ------------------------------------------------------------------ 管理操作

    def _new_account_id(self, conn) -> str:
        for _ in range(12):
            candidate = secrets.token_hex(4)
            if conn.execute("SELECT 1 FROM accounts WHERE id=?", (candidate,)).fetchone() is None:
                return candidate
        raise RuntimeError("failed to allocate account id")

    def create_account(
        self,
        username: str,
        password: str,
        name: str = "",
        subject: str = "",
        plan: str = "custom",
        expires_days: Optional[int] = None,
        limits: Optional[Dict[str, int]] = None,
        account_id: Optional[str] = None,
        expires_at=_UNSET,
    ) -> Dict[str, object]:
        clean_username = validate_username(username)
        clean_password = validate_password(password)
        clean_name = (name or "").strip() or clean_username
        if len(clean_name) > 80:
            raise ValueError("name is too long (max 80)")
        clean_subject = (subject or "").strip()
        if len(clean_subject) > 120:
            raise ValueError("subject is too long (max 120)")
        clean_plan = (plan or "custom").strip() or "custom"
        if len(clean_plan) > 64:
            raise ValueError("plan is too long (max 64)")
        limits = limits or {}
        now = int(time.time())
        if expires_at is not _UNSET:
            if expires_at is None:
                resolved_expires = None
            else:
                resolved_expires = int(expires_at)
                if resolved_expires <= 0:
                    raise ValueError("expires_at must be positive")
        elif expires_days is not None:
            if int(expires_days) <= 0:
                raise ValueError("expires_days must be positive")
            resolved_expires = now + int(expires_days) * 86400
        else:
            resolved_expires = None
        password_hash = hash_password(clean_password)
        with self._connect() as conn:
            tid = account_id or self._new_account_id(conn)
            try:
                conn.execute(
                    """
                    INSERT INTO accounts(
                        id, username, password_hash, name, subject, plan,
                        created_at, expires_at, ai_per_min, tts_per_min, asr_per_min,
                        ai_daily, tts_daily, asr_daily
                    ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """,
                    (
                        tid,
                        clean_username,
                        password_hash,
                        clean_name,
                        clean_subject,
                        clean_plan,
                        now,
                        resolved_expires,
                        int(limits.get("ai_per_min", -1)),
                        int(limits.get("tts_per_min", -1)),
                        int(limits.get("asr_per_min", -1)),
                        int(limits.get("ai_daily", -1)),
                        int(limits.get("tts_daily", -1)),
                        int(limits.get("asr_daily", -1)),
                    ),
                )
            except sqlite3.IntegrityError:
                raise ValueError("username already exists")
            self._add_audit(conn, tid, "create_account", "", True,
                            "username=%s subject=%s" % (clean_username, clean_subject), now)
        rec = self.get_account(tid)
        if rec is None:
            raise RuntimeError("account not found after insert")
        return rec

    def issue_session(
        self,
        account_id: str,
        device_name: str = "",
        platform: str = "",
        ip: str = "",
    ) -> Optional[str]:
        now = int(time.time())
        with self._connect() as conn:
            conn.execute("BEGIN IMMEDIATE")
            row = conn.execute("SELECT * FROM accounts WHERE id=?", (account_id,)).fetchone()
            if row is None or row["revoked_at"] is not None:
                return None
            if row["expires_at"] is not None and now >= int(row["expires_at"]):
                return None
            return self._issue_session_locked(
                conn, row, device_name, platform, ip, now
            )

    def _issue_session_locked(self, conn, account_row, device_name: str,
                              platform: str, ip: str, now: int) -> str:
        sid = ""
        for _ in range(12):
            candidate = secrets.token_hex(4)
            if conn.execute("SELECT 1 FROM device_sessions WHERE id=?", (candidate,)).fetchone() is None:
                sid = candidate
                break
        if not sid:
            raise RuntimeError("failed to allocate session id")
        token = _generate_token(sid)
        conn.execute(
            """
            INSERT INTO device_sessions(
                id, account_id, token_hash, token_prefix, device_name, platform,
                created_at, expires_at, last_ip
            ) VALUES (?,?,?,?,?,?,?,?,?)
            """,
            (
                sid,
                str(account_row["id"]),
                token_hash(token),
                token_prefix(token),
                (device_name or "").strip()[:64],
                (platform or "").strip()[:32],
                now,
                account_row["expires_at"],
                (ip or "")[:64],
            ),
        )
        self._add_audit(
            conn, str(account_row["id"]), "issue_session", ip, True,
            "session=%s device=%s platform=%s" % (
                sid, (device_name or "")[:40], (platform or "")[:20]
            ),
            now,
        )
        return token

    def issue(
        self,
        name: str,
        subject: str = "",
        plan: str = "custom",
        expires_days: Optional[int] = None,
        limits: Optional[Dict[str, int]] = None,
        token_id: Optional[str] = None,
        username: Optional[str] = None,
        password: Optional[str] = None,
        device_name: str = "test-device",
        platform: str = "test",
    ) -> Tuple[str, Dict[str, object]]:
        """兼容测试/脚本的便捷方法：创建账号并签发一枚登录会话。"""
        if not username:
            base = token_id or secrets.token_hex(4)
            username = "user_%s" % base
        if not password:
            password = secrets.token_urlsafe(12)
        rec = self.create_account(
            username=username,
            password=password,
            name=name,
            subject=subject,
            plan=plan,
            expires_days=expires_days,
            limits=limits,
            account_id=token_id,
        )
        token = self.issue_session(rec["id"], device_name=device_name, platform=platform)
        if not token:
            raise RuntimeError("account not active after creation")
        return token, rec

    def get_record(self, token_id: str) -> Optional[Dict[str, object]]:
        """内部使用：返回账号原始记录（包含密码摘要，调用方不要直接输出）。"""
        with self._connect() as conn:
            row = conn.execute("SELECT * FROM accounts WHERE id=?", (token_id,)).fetchone()
        return dict(row) if row else None

    def list_tokens(self, include_revoked: bool = True) -> list:
        return self.list_accounts(include_revoked=include_revoked)

    def _account_public(self, rec: Dict[str, object], conn=None) -> Dict[str, object]:
        row = dict(rec)
        password_hash = str(row.pop("password_hash", "") or "")
        row["has_password"] = bool(password_hash)
        row.pop("password_plain", None)
        expires_at = row.get("expires_at")
        now = int(time.time())
        if row.get("revoked_at") is not None:
            status = "revoked"
        elif expires_at is not None and int(expires_at) <= now:
            status = "expired"
        else:
            status = "active"
        row["status"] = status
        row["usage"] = self.usage(self._principal_from_row(rec))
        if conn is not None:
            active = conn.execute(
                """
                SELECT COUNT(*) FROM device_sessions
                 WHERE account_id=? AND revoked_at IS NULL
                   AND (expires_at IS NULL OR expires_at > ?)
                """,
                (row.get("id"), now),
            ).fetchone()[0]
            row["active_sessions"] = int(active)
        return row

    def list_accounts(self, include_revoked: bool = True) -> list:
        """管理界面使用的账号列表：移除密码摘要，并附带状态、用量与活跃会话数。"""
        with self._connect() as conn:
            sql = "SELECT * FROM accounts"
            if not include_revoked:
                sql += " WHERE revoked_at IS NULL"
            sql += " ORDER BY created_at DESC"
            rows = conn.execute(sql).fetchall()
            return [self._account_public(dict(r), conn) for r in rows]

    def get_account(self, token_id: str) -> Optional[Dict[str, object]]:
        with self._connect() as conn:
            row = conn.execute("SELECT * FROM accounts WHERE id=?", (token_id,)).fetchone()
            if row is None:
                return None
            return self._account_public(dict(row), conn)

    def update_account(
        self,
        token_id: str,
        *,
        username: Optional[str] = None,
        password: Optional[str] = None,
        name: Optional[str] = None,
        subject: Optional[str] = None,
        plan: Optional[str] = None,
        expires_at=_UNSET,
        limits: Optional[Dict[str, int]] = None,
        audit_detail: str = "",
    ) -> bool:
        """编辑账号用户名/密码、展示信息、套餐、有效期与限额；不会改动登录会话状态。"""
        updates: Dict[str, object] = {}
        detail_parts = []
        if username is not None:
            clean = validate_username(username)
            updates["username"] = clean
            detail_parts.append("username=%s" % clean)
        if password is not None and str(password) != "":
            clean_password = validate_password(str(password))
            updates["password_hash"] = hash_password(clean_password)
            detail_parts.append("password=updated")
        if name is not None:
            clean = str(name).strip()
            if not clean:
                raise ValueError("name is required")
            if len(clean) > 80:
                raise ValueError("name is too long (max 80)")
            updates["name"] = clean
            detail_parts.append("name=%s" % clean)
        if subject is not None:
            clean = str(subject).strip()
            if len(clean) > 120:
                raise ValueError("subject is too long (max 120)")
            updates["subject"] = clean
            detail_parts.append("subject=%s" % clean)
        if plan is not None:
            clean = str(plan).strip()
            if not clean:
                raise ValueError("plan is required")
            if len(clean) > 64:
                raise ValueError("plan is too long (max 64)")
            updates["plan"] = clean
            detail_parts.append("plan=%s" % clean)
        if expires_at is not _UNSET:
            if expires_at is None:
                updates["expires_at"] = None
                detail_parts.append("expires_at=never")
            else:
                try:
                    ts = int(expires_at)
                except (TypeError, ValueError):
                    raise ValueError("expires_at must be a unix timestamp or null")
                if ts <= 0:
                    raise ValueError("expires_at must be positive")
                updates["expires_at"] = ts
                detail_parts.append(
                    "expires_at=%s" % _dt.datetime.fromtimestamp(ts, _dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
                )
        allowed_limits = {
            "ai_per_min", "tts_per_min", "asr_per_min",
            "ai_daily", "tts_daily", "asr_daily",
        }
        for key, value in (limits or {}).items():
            if key not in allowed_limits:
                continue
            try:
                num = int(value)
            except (TypeError, ValueError):
                raise ValueError("%s must be an integer" % key)
            if num < -1:
                raise ValueError("%s must be >= -1" % key)
            updates[key] = num
            detail_parts.append("%s=%s" % (key, num))
        if not updates:
            return False
        sql = "UPDATE accounts SET " + ", ".join("%s=?" % k for k in updates) + " WHERE id=?"
        now = int(time.time())
        detail = (audit_detail or "").strip()
        if detail_parts:
            detail = (detail + " " if detail else "") + ",".join(detail_parts)
        with self._connect() as conn:
            try:
                cur = conn.execute(sql, list(updates.values()) + [token_id])
            except sqlite3.IntegrityError:
                raise ValueError("username already exists")
            if cur.rowcount:
                self._add_audit(conn, token_id, "update", "", True, detail, now)
        return bool(cur.rowcount)

    def restore(self, token_id: str, reason: str = "") -> bool:
        """恢复已撤销账号；已退出的设备会话不会恢复，需重新登录。"""
        now = int(time.time())
        with self._connect() as conn:
            cur = conn.execute(
                "UPDATE accounts SET revoked_at=NULL, revoked_reason='' WHERE id=? AND revoked_at IS NOT NULL",
                (token_id,),
            )
            if cur.rowcount:
                self._add_audit(conn, token_id, "restore", "", True, reason, now)
        return bool(cur.rowcount)

    def revoke(self, token_id: str, reason: str = "") -> bool:
        now = int(time.time())
        with self._connect() as conn:
            cur = conn.execute(
                "UPDATE accounts SET revoked_at=?, revoked_reason=? WHERE id=? AND revoked_at IS NULL",
                (now, (reason or "").strip()[:200], token_id),
            )
            if cur.rowcount:
                conn.execute("UPDATE qr_login_sessions SET status='expired' WHERE source_token_id=? AND status='approved'",
                             (token_id,))
                conn.execute(
                    """
                    UPDATE device_sessions SET revoked_at=?, revoked_reason='account revoked'
                     WHERE account_id=? AND revoked_at IS NULL
                    """,
                    (now, token_id),
                )
                self._add_audit(conn, token_id, "revoke", "", True, reason, now)
        return bool(cur.rowcount)

    def revoke_sessions(self, account_id: str, reason: str = "", ip: str = "") -> int:
        """退出该账号所有设备（撤销全部活跃登录会话）；账号仍可重新登录。"""
        now = int(time.time())
        with self._connect() as conn:
            cur = conn.execute(
                """
                UPDATE device_sessions SET revoked_at=?, revoked_reason=?
                 WHERE account_id=? AND revoked_at IS NULL
                """,
                (now, (reason or "").strip()[:200], account_id),
            )
            count = int(cur.rowcount or 0)
            conn.execute("UPDATE qr_login_sessions SET status='expired' WHERE source_token_id=? AND status='approved'",
                         (account_id,))
            self._add_audit(
                conn, account_id, "revoke_sessions", ip, True,
                "count=%d reason=%s" % (count, (reason or "")[:100]), now,
            )
        return count

    def set_limits(self, token_id: str, limits: Dict[str, int]) -> bool:
        allowed = {
            "ai_per_min", "tts_per_min", "asr_per_min",
            "ai_daily", "tts_daily", "asr_daily",
        }
        updates = {k: int(v) for k, v in limits.items() if k in allowed}
        if not updates:
            return False
        sql = "UPDATE accounts SET " + ", ".join("%s=?" % k for k in updates) + " WHERE id=?"
        with self._connect() as conn:
            cur = conn.execute(sql, list(updates.values()) + [token_id])
        return bool(cur.rowcount)

    # ------------------------------------------------------------------ 凭据与鉴权

    def has_any_tokens(self) -> bool:
        with self._connect() as conn:
            row = conn.execute("SELECT 1 FROM accounts LIMIT 1").fetchone()
        return row is not None

    def verify_credentials(
        self, username: str, password: str, ip: str = ""
    ) -> Tuple[Optional[Principal], str]:
        """校验账号密码；不签发会话。返回 (principal, 失败原因)。"""
        clean_username = normalize_username(username)
        raw_password = password or ""
        now = int(time.time())
        with self._connect() as conn:
            row = None
            if clean_username and raw_password:
                row = conn.execute(
                    "SELECT * FROM accounts WHERE username=?", (clean_username,)
                ).fetchone()
            if row is None:
                # 做一次等价哈希，避免通过响应时间枚举用户名
                verify_password(raw_password or "x", _DUMMY_PASSWORD_HASH)
                self._add_audit(conn, "", "login", ip, False, "invalid", now)
                return None, "invalid"
            stored_hash = str(row["password_hash"] or "")
            if not stored_hash:
                self._add_audit(conn, str(row["id"]), "login", ip, False, "no_password", now)
                return None, "no_password"
            if not verify_password(raw_password, stored_hash):
                self._add_audit(conn, str(row["id"]), "login", ip, False, "invalid", now)
                return None, "invalid"
            if row["revoked_at"] is not None:
                self._add_audit(conn, str(row["id"]), "login", ip, False, "revoked", now)
                return None, "revoked"
            if row["expires_at"] is not None and now >= int(row["expires_at"]):
                self._add_audit(conn, str(row["id"]), "login", ip, False, "expired", now)
                return None, "expired"
            conn.execute(
                "UPDATE accounts SET last_seen_at=?, last_ip=? WHERE id=?",
                (now, (ip or "")[:64], row["id"]),
            )
            self._add_audit(conn, str(row["id"]), "login", ip, True, "password", now)
            principal = self._principal_from_row(row)
        return principal, ""

    def authenticate(
        self, token: str, ip: str = ""
    ) -> Tuple[Optional[Principal], str]:
        """校验设备会话令牌并返回 principal 与失败原因；不消耗日配额。"""
        raw = (token or "").strip()
        if not raw:
            return None, "missing"
        digest = token_hash(raw)
        now = int(time.time())
        with self._connect() as conn:
            sess = conn.execute(
                "SELECT * FROM device_sessions WHERE token_hash=?", (digest,)
            ).fetchone()
            if sess is None:
                return None, "invalid"
            account = conn.execute(
                "SELECT * FROM accounts WHERE id=?", (sess["account_id"],)
            ).fetchone()
            if account is None:
                return None, "invalid"
            if sess["revoked_at"] is not None:
                self._add_audit(conn, str(account["id"]), "auth", ip, False, "session revoked", now)
                return None, "revoked"
            if account["revoked_at"] is not None:
                self._add_audit(conn, str(account["id"]), "auth", ip, False, "revoked", now)
                return None, "revoked"
            if account["expires_at"] is not None and now >= int(account["expires_at"]):
                self._add_audit(conn, str(account["id"]), "auth", ip, False, "expired", now)
                return None, "expired"
            if sess["expires_at"] is not None and now >= int(sess["expires_at"]):
                self._add_audit(conn, str(account["id"]), "auth", ip, False, "session expired", now)
                return None, "expired"
            conn.execute(
                "UPDATE device_sessions SET last_seen_at=?, last_ip=? WHERE id=?",
                (now, (ip or "")[:64], sess["id"]),
            )
            conn.execute(
                "UPDATE accounts SET last_seen_at=?, last_ip=? WHERE id=?",
                (now, (ip or "")[:64], account["id"]),
            )
            principal = self._principal_from_row(account, session_id=str(sess["id"]))
            principal.token_prefix = str(sess["token_prefix"] or "")
        return principal, ""

    def revoke_session_by_token(
        self, token: str, reason: str = "logout", ip: str = ""
    ) -> bool:
        raw = (token or "").strip()
        if not raw:
            return False
        now = int(time.time())
        with self._connect() as conn:
            sess = conn.execute(
                "SELECT * FROM device_sessions WHERE token_hash=?", (token_hash(raw),)
            ).fetchone()
            if sess is None:
                return False
            cur = conn.execute(
                """
                UPDATE device_sessions SET revoked_at=?, revoked_reason=?
                 WHERE id=? AND revoked_at IS NULL
                """,
                (now, (reason or "logout")[:200], sess["id"]),
            )
            if cur.rowcount:
                self._add_audit(
                    conn, str(sess["account_id"]), "logout", ip, True,
                    "session=%s reason=%s" % (sess["id"], (reason or "logout")[:100]), now,
                )
            return bool(cur.rowcount)

    @staticmethod
    def _principal_from_row(row, session_id: str = "") -> Principal:
        limits: Dict[str, int] = {}
        for kind in KINDS:
            per_min, daily = LIMIT_COLUMNS[kind]
            limits[kind + "_per_min"] = int(row[per_min])
            limits[kind + "_daily"] = int(row[daily])
        return Principal(
            id=str(row["id"]),
            name=str(row["name"]),
            subject=str(row["subject"]),
            token_prefix="",
            plan=str(row["plan"]),
            limits=limits,
            legacy=False,
            username=str(row["username"] or ""),
            session_id=session_id,
        )

    def consume(
        self, principal: Principal, kind: str, amount: int = 1, ip: str = ""
    ) -> Tuple[bool, int]:
        """检查并消耗日配额，返回 (是否允许, 剩余次数或 -1 表示不限)。"""
        if principal.legacy or kind not in KINDS:
            return True, -1
        column = USED_COLUMNS[kind]
        limit = principal.limit_daily(kind)
        today = _today()
        now = int(time.time())
        with self._connect() as conn:
            conn.execute("BEGIN IMMEDIATE")
            row = conn.execute(
                "SELECT usage_day, %s FROM accounts WHERE id=?" % column, (principal.id,)
            ).fetchone()
            if row is None:
                conn.rollback()
                return False, 0
            used = int(row[column]) if row["usage_day"] == today else 0
            if limit >= 0 and used + amount > limit:
                self._add_audit(
                    conn, principal.id, kind, ip, False,
                    "daily quota exceeded", now,
                )
                conn.commit()
                return False, max(0, limit - used)
            new_used = used + amount
            conn.execute(
                "UPDATE accounts SET %s=?, usage_day=? WHERE id=?" % column,
                (new_used, today, principal.id),
            )
            conn.commit()
        remaining = -1 if limit < 0 else max(0, limit - new_used)
        return True, remaining

    def usage(self, principal: Principal) -> Dict[str, Dict[str, int]]:
        if principal.legacy:
            return {k: {"used": -1, "daily_limit": -1, "remaining": -1} for k in KINDS}
        today = _today()
        result: Dict[str, Dict[str, int]] = {}
        with self._connect() as conn:
            row = conn.execute("SELECT * FROM accounts WHERE id=?", (principal.id,)).fetchone()
        if row is None:
            return result
        for kind in KINDS:
            used = int(row[USED_COLUMNS[kind]]) if row["usage_day"] == today else 0
            limit = int(row[LIMIT_COLUMNS[kind][1]])
            result[kind] = {
                "used": used,
                "daily_limit": limit,
                "remaining": -1 if limit < 0 else max(0, limit - used),
            }
        return result

    # ------------------------------------------------------------------ 扫码登录（车机二维码 + 手机确认码）

    QR_MAX_ATTEMPTS = 5

    def create_qr_login(
        self,
        device_name: str = "",
        platform: str = "",
        client_ip: str = "",
        ttl: int = 180,
    ) -> Dict[str, object]:
        """创建扫码登录会话；返回明文 scan_token/poll_secret/confirm_code，数据库只存摘要。"""
        now = int(time.time())
        ttl = max(60, min(600, int(ttl or 180)))
        session_id = secrets.token_hex(12)
        scan_token = secrets.token_urlsafe(24)
        poll_secret = secrets.token_urlsafe(24)
        confirm_code = "%06d" % secrets.randbelow(1_000_000)
        expires_at = now + ttl
        with self._connect() as conn:
            conn.execute("DELETE FROM qr_login_sessions WHERE expires_at < ?", (now - 86400,))
            conn.execute(
                """
                INSERT INTO qr_login_sessions(
                    session_id, scan_token_hash, poll_secret_hash, confirm_code_hash,
                    device_name, platform, created_at, expires_at, status, client_ip
                ) VALUES (?,?,?,?,?,?,?,?,?,?)
                """,
                (
                    session_id,
                    self._login_hash(scan_token),
                    self._login_hash(poll_secret),
                    self._login_hash(confirm_code),
                    (device_name or "").strip()[:64],
                    (platform or "").strip()[:32],
                    now,
                    expires_at,
                    "pending",
                    (client_ip or "")[:64],
                ),
            )
        return {
            "session_id": session_id,
            "scan_token": scan_token,
            "poll_secret": poll_secret,
            "confirm_code": confirm_code,
            "expires_at": expires_at,
            "expires_in": ttl,
        }

    def find_qr_login_by_scan(self, scan_token: str) -> Optional[Dict[str, object]]:
        if not scan_token:
            return None
        with self._connect() as conn:
            row = conn.execute(
                "SELECT * FROM qr_login_sessions WHERE scan_token_hash=?",
                (self._login_hash(scan_token),),
            ).fetchone()
        return self._qr_session_public(row) if row else None

    def active_principal(self, token_id: str) -> Optional[Principal]:
        if not token_id:
            return None
        now = int(time.time())
        with self._connect() as conn:
            row = conn.execute("SELECT * FROM accounts WHERE id=?", (token_id,)).fetchone()
        if row is None or row["revoked_at"] is not None:
            return None
        if row["expires_at"] is not None and now >= int(row["expires_at"]):
            return None
        return self._principal_from_row(row)

    def confirm_qr_login(
        self,
        scan_token: str,
        confirm_code: str,
        source_token_id: str,
        client_ip: str = "",
    ) -> Tuple[str, Optional[Dict[str, object]]]:
        """手机确认页提交：校验确认码与账号，批准本次扫码会话。

        source_token_id 现为账号 ID（调用方需先校验用户名/密码）。
        返回值 status: approved / bad_code / locked / expired / invalid / approved_state / invalid_account。
        """
        now = int(time.time())
        code = (confirm_code or "").strip()
        scan_hash = self._login_hash(scan_token)
        with self._connect() as conn:
            conn.execute("BEGIN IMMEDIATE")
            row = conn.execute(
                "SELECT * FROM qr_login_sessions WHERE scan_token_hash=?", (scan_hash,)
            ).fetchone()
            if row is None:
                return "invalid", None
            status = str(row["status"])
            if status != "pending":
                return status, self._qr_session_public(row)
            if now >= int(row["expires_at"]):
                conn.execute(
                    "UPDATE qr_login_sessions SET status='expired' WHERE session_id=?",
                    (row["session_id"],),
                )
                return "expired", self._qr_session_public(row)
            attempts = int(row["attempts"])
            if attempts >= self.QR_MAX_ATTEMPTS:
                conn.execute(
                    "UPDATE qr_login_sessions SET status='locked' WHERE session_id=?",
                    (row["session_id"],),
                )
                return "locked", self._qr_session_public(row)
            expected = str(row["confirm_code_hash"])
            if not hmac.compare_digest(expected, self._login_hash(code)):
                attempts += 1
                new_status = "locked" if attempts >= self.QR_MAX_ATTEMPTS else "pending"
                conn.execute(
                    "UPDATE qr_login_sessions SET attempts=?, status=?, client_ip=? WHERE session_id=?",
                    (attempts, new_status, (client_ip or "")[:64], row["session_id"]),
                )
                return ("locked" if new_status == "locked" else "bad_code"), None
            source = conn.execute(
                "SELECT * FROM accounts WHERE id=?", (source_token_id,)
            ).fetchone()
            if source is None or source["revoked_at"] is not None:
                return "invalid_account", None
            if source["expires_at"] is not None and now >= int(source["expires_at"]):
                return "invalid_account", None
            cur = conn.execute(
                """
                UPDATE qr_login_sessions
                   SET status='approved', source_token_id=?, confirmed_at=?, attempts=attempts+1,
                       client_ip=?
                 WHERE session_id=? AND status='pending'
                """,
                (source_token_id, now, (client_ip or "")[:64], row["session_id"]),
            )
            if not cur.rowcount:
                return "invalid", None
            row2 = conn.execute(
                "SELECT * FROM qr_login_sessions WHERE session_id=?", (row["session_id"],)
            ).fetchone()
            return "approved", self._qr_session_public(row2)

    def poll_qr_login(
        self,
        session_id: str,
        poll_secret: str,
        client_ip: str = "",
    ) -> Tuple[str, Optional[Dict[str, object]]]:
        """车机轮询；approved 时为该账号签发一枚独立设备会话并一次性返回明文。"""
        now = int(time.time())
        with self._connect() as conn:
            conn.execute("BEGIN IMMEDIATE")
            row = conn.execute(
                "SELECT * FROM qr_login_sessions WHERE session_id=?", (session_id,)
            ).fetchone()
            if row is None:
                return "invalid", None
            if not hmac.compare_digest(
                str(row["poll_secret_hash"]), self._login_hash(poll_secret)
            ):
                return "unauthorized", None
            status = str(row["status"])
            if status == "pending":
                if now >= int(row["expires_at"]):
                    conn.execute(
                        "UPDATE qr_login_sessions SET status='expired' WHERE session_id=?",
                        (session_id,),
                    )
                    return "expired", None
                return "pending", {"expires_in": max(0, int(row["expires_at"]) - now)}
            if status in ("expired", "locked"):
                return "expired", None
            if status == "consumed":
                return "consumed", None
            if status != "approved":
                return "invalid", None

            source = conn.execute(
                "SELECT * FROM accounts WHERE id=?", (row["source_token_id"],)
            ).fetchone()
            if (
                source is None
                or source["revoked_at"] is not None
                or (source["expires_at"] is not None and now >= int(source["expires_at"]))
            ):
                conn.execute(
                    "UPDATE qr_login_sessions SET status='expired' WHERE session_id=?",
                    (session_id,),
                )
                return "invalid_account", None
            new_token = self._issue_session_locked(
                conn,
                source,
                str(row["device_name"] or ""),
                str(row["platform"] or ""),
                client_ip,
                now,
            )
            sid = new_token.split("_")[1] if new_token.startswith("cct_") else ""
            conn.execute(
                """
                UPDATE qr_login_sessions
                   SET status='consumed', issued_token_id=?, consumed_at=?, client_ip=?
                 WHERE session_id=? AND status='approved'
                """,
                (sid, now, (client_ip or "")[:64], session_id),
            )
            self._add_audit(
                conn, str(source["id"]), "qr_login", client_ip, True,
                "session=%s device=%s" % (sid, str(row["device_name"] or "")[:40]), now,
            )
            principal = self._principal_from_row(source, session_id=sid)
        return "approved", {"token": new_token, "principal": principal}

    def audit_log(self, token_id: str = "", limit: int = 50) -> list:
        sql = "SELECT * FROM audit"
        args: list = []
        if token_id:
            sql += " WHERE token_id=?"
            args.append(token_id)
        sql += " ORDER BY id DESC LIMIT ?"
        args.append(max(1, min(500, int(limit))))
        with self._connect() as conn:
            rows = conn.execute(sql, args).fetchall()
        return [dict(r) for r in rows]

    def audit(
        self, token_id: str, action: str, ip: str = "", ok: bool = True, detail: str = ""
    ) -> None:
        with self._connect() as conn:
            self._add_audit(conn, token_id, action, ip, ok, detail)
