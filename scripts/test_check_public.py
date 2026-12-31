"""Regression cases for the DEX exception and excluded release assets."""
import struct
import unittest
from check_public import scan


class ReleaseChecks(unittest.TestCase):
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
                     "src/main/assets/fonts/test.otf", "APK!/assets/a.mpkg"):
            errors = set()
            scan(name, b"", errors, 1)
            self.assertTrue(errors)
