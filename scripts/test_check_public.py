"""Regression cases for the DEX exception and excluded release assets."""
import hashlib
import io
import struct
import zipfile
from unittest.mock import patch
import unittest
from check_public import scan


class ReleaseChecks(unittest.TestCase):
    def test_exclude_local_speech_resources(self):
        for name in ("APK!/assets/ivw/keyword.dat", "APK!/assets/local.properties", "out/Private-wake.apk"):
            errors = set()
            scan(name, b"fixture", errors)
            self.assertTrue(errors, name)

    def test_misans_only_in_attributed_launcher_resources(self):
        font = b"\x00\x01\x00\x00fixture"
        def apk(package, credit, path):
            buf = io.BytesIO()
            with zipfile.ZipFile(buf, "w") as z:
                z.writestr("AndroidManifest.xml", package.encode("utf-16-le"))
                z.writestr("classes.dex", credit.encode())
                z.writestr(path, font)
            return buf.getvalue()
        with patch("check_public.MISANS_SHA256", hashlib.sha256(font).hexdigest()):
            errors = set()
            scan("app/renamed.ttf", font, errors)
            self.assertTrue(errors)
            home, credit = "com.example.carlauncher", "MiSans · 小米"
            for pkg, notice, path, blocked in (
                (home, credit, "res/9A.ttf", False), (home, credit, "res/font/misans_vf.ttf", False),
                (home, "", "res/9A.ttf", True), ("other", credit, "res/9A.ttf", True),
                (home, credit, "assets/font.ttf", True)):
                errors = set()
                scan("APK!/app.apk", apk(pkg, notice, path), errors, 1)
                self.assertEqual(bool(errors), blocked, errors)

    def test_recovery_needs_verified_index_and_its_own_attribution(self):
        font = b"\x00\x01\x00\x00fixture"
        home, credit = "com.example.carlauncher", "MiSans · 小米"
        def apk(pkg, notice, entries):
            buf = io.BytesIO()
            with zipfile.ZipFile(buf, "w") as z:
                z.writestr("AndroidManifest.xml", pkg.encode("utf-16-le"))
                z.writestr("classes.dex", notice.encode())
                for path, body in entries.items():
                    z.writestr(path, body)
            return buf.getvalue()
        with patch("check_public.MISANS_SHA256", hashlib.sha256(font).hexdigest()):
            for change in ("valid", "no-credit", "wrong-app", "path", "digest", "missing", "private", "outer"):
                entries = {"res/9A.ttf": font}
                if change == "private":
                    entries["lib/arm64-v8a/libaec.so"] = b"private"
                child = apk("other" if change == "wrong-app" else home,
                            "" if change == "no-credit" else credit, entries)
                sha = hashlib.sha256(child).hexdigest() if change != "digest" else "0" * 64
                folder = "assets/desktop-restore/"
                files = {"wrong.apk" if change == "path" else folder + "0.7.58.apk": child}
                if change != "missing":
                    files[folder + "index.txt"] = f"0.7.58 {len(child)} {sha}\n".encode()
                errors = set()
                scan("APK!/app.apk", apk(home, "" if change == "outer" else credit, files), errors, 1)
                self.assertEqual(bool(errors), change != "valid", (change, errors))

    def test_annotation_indices_and_real_addresses(self):
        # Kotlin metadata in the wallpaper release references getMistColor,
        # getMistDensity and getMode in sequence. The bytes resemble an address.
        indices = b"".join(struct.pack("<BH", 0x37, i) for i in (0x2e36, 0x2e37, 0x2e38, 0x62c))
        address = indices[:10]
        start = 112 + 4 * 12000
        data = bytearray(start + 128)
        data[:8] = b"dex\n039\x00"
        struct.pack_into("<III", data, 32, len(data), 112, 0x12345678)
        struct.pack_into("<III", data, 52, start + 64, 12000, 112)
        struct.pack_into("<I", data, start + 64, 3)
        for i, kind in enumerate((0x2004, 0x2002, 0x1000)):
            struct.pack_into("<HHII", data, start + 68 + 12 * i, kind, 0, 1, start + 32 * i)
        data[start:start + len(indices)] = indices
        for item, blocked in ((bytes(data), False), (bytes(data[:-1]), True), (address, True)):
            errors = set()
            scan("APK!/classes.dex", item, errors, 1)
            self.assertEqual(bool(errors), blocked)
        data[start + 32:start + 44] = b"\x0a" + address + b"\x00"
        errors = set()
        scan("APK!/classes.dex", bytes(data), errors, 1)
        self.assertIn(("APK!/classes.dex", "public IPv4 literal"), errors)

    def test_lambda_is_not_a_credential(self):
        method = b"lambda$run$1$org-vo" + b"sk-" + b"android-SpeechStreamService$RecognizerThread\x00"
        secret = b"sk-" + b"z" * 33
        for value, blocked in ((method, False), (secret, True), (method + secret, True),
                               (secret + b"\x00" + method, True),
                               (method.replace(b"Stream", b"Different"), True)):
            errors = set()
            scan("APK!/classes.dex", value, errors, 1)
            self.assertEqual(bool(errors), blocked)

    def test_restricted_media(self):
        for name in ("lib/arm64-v8a/libscenejni.so", "res/font/misans_vf.ttf",
                     "lib/armeabi-v7a/libaec.so", "APK!/assets/shanye/service.txt",
                     "app/src/main/assets/shanye/service.txt", "APK!/assets/Private-cloud.apk",
                     "third_party_private/source.kt", "local-private/file",
                     "src/main/assets/fonts/test.otf", "APK!/assets/a.mpkg"):
            errors = set()
            scan(name, b"", errors, 1)
            self.assertTrue(errors)
