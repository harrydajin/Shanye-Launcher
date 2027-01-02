"""Check tracked release inputs and optional APKs without echoing matched values."""
import hashlib
import io
import ipaddress
from pathlib import Path
import re
import struct
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
SELF = Path(__file__).relative_to(ROOT).as_posix()
MODULES = {"app", "voice", "island", "wallpaper", "obdbridge", "scene-engine"}
MISANS_SHA256 = "709e993e8381d7c7a542c094b0832280cae7a1a31131a7b250277852690dcd49"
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


def annotation_string_refs(data, match):
    """D8 can emit adjacent VALUE_STRING references that look like a dotted IP.

    Only skip complete runs of in-bounds references in the annotation section.
    All string literals, other sections and unrecognised DEX layouts stay scanned.
    """
    if not data.startswith(b"dex\n") or len(data) < 112 or data[7] != 0:
        return False
    size, header, endian = struct.unpack_from("<III", data, 32)
    if size != len(data) or header != 112 or endian != 0x12345678:
        return False
    table, count, ids = struct.unpack_from("<III", data, 52)
    if not (112 <= table <= size - 4 and 112 <= ids <= size - count * 4):
        return False
    entries, = struct.unpack_from("<I", data, table)
    if not 1 <= entries <= min(64, (size - table - 4) // 12):
        return False
    sections = list(struct.iter_unpack("<HHII", data[table + 4:table + 4 + 12 * entries]))
    offsets = [row[3] for row in sections] + [size]
    if offsets != sorted(set(offsets)):
        return False
    # A two-byte string index is preceded by 0x37, the ASCII digit 7.
    start, end = match.span()
    stop = start + ((end - start + 2) // 3) * 3
    if not any(kind == 0x2004 and offset <= start < stop <= offsets[i + 1]
               for i, (kind, _, _, offset) in enumerate(sections)):
        return False
    return all(tag == 0x37 and index < count
               for tag, index in struct.iter_unpack("<BH", data[start:stop]))


def scan(name, data, errors, depth=0, *, embedded_font=False, restore_apk=False):
    if name == SELF:
        return
    low = name.lower()
    file = low.split("/")[-1]
    if (file == "libaec.so" or low.endswith("assets/shanye/service.txt") or
            file in {"private-cloud.apk", "private-voice.apk", "private-scene.apk", "private-wake.apk"} or
            low.startswith(("local-private/", "third_party_private/"))):
        errors.add((name, "local extension data"))
    # AAPT can shorten the resource name. Only the known embedded font in a credited
    # launcher APK is allowed. A loose font (including a renamed file) stays excluded.
    if file == "misans_vf.ttf" or data.startswith(b"\x00\x01\x00\x00"):
        known_font = hashlib.sha256(data).hexdigest() == MISANS_SHA256
        if (file == "misans_vf.ttf" or known_font) and not (embedded_font and known_font):
            errors.add((name, "standalone, unknown or uncredited MiSans font"))
    if "/assets/ivw/" in low or low.endswith("/assets/local.properties"):
        errors.add((name, "excluded voice resources"))
    if (file == "libscenejni.so" or low.endswith(".mpkg")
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
            desktop_font = ((depth == 1 or (depth == 2 and restore_apk)) and low.endswith(".apk") and
                            "AndroidManifest.xml" in z.namelist() and
                            "com.example.carlauncher".encode("utf-16-le") in z.read("AndroidManifest.xml") and
                            any("MiSans · 小米".encode() in z.read(n) for n in z.namelist()
                                if re.fullmatch(r"classes[0-9]*\.dex", n)))
            for entry in z.infolist():
                if entry.file_size > MAX_ENTRY or entry.flag_bits & 1:
                    errors.add((name, "unreadable archive member"))
                elif not entry.is_dir():
                    allowed = desktop_font and re.fullmatch(r"res/(?:font/)?[\w-]+\.ttf", entry.filename)
                    child = z.read(entry)
                    # Only a listed recovery build may contain another copy of the credited
                    # launcher font. Scan the entire inner package, including its own credit.
                    restore = False
                    match = re.fullmatch(r"assets/desktop-restore/(\d{1,5}\.\d{1,5}\.\d{1,5})\.apk", entry.filename)
                    if depth == 1 and desktop_font and match:
                        index = "assets/desktop-restore/index.txt"
                        record = f"{match[1]} {len(child)} {hashlib.sha256(child).hexdigest()}".encode()
                        restore = (z.namelist().count(index) == 1 and
                                   z.namelist().count(entry.filename) == 1 and
                                   record in z.read(index).splitlines())
                        if not restore:
                            errors.add((name, "missing or mismatched desktop recovery index"))
                    scan(name + "!/" + entry.filename, child, errors, depth + 1,
                         embedded_font=bool(allowed), restore_apk=restore)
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
    for match in IP.finditer(data):
        try:
            ip = ipaddress.ip_address(match.group().decode())
        except ValueError:
            continue
        if ip.is_global and not ip.is_multicast:
            if low.endswith(".dex") and annotation_string_refs(data, match):
                continue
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
