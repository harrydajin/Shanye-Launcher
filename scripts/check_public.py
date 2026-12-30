"""Check tracked release inputs and optional APKs without echoing matched values."""
import io
import ipaddress
from pathlib import Path
import re
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
SELF = Path(__file__).relative_to(ROOT).as_posix()
MODULES = {"app", "voice", "island", "wallpaper", "obdbridge"}
EXAMPLES = {"extras/server/.env.example", "extras/server/carcloud.env.example",
            "keystore.properties.example"}
NEVER = ("audiolink", "carcast", "carremote", "carcloud_cert", "libaikit", "aikit.aar",
         "xf.apikey", "xf.apisecret", "ivw.apisecret")
EXTS = (".pfx", ".p12", ".jks", ".keystore", ".pem", ".crt", ".key", ".der", ".cer",
        ".sqlite", ".db", ".db-wal", ".db-shm", ".hprof", ".log", ".bak", ".env")
PRIVATE = re.compile(rb"-----BEGIN (?:[A-Z0-9 ]+ )?PRIVATE KEY-----|"
                     rb"sk-[a-zA-Z0-9_-]{22,}\b|cct_[a-z0-9]{8,}_[a-zA-Z0-9_-]{22,}\b")
# D8 generates these Vosk lambda names in debug DEX. The "sk-" at the
# end of "vosk-" is part of the package name, not a credential prefix.
VOSK_LAMBDA = re.compile(
    rb"lambda\$run\$[0-9]+\$org-vosk-android-SpeechStreamService\$RecognizerThread(?=\x00)"
)
IP = re.compile(rb"(?<![\d.])\b(?:\d{1,3}\.){3}\d{1,3}\b(?!\.\d)")
CONFIG = re.compile(rb"(?im)^[ \t]*(?:storePassword|keyPassword|[\w.]*API_?KEY|[\w.]*API_?SECRET|"
                    rb"CARCLOUD_CLIENT_TOKEN|SERVER_?BASE|AMAP_KEY|VOICE_?API_?TOKEN|"
                    rb"CARCLOUD_DOMAIN|XF_APPID)[ \t]*=[ \t]*[^#\s]+")
PUBLISH = re.compile(rb"(?i)(?:getProperty|gradleProperty|getenv)\(\s*['\"]"
                     rb"(?:serverBase|voiceApiToken|xf\.|ivw\.|CARCLOUD_SERVER)")
MAX_ENTRY = 160 * 1024 * 1024


def scan(name, data, errors, depth=0):
    if name == SELF:
        return
    low = name.lower()
    file = low.split("/")[-1]
    if (file in {"libscenejni.so", "misans_vf.ttf"} or low.endswith(".mpkg")
            or "/assets/fonts/" in low or "/assets/shaders/" in low or "/assets/materials/" in low):
        errors.add((name, "excluded third-party renderer, scene or font"))
    if (low.endswith(EXTS) or file in ("keystore.properties", "local.properties",
            "carcloud.env", "id_rsa", "id_ed25519") or
            (file.startswith(".env.") and name not in EXAMPLES)):
        errors.add((name, "private configuration or certificate"))
    if depth == 0 and (low.startswith(("extras/server/data/", "extras/server/release/",
            "classic/", "extras/tools/", "wechat/")) or
            (low.endswith(".apk") and low != "app/src/main/assets/panehook.apk")):
        errors.add((name, "non-distribution artifact"))
    if any(s in low for s in NEVER):
        errors.add((name, "private component"))
    if data.startswith(b"PK\x03\x04"):
        with zipfile.ZipFile(io.BytesIO(data)) as z:
            if depth >= 4 or sum(e.file_size for e in z.infolist()) > 512 * 1024 * 1024:
                errors.add((name, "oversize or nested archive needs review"))
                return
            for entry in z.infolist():
                if entry.file_size > MAX_ENTRY or entry.flag_bits & 1:
                    errors.add((name, "unreadable archive member"))
                elif not entry.is_dir():
                    scan(name + "!/" + entry.filename, z.read(entry), errors, depth + 1)
        return
    if PRIVATE.search(data) and (
            not low.endswith(".dex") or PRIVATE.search(VOSK_LAMBDA.sub(b" ", data))):
        errors.add((name, "possible embedded credential"))
    if b"\0" in data[:8192] and not low.endswith((".dex", ".arsc", ".class", ".xml")):
        return
    if low.endswith((".arsc", ".xml")):
        data = data.replace(b"\0", b"")
    small = data.lower()
    if any(s.encode() in small for s in NEVER):
        errors.add((name, "private component or build property"))
    if low.endswith((".kt", ".java", ".kts")) and (
            PUBLISH.search(data) or re.search(rb"hostnameVerifier\s*=.{0,100}\btrue\b", data)):
        errors.add((name, "unsafe build property or TLS override"))
    if name in EXAMPLES or low.endswith((".properties", ".ini", ".conf")):
        if CONFIG.search(data):
            errors.add((name, "nonempty secret or host setting"))
    if low.endswith("meta-inf/manifest.mf"):
        data = re.sub(rb"(?im)^Created-By: [0-9.]+ ", b"Created-By: ", data)
    for value in IP.findall(data):
        try:
            ip = ipaddress.ip_address(value.decode())
        except ValueError:
            continue
        if ip.is_global and not ip.is_multicast:
            errors.add((name, "public IPv4 literal"))
            break


def main(args):
    errors = set()
    files = subprocess.check_output(["git", "ls-files", "-z"], cwd=ROOT).split(b"\0")[:-1]
    for raw in files:
        name = raw.decode()
        file = ROOT / name
        if file.is_symlink() or not file.is_file():
            errors.add((name, "missing or linked file"))
            continue
        scan(name, file.read_bytes(), errors)
    settings = (ROOT / "settings.gradle.kts").read_text(encoding="utf-8-sig")
    if set(re.findall(r'include\(":(.*?)"\)', settings)) != MODULES:
        errors.add(("settings.gradle.kts", "unexpected Android module set"))
    for apk in args:
        path = Path(apk)
        if not path.is_file() or not zipfile.is_zipfile(path):
            errors.add((path.name, "invalid APK"))
            continue
        scan("APK!/" + path.name, path.read_bytes(), errors, 1)
    for file, reason in sorted(errors):
        print(f"{file}: {reason}", file=sys.stderr)
    print(f"{len(files)} tracked paths, {len(args)} APKs, {len(errors)} findings")
    return int(bool(errors))


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
