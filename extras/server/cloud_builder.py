"""Shanoye self-hosting wizard. Only Python's standard library runs on the host."""
from __future__ import annotations

import argparse
import getpass
import hashlib
import io
import ipaddress
import json
import os
from pathlib import Path
import re
import secrets
import shlex
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile

VERSION = "1.7"
AI_URL = "https://api.deepseek.com/chat/completions"
AI_MODEL = "deepseek-flash"
VOICE_MODEL = "qwen-audio-3.1-tts-flash"
VOICE = "longanhuan_v3.1"
REGIONS = ("beijing", "singapore", "cn-hongkong", "us-east-1")
KEYS = ("AI_API_KEY", "AMAP_KEY", "XF_APPID", "XF_APIKEY", "XF_APISECRET", "TTS_API_KEY")
EXTRAS = ("AI_API_URL", "AI_MODEL", "TTS_MODEL", "TTS_VOICE", "TTS_REGION", "TTS_BASE_URL")
XF = KEYS[2:5]
RUNTIME = ("docker-compose.yml", ".dockerignore", "Dockerfile", "requirements.txt",
           "Caddyfile.example", "geo.py", "relay.py", "service_health.py", "token_admin.py",
           "token_store.py", "tts_providers.py", "upstream.py", "qr_login.py")
APPS = {"app": "com.example.carlauncher", "voice": "com.shanoye.voice",
        "island": "com.shanoye.island", "wallpaper": "com.example.carwallpaper",
        "obdbridge": "com.shanoye.obdbridge"}
DEFAULTS = dict.fromkeys(KEYS + EXTRAS, "")
DEFAULTS.update(CARCLOUD_REQUIRE_TOKEN="1", TTS_PROVIDER="xfyun", TOKEN_AI_DAILY_LIMIT="100",
                TOKEN_ASR_DAILY_LIMIT="300", TOKEN_TTS_DAILY_LIMIT="200", AI_THINKING_MODE="")
LABEL = r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"
CODE = re.compile(r"[a-zA-Z0-9_.:-]{1,128}")
BASE = Path(__file__).resolve().parent
ARCHIVE = (BASE / "builder.pyz" if getattr(sys, "frozen", False)
           else getattr(globals().get("__loader__"), "archive", None))


class BuildError(Exception):
    """Only non-sensitive, user-facing messages belong here."""


def require(ok, message):
    if not ok:
        raise BuildError(message)


def domain_name(value):
    raw = value.strip().lower()
    if raw.startswith("https://"):
        raw = raw[8:]
    raw = raw.removesuffix("/").removesuffix(":443")
    require(len(raw) <= 253 and re.fullmatch(rf"(?:{LABEL}\.)+[a-z]([a-z0-9-]*[a-z0-9])?", raw)
            and len(raw.split(".")[-1]) <= 63, "请填写已解析到云服务器的域名，使用 HTTPS 443，不带路径或 IP。")
    return raw


def target_name(value):
    """Only an explicitly enrolled, existing gateway may use a literal IP."""
    raw = value.strip().lower().removeprefix("https://").removesuffix("/").removesuffix(":443")
    try:
        return str(ipaddress.IPv4Address(raw))
    except ValueError:
        return domain_name(value)


def endpoint(value):
    try:
        u = urllib.parse.urlsplit(value)
        allowed = (u.scheme == "https" and u.hostname and u.username is None and u.password is None
                   and not u.query and not u.fragment and (u.port or 443) > 0
                   and re.fullmatch(r"[a-zA-Z0-9.-]+", u.hostname))
    except ValueError:
        allowed = False
    require(allowed, "上游接口要用完整 HTTPS 地址，不能带账号、查询参数或片段。")
    return value.rstrip("/")


def checked_value(raw):
    require(isinstance(raw, str) and len(raw) <= 1024 and
            all(33 <= ord(c) < 127 and c not in "'\"\\" for c in raw),
            "密钥和服务参数不能包含空白、引号、反斜线或控制字符。")
    return raw


def configure(request, previous=None, *, gateway=False):
    """Keys omitted during an upgrade retain the previous value, never change origin silently."""
    host = (target_name if gateway else domain_name)(request["domain"])
    cfg = dict(DEFAULTS)
    if previous:
        require(previous.get("CARCLOUD_DOMAIN") == host, "此目录已管理另一个域名。请使用原域名或新的独立服务器。")
        cfg.update({k: previous[k] for k in DEFAULTS if k in previous})
    cfg["CARCLOUD_DOMAIN"] = host
    if "require_login" in request:
        require(type(request["require_login"]) is bool, "登录认证选项必须明确开启或关闭。")
        cfg["CARCLOUD_REQUIRE_TOKEN"] = "1" if request["require_login"] else "0"
    require(cfg["CARCLOUD_REQUIRE_TOKEN"] in ("0", "1"), "登录认证配置无效。")
    incoming = {k: checked_value(request.get(k, "")) for k in KEYS + EXTRAS}
    require(not any(incoming[k] for k in XF) or all(incoming[k] for k in XF),
            "讯飞需要同时填写 AppID、API Key 和 API Secret。")
    for k, value in incoming.items():
        if value:
            cfg[k] = value
    if previous:
        for url, key in (("AI_API_URL", "AI_API_KEY"), ("TTS_BASE_URL", "TTS_API_KEY"),
                         ("TTS_REGION", "TTS_API_KEY")):
            if incoming[url] and incoming[url] != previous.get(url) and previous.get(key):
                require(incoming[key], "更换上游地址或地域时，请重新输入对应密钥。")
    if cfg["AI_API_KEY"]:
        cfg["AI_API_URL"] = endpoint(cfg["AI_API_URL"] or AI_URL)
        cfg["AI_MODEL"] = cfg["AI_MODEL"] or AI_MODEL
        cfg["AI_THINKING_MODE"] = "disabled" if cfg["AI_API_URL"] == AI_URL else ""
        require(CODE.fullmatch(cfg["AI_MODEL"]), "AI 模型名称格式有误。")
    else:
        require(not any(incoming[k] for k in EXTRAS[:2]), "指定 AI 模型或接口时还需要 AI Key。")
    if cfg["TTS_API_KEY"]:
        cfg["TTS_PROVIDER"] = "bailian"
        cfg["TTS_REGION"] = cfg["TTS_REGION"] or "beijing"
        cfg["TTS_MODEL"] = cfg["TTS_MODEL"] or VOICE_MODEL
        cfg["TTS_VOICE"] = cfg["TTS_VOICE"] or VOICE
        if cfg["TTS_BASE_URL"]:
            cfg["TTS_BASE_URL"] = endpoint(cfg["TTS_BASE_URL"])
        require(cfg["TTS_REGION"] in REGIONS, "百炼地域与当前支持的区域不匹配。")
        require(CODE.fullmatch(cfg["TTS_MODEL"]) and "realtime" not in cfg["TTS_MODEL"].lower()
                and CODE.fullmatch(cfg["TTS_VOICE"]), "请填写百炼非实时模型及匹配的音色 ID。")
        if cfg["TTS_MODEL"].lower().startswith(("qwen3-tts", "qwen-tts")):
            require(cfg["TTS_VOICE"] != VOICE, "Qwen3-TTS 需另填匹配音色，例如 Cherry 或自己的复刻音色 ID。")
    else:
        require(not any(incoming[k] for k in EXTRAS[2:]), "自定义百炼参数时还需要百炼 Key。")
    return cfg


def enabled(cfg):
    items = ["账号", "资源服务"]
    if cfg["AI_API_KEY"]:
        items.append("AI 对话")
    if cfg["AMAP_KEY"]:
        items.append("高德地点查询")
    if cfg["XF_APPID"]:
        items.append("讯飞听写")
    if cfg["TTS_API_KEY"]:
        items.append("百炼播报")
    elif cfg["XF_APPID"]:
        items.append("讯飞播报")
    return items


def contents(name):
    if ARCHIVE:
        with zipfile.ZipFile(ARCHIVE) as z:
            return z.read(name)
    return (BASE / name).read_bytes()


def bundle(include_apps=False):
    # Explicit allowlist. Never walk a deployment directory or copy local .env files.
    if ARCHIVE:
        return Path(ARCHIVE).read_bytes()
    result = io.BytesIO()
    with zipfile.ZipFile(result, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("__main__.py", "from cloud_builder import main\nmain()\n")
        for name in RUNTIME + ("cloud_builder.py", "cloud_ui.py"):
            z.writestr(name, contents(name))
        if include_apps:
            index = {}
            for module, package in APPS.items():
                folder = BASE.parents[1] / module / "build/outputs/apk/release"
                meta = json.loads((folder / "output-metadata.json").read_text(encoding="utf-8"))
                allowed = {module + "-release.apk"}
                if module == "voice":
                    allowed.add("voice-universal-release.apk")
                candidates = [r for r in meta["elements"] if r.get("outputFile") in allowed and not r.get("filters")]
                require(meta["applicationId"] == package and len(candidates) == 1,
                        "发布包元数据与目标应用不匹配。")
                row = candidates[0]
                apk = folder / row["outputFile"]
                data = apk.read_bytes()
                index[module] = dict(versionCode=int(row["versionCode"]), versionName=row["versionName"],
                                     size=len(data), sha256=hashlib.sha256(data).hexdigest())
                z.writestr("seed/" + module + ".apk", data, zipfile.ZIP_STORED)
            z.writestr("seed/apps.json", json.dumps(index))
    return result.getvalue()


def has_apps():
    if ARCHIVE:
        with zipfile.ZipFile(ARCHIVE) as z:
            return "seed/apps.json" in z.namelist()
    return False


def write_private(path, data):
    with path.open("xb") as stream:
        path.chmod(0o600)
        stream.write(data)


def seed_content(folder, host):
    # Create missing manifests only. A later deployment must never downgrade published apps.
    walls = folder / "wallpapers"
    walls.mkdir(exist_ok=True)
    if not (walls / "catalog.json").exists():
        # Only administrator-provided media belongs in the remote catalogue.
        items = []
        write_private(walls / "catalog.json", json.dumps({"wallpapers": items}).encode())
    if not has_apps():
        return 0
    count = 0
    index = json.loads(contents("seed/apps.json"))
    tools = folder / "tools"
    tools.mkdir(exist_ok=True)
    for module in APPS:
        dest = folder / "version.json" if module == "app" else tools / (module + ".json")
        if dest.exists():
            continue
        row = index[module]
        data = contents("seed/" + module + ".apk")
        digest = hashlib.sha256(data).hexdigest()
        require(digest == row["sha256"] and len(data) == row["size"], "内置安装包校验失败。")
        name = module + "-" + digest[:16] + ".apk"
        target = tools / name
        if not target.exists():
            write_private(target, data)
        require(hashlib.sha256(target.read_bytes()).hexdigest() == digest, "服务器安装包与清单不一致。")
        row["url"] = "https://" + host + "/car/tools/" + name
        write_private(dest, json.dumps(row).encode())
        count += 1
    return count


ROOT = Path.home() / ".shanoye-cloud"
MARKER = ".builder-v1"
ACCOUNT_CODE = """import json,os,sys
from token_store import TokenStore
store = TokenStore(os.environ['CARCLOUD_TOKEN_DB'])
if store.list_accounts():
    print('existing')
else:
    data = json.load(sys.stdin)
    name = data.get('username', 'driver')
    store.create_account(name, data['password'], name=name)
    print('created')
"""
MANAGE_CODE = """import json,os,sys,sqlite3
from token_store import TokenStore
store = TokenStore(os.environ['CARCLOUD_TOKEN_DB'])
data = json.load(sys.stdin)
op, uid = data['op'], data.get('id')
try:
    if op == 'create':
        store.create_account(data['username'], data['password'], name=data['username'])
    elif op != 'list':
        if not uid or not store.get_account(uid):
            raise ValueError()
        if op == 'reset':
            if not store.update_account(uid, password=data['password']):
                raise ValueError()
            store.revoke_sessions(uid, 'password reset')
        elif op == 'logout':
            store.revoke_sessions(uid, 'admin logout')
        elif op == 'disable':
            store.revoke(uid)
        elif op == 'enable':
            store.restore(uid)
        else:
            raise ValueError()
    print(json.dumps([{k:a[k] for k in ('id','username','active_sessions','status')}
                      for a in store.list_accounts()]))
except (sqlite3.IntegrityError, ValueError):
    print('null')
"""


def account_name(username):
    require(isinstance(username, str) and re.fullmatch(r"[a-zA-Z0-9_.@-]{2,32}", username.strip()),
            "账号应为 2 到 32 位，可使用英文、数字、下划线、点、@ 和短横线。")
    return username.strip().lower()


def account_input(username, password, confirm=None):
    username = account_name(username)
    require(isinstance(password, str) and 6 <= len(password) <= 128 and password.strip() == password
            and password.isprintable(), "密码需要 6 到 128 个字符，首尾不能有空格。")
    require(confirm is None or password == confirm, "两次密码不一致，请重新输入。")
    return {"username": username, "password": password}


def manage_accounts(request, execute):
    op = request.get("op", "list")
    require(op in ("list", "create", "reset", "logout", "disable", "enable"), "未知的账号操作。")
    data = {"op": op}
    if op not in ("list", "create"):
        require(isinstance(request.get("id"), str) and request["id"], "请先选中账号。")
        data["id"] = request["id"]
    if op in ("create", "reset"):
        data.update(account_input(request.get("username"), request.get("password")))
    rows = json.loads(execute(MANAGE_CODE, json.dumps(data).encode()))
    require(isinstance(rows, list), "账号已存在或状态有变化，请刷新列表后重试。")
    return {"host": target_name(request["domain"]), "accounts": rows}


HEALTH_CODE = """import urllib.request,urllib.error,socket,os,json
required = os.environ.get('CARCLOUD_REQUIRE_TOKEN','1') != '0'
try:
    with urllib.request.urlopen('http://127.0.0.1:8896/auth/verify',timeout=2) as res:
        evidence=json.load(res)
        if required or evidence.get('auth_required') is not False or evidence.get('ok') is not True:
            raise RuntimeError('authentication policy mismatch')
except urllib.error.HTTPError as e:
    if not required or e.code != 401:
        raise
with urllib.request.urlopen('http://geo:8897/geo',timeout=2) as r:
    assert r.status == 200
with socket.create_connection(('127.0.0.1',8898),timeout=2):
    pass
"""


def docker(*args, cwd=None, body=None, timeout=35):
    # Compose interpolation has to use our own env files, not a caller's provider keys.
    env = {k: v for k, v in os.environ.items()
           if k not in DEFAULTS and not k.startswith(("COMPOSE_", "CARCLOUD_", "DOCKER_"))}
    try:
        run = subprocess.run(["docker", *args], cwd=cwd, input=body or b"",
                             env=env, capture_output=True, timeout=timeout)
    except (OSError, subprocess.TimeoutExpired):
        raise BuildError("无法运行 Docker 或等待超时。请检查安装、权限与仓库连接。") from None
    if run.returncode:
        if b"address already in use" in run.stderr or b"port is already allocated" in run.stderr:
            raise BuildError("80 或 443 端口已被占用，不会停止其他网站。请使用独立主机。")
        raise BuildError("Docker 操作失败，请检查服务、权限、镜像网络和构建目录。")
    return run.stdout.decode("utf-8", "replace").strip()


def project_name(root):
    return "shanoye-" + hashlib.sha256(os.fsencode(root)).hexdigest()[:12]


def active_stage(root):
    pointer = root / "current"
    require(not pointer.is_symlink(), "版本标记不能是链接。")
    if not pointer.exists():
        return None
    value = pointer.read_text(encoding="ascii").strip()
    require(re.fullmatch("[0-9a-f]{16}", value), "版本标记损坏。")
    stage = root / "revisions" / value
    require(stage.is_dir() and not stage.is_symlink(), "上一版本目录异常。")
    return stage


def management_script(root):
    return ("""#!/bin/sh
set -eu
cd "$HOME/.shanoye-cloud"
rev="$(cat current)"
case "$rev" in *[!0-9a-f]*|"") exit 1;; esac
cd "revisions/$rev"
exec docker compose --project-name %s --env-file .env -f docker-compose.yml "$@"
""" % project_name(root)).encode()


def compose(stage, *parts, **kw):
    project = project_name(stage.parent.parent)
    return docker("compose", "--project-name", project, "--env-file", ".env",
                  "-f", "docker-compose.yml", *parts, cwd=stage, **kw)


def preflight(root, host):
    require(os.name == "posix" and sys.platform.startswith("linux") and sys.version_info >= (3, 10),
            "部署目标需要 Linux 和 Python 3.10 或以上版本。")
    require(not root.is_symlink() and (not root.exists() or
            (root.is_dir() and (root / MARKER).is_file() and (root / MARKER).read_text() == host)),
            "服务器工作目录已存在且不属于此域名的向导，已停止。")
    try:
        docker("compose", "version")
        docker("info", "--format", "{{.ServerVersion}}")
    except BuildError:
        raise BuildError("需要 Docker Engine 与 Compose v2，当前用户须可直接运行 docker info。") from None
    try:
        socket.getaddrinfo(host, 443)
    except OSError:
        raise BuildError("域名尚未解析，请先配置指向服务器的 DNS 记录。") from None
    if not (root / "current").exists():
        for port in (80, 443):
            with socket.socket() as s:
                s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
                try:
                    s.bind(("0.0.0.0", port))
                except PermissionError:
                    # A non-root Docker user may be unable to bind a privileged port.
                    if s.connect_ex(("127.0.0.1", port)) == 0:
                        raise BuildError("服务器 80 或 443 端口已占用，请使用独立主机。")
                except OSError:
                    raise BuildError("服务器 80 或 443 端口不可用，请检查现有网站。") from None


def read_previous(stage):
    if not stage:
        return {}
    values = {}
    for filename in (".env", "carcloud.env"):
        for line in (stage / filename).read_text(encoding="utf-8").splitlines():
            k, _, v = line.partition("=")
            require(len(v) >= 2 and v[0] == v[-1] == "'", "旧配置格式异常，已停止更新。")
            values[k] = checked_value(v[1:-1])
    return values


def stage_build(stage, cfg):
    stage.mkdir(mode=0o700)
    for name in RUNTIME:
        data = contents(name)
        if name == "docker-compose.yml":
            data = data.replace(b"./data:/data", b"../../data:/data").replace(
                b"./release:/srv/car:ro", b"../../release:/srv/car:ro")
            require(b"../../data:/data" in data and b"../../release:/srv/car:ro" in data,
                    "部署模板与向导版本不匹配。")
        write_private(stage / name, data)
    for filename in (".env", "carcloud.env"):
        values = [f"{k}='{checked_value(v)}'\n" for k, v in cfg.items()
                  if (k in ("CARCLOUD_DOMAIN", "AMAP_KEY")) == (filename == ".env")]
        write_private(stage / filename, "".join(values).encode())


def await_backend(stage):
    for attempt in range(12):
        try:
            compose(stage, "exec", "-T", "relay", "python", "-c", HEALTH_CODE, timeout=12)
            return
        except BuildError:
            if attempt < 11:
                time.sleep(2)
    raise BuildError("服务启动检查失败，请查看 relay、geo 容器状态。")


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def check_https(host, require_login=True):
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())
    for path in ("/auth/verify", "/geo", "/car/version.json"):
        try:
            with opener.open("https://" + host + path, timeout=5) as reply:
                if require_login is True:
                    return "unsafe"
                if path == "/auth/verify":
                    policy = json.loads(reply.read(8192))
                    if not isinstance(policy, dict) or policy.get("ok") is not True or policy.get("auth_required") is not False:
                        return "mismatch"
                    require_login = False
        except urllib.error.HTTPError as exc:
            exc.close()
            if path == "/auth/verify" and require_login is None and exc.code == 401:
                require_login = True
            if not require_login:
                if exc.code == 404 and path == "/car/version.json":
                    continue
                return "mismatch" if exc.code in (401, 403) else "pending"
            if exc.code != 401:
                return "pending"
        except (OSError, ValueError):
            return "pending"
    return "ready" if require_login else "direct"


def deploy(request, root=None):
    import fcntl
    root = root or ROOT
    host = target_name(request["domain"])
    if re.fullmatch(r"[0-9.]+", host):
        # Existing IP-only gateways keep their own TLS and process supervisor.
        # This adapter is installed by the server owner, never sent by a client.
        import runpy
        adapter = root / "gateway.py"
        require(all(not p.is_symlink() and p.exists() and p.stat().st_uid == os.geteuid()
                    and not (p.stat().st_mode & 0o022) for p in (root, root / MARKER, adapter))
                and (root / MARKER).read_text().strip() == host,
                "新部署请使用域名。IP 仅适用于已由管理员接入向导的现有网关。")
        return runpy.run_path(str(adapter))["dispatch"](request, root, sys.modules[__name__])
    preflight(root, host)
    if request.get("action") == "preflight":
        previous = active_stage(root) if (root / "current").exists() else None
        return {"status": "checked", "host": host, "existing": previous is not None,
                "require_login": read_previous(previous).get("CARCLOUD_REQUIRE_TOKEN") != "0"}
    require(request.get("action") in ("install", "accounts"), "未知的部署操作。")
    if request["action"] == "accounts":
        require((root / "current").is_file(), "尚未部署，请先完成服务器配置。")
    if not root.exists():
        root.mkdir(mode=0o700)
        write_private(root / MARKER, host.encode())
    with (root / ".lock").open("a") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise BuildError("这台服务器已有部署在运行，请稍后重试。") from None
        if request["action"] == "accounts":
            stage = active_stage(root)
            return manage_accounts(request, lambda code, body: compose(
                stage, "exec", "-T", "relay", "python", "-c", code, body=body))
        for directory in ("data", "release", "revisions"):
            folder = root / directory
            require(not folder.is_symlink(), "部署目录不能是外部链接。")
            folder.mkdir(exist_ok=True, mode=0o700)
        current = root / "current"
        previous = active_stage(root)
        if not (root / "manage").exists():
            write_private(root / "manage", management_script(root))
            (root / "manage").chmod(0o700)
        cfg = configure(request, read_previous(previous))
        required = cfg["CARCLOUD_REQUIRE_TOKEN"] != "0"
        initial = account_input(request.get("username", "driver"),
                                request.get("password") or secrets.token_urlsafe(16)) if required else None
        stage = root / "revisions" / secrets.token_hex(8)
        stage_build(stage, cfg)
        try:
            compose(stage, "config", "--quiet")
            compose(stage, "build", timeout=900)
            compose(stage, "pull", "caddy", timeout=300)
        except BuildError as exc:
            shutil.rmtree(stage)
            raise BuildError("构建阶段失败，未切换原服务。" + str(exc)) from None
        try:
            compose(stage, "up", "-d", "--no-build", timeout=160)
            await_backend(stage)
            seeded = seed_content(root / "release", host)
            state = "anonymous"
            if required:
                state = compose(stage, "exec", "-T", "relay", "python", "-c", ACCOUNT_CODE,
                                body=json.dumps(initial).encode())
                require(state in ("created", "existing"), "无法确认初始账号状态。")
            pointer = root / (".next-" + stage.name)
            write_private(pointer, (stage.name + "\n").encode("ascii"))
            os.replace(pointer, current)
        except Exception as exc:
            try:
                if previous:
                    compose(previous, "up", "-d", "--build", timeout=900)
                    await_backend(previous)
                else:
                    compose(stage, "down", timeout=120)
            except BuildError:
                raise BuildError("启动失败且未能自动恢复，请在服务器检查 Docker 状态。未清除数据卷。") from None
            shutil.rmtree(stage)
            reason = str(exc) if isinstance(exc, BuildError) else "请检查磁盘空间、目录和容器状态。"
            raise BuildError(("已恢复上一次部署。" if previous else "启动失败，已停止本次服务。") + reason) from None
        # Keep only the current and preceding successful configuration, never remove data or releases.
        for old in (root / "revisions").iterdir():
            if (old not in (previous, stage) and re.fullmatch("[a-f0-9]{16}", old.name)
                    and not old.is_symlink() and old.is_dir()):
                shutil.rmtree(old, ignore_errors=True)
        return {"host": host, "status": "started", "enabled": enabled(cfg), "seeded": seeded,
                "require_login": cfg["CARCLOUD_REQUIRE_TOKEN"] != "0",
                "username": initial["username"] if state == "created" else "",
                "password": initial["password"] if state == "created" and not request.get("password") else ""}


# Transfer the allowlisted application on stdin. The API keys follow as a separate message,
# never as command arguments, persistent local files or part of the executable.
BOOTSTRAP = """import runpy,sys,tempfile,os
if sys.version_info < (3,10):
    sys.exit(31)
size = int(sys.stdin.buffer.readline())
if not 0 < size < 300*1024*1024:
    sys.exit(32)
with tempfile.TemporaryDirectory() as work:
    target = os.path.join(work,'builder.pyz')
    with open(target,'wb') as dest:
        while size:
            block = sys.stdin.buffer.read(min(size,1048576))
            if not block:
                sys.exit(33)
            dest.write(block)
            size -= len(block)
    sys.argv = [target,'--worker']
    runpy.run_path(target,run_name='__main__')
"""


def ssh_args(host, login="", key="", port=""):
    login = login.strip() or host
    require(re.fullmatch(r"(?:[a-zA-Z0-9_][\w.-]{0,63}@)?[a-zA-Z0-9][a-zA-Z0-9_.-]{0,252}", login),
            "SSH 填写 用户名@主机 或已配置的主机别名。")
    require(not port or (port.isdigit() and len(port) <= 5 and 1 <= int(port) <= 65535),
            "SSH 端口应为 1 到 65535。")
    args = ["ssh", "-T", "-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=yes",
            "-o", "ForwardAgent=no", "-o", "ClearAllForwardings=yes", "-o", "ConnectTimeout=12",
            "-o", "ServerAliveInterval=20"]
    if port:
        args += ["-p", port]
    if key:
        identity = Path(key).expanduser().resolve()
        require(identity.is_file(), "请选择本机已有的 SSH 密钥文件。")
        args += ["-i", str(identity), "-o", "IdentitiesOnly=yes"]
    return args + [login, "python3 -c " + shlex.quote(BOOTSTRAP)]


def run_remote(request, ssh):
    host = target_name(request["domain"])
    args = ssh_args(host, **ssh)
    archive = None
    if request["action"] in ("preflight", "accounts", "gateway_check"):
        # Check the server without sending credentials or large optional resources.
        if request["action"] != "accounts":
            request = {"domain": host, "action": request["action"]}
        else:
            request = {k: v for k, v in request.items() if k in ("domain","action","op","id","username","password")}
        if has_apps() or request["action"] == "accounts":
            small = io.BytesIO()
            with zipfile.ZipFile(small, "w", zipfile.ZIP_DEFLATED) as z:
                z.writestr("__main__.py", "from cloud_builder import main\nmain()\n")
                z.writestr("cloud_builder.py", contents("cloud_builder.py"))
            archive = small.getvalue()
    if archive is None and request["action"] == "install" and re.fullmatch(r"[0-9.]+", host) and has_apps():
        # Enrolled gateways keep their own protected release directory.
        small = io.BytesIO()
        with zipfile.ZipFile(small, "w", zipfile.ZIP_DEFLATED) as z:
            for name in ("__main__.py", "cloud_builder.py") + RUNTIME:
                z.writestr(name, contents(name))
        archive = small.getvalue()
    if archive is None:
        archive = bundle()
    data = str(len(archive)).encode() + b"\n" + archive + json.dumps(request).encode()
    try:
        result = subprocess.run(args, input=data, capture_output=True, timeout=2700,
                                creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
    except subprocess.TimeoutExpired:
        raise BuildError("SSH 等待超时，请先检查服务器上的容器状态。") from None
    except OSError:
        raise BuildError("未找到 OpenSSH 客户端，请安装 ssh 或在服务器直接运行向导。") from None
    require(result.returncode not in (31, 127), "服务器缺少 Python 3.10 或以上版本。")
    require(result.returncode == 0, "SSH 连接或执行失败。请确认主机指纹、用户、密钥、端口与 Python 环境。")
    try:
        answer = json.loads(result.stdout.decode("utf-8").splitlines()[-1])
    except (ValueError, IndexError):
        raise BuildError("未收到部署结果，请在服务器检查 Docker 状态。") from None
    if "error" in answer:
        raise BuildError(answer["error"])
    require(answer.get("host") == host, "服务器返回的域名不匹配。")
    return answer


def verify_public(host, require_login=True):
    for i in range(5):
        status = check_https(host, require_login)
        if status != "pending":
            return status
        if i < 4:
            time.sleep(3)
    return "pending"


CHECK_TEXT = {
    "direct": "免登录已生效。能访问该地址的设备可使用已启用的服务，可能产生费用。",
    "mismatch": "实际访问策略与选择不符，请检查服务端配置与网关鉴权。",
    "ready": "HTTPS 可用，账号、地理和资源三个匿名访问检查均已拒绝。",
    "pending": "HTTPS 暂未就绪。证书申请需要时间，请核对 DNS、80 和 443 端口后重新检查。",
    "unsafe": "警告：网关允许匿名请求。请暂停使用，先检查域名和反向代理的鉴权设置。",
}


def terminal():
    print("山野云端  ·  在本机部署  |  Linux · Docker Compose v2")
    host = target_name(input("服务域名（如 cloud.example.com）  "))
    result = deploy({"domain": host, "action": "preflight"})
    print("检查通过。" + ("已部署，空白保留上次配置。" if result["existing"] else "可选服务留空即可跳过。"))
    req = {"action": "install", "domain": host}
    current = result.get("require_login", True)
    answer = input("要求车机登录认证？回车保留当前值（" + ("开" if current else "关") + "） [y/n] ").strip().lower()
    require(answer in ("", "y", "n"), "请填写 y 或 n。")
    req["require_login"] = current if not answer else answer == "y"
    if not req["require_login"]:
        print("免登录将允许能访问此地址的设备调用付费接口，匿名请求不受账号日额度限制。")
    elif not result["existing"] or not current:
        name = input("首个车机账号（默认 driver，已有账号不重置）  ").strip() or "driver"
        pwd = getpass.getpass("车机密码（留空自动生成）  ")
        if pwd:
            req.update(account_input(name, pwd, getpass.getpass("再次输入密码  ")))
        else:
            req["username"] = name
    for k, label in zip(KEYS, ("DeepSeek / 兼容 AI Key", "高德 Web 服务 Key", "讯飞 AppID",
                               "讯飞 API Key", "讯飞 API Secret", "百炼语音合成 Key")):
        if k in XF[1:] and not req.get("XF_APPID"):
            continue
        req[k] = getpass.getpass(label + "  ").strip()
    if input("自定义 AI 接口、百炼地域或复刻音色？[y/N] ").strip().lower() == "y":
        for key, label in zip(EXTRAS, ("AI 完整接口", "AI 模型", "百炼模型", "音色 ID", "地域", "百炼专属接口")):
            req[key] = input(label + "  ").strip()
    if not result["existing"]:
        print("将启用 " + " · ".join(enabled(configure(req))))
    if input("将部署至 https://" + host + " ，继续？[y/N] ").lower().strip() != "y":
        return
    print("正在构建镜像并启动服务，请稍候…", flush=True)
    result = deploy(req)
    print("服务已启动  https://" + host + "\n" + " · ".join(result["enabled"]))
    if result["password"]:
        print("初始账号 " + result["username"] + "，密码只显示一次，请安全保存\n" + result["password"])
    elif result.get("username"):
        print("已创建车机账号 " + result["username"])
    elif result["require_login"]:
        print("原账号和密码保持不变。")
    print(CHECK_TEXT[result.get("gateway_status") or verify_public(host, result["require_login"])])
    print("桌面 → 设置 → 云端服务，填入域名后点「连接云端」。" +
          ("按提示登录。" if result["require_login"] else "可直接访问。"))


def main():
    p = argparse.ArgumentParser(description="山野云端构建工具")
    group = p.add_mutually_exclusive_group()
    group.add_argument("--worker", action="store_true", help=argparse.SUPPRESS)
    group.add_argument("--gui", action="store_true", help="桌面图形向导")
    group.add_argument("--local", action="store_true", help="在当前 Linux 服务器上交互部署")
    group.add_argument("--check", metavar="DOMAIN", help="只检查 HTTPS 和匿名鉴权")
    p.add_argument("--expect-anonymous", action="store_true", help="仅用于 --check，检查预期的免登录模式")
    group.add_argument("--package", type=Path, metavar="FILE.pyz", help="从源码生成独立向导")
    p.add_argument("--include-apks", action="store_true", help="打包时附加五个应用的 release APK")
    args = p.parse_args()
    if args.worker:
        try:
            answer = deploy(json.load(sys.stdin.buffer))
        except BuildError as error:
            answer = {"error": str(error)}
        except Exception:
            answer = {"error": "服务器部署异常，请检查目录权限、磁盘空间和 Python 版本。"}
        print(json.dumps(answer))
        return
    try:
        if args.package:
            require(not ARCHIVE, "请在源代码目录运行打包命令。")
            with args.package.open("xb") as f:
                f.write(bundle(args.include_apks))
            print("已生成 " + args.package.name)
        elif args.check:
            status = check_https(domain_name(args.check), not args.expect_anonymous)
            print(CHECK_TEXT[status])
            raise SystemExit(0 if status in ("ready", "direct") else 1)
        elif args.gui or (not args.local and (os.name == "nt" or sys.platform == "darwin")):
            from cloud_ui import start
            start()
        else:
            require(sys.stdin.isatty(), "请在交互终端运行，避免密钥被记录。")
            terminal()
    except (BuildError, OSError, KeyboardInterrupt, EOFError) as exc:
        raise SystemExit(str(exc) if isinstance(exc, BuildError) else "操作中止，请检查路径或运行环境。") from None


if __name__ == "__main__":
    main()
