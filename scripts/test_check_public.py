"""Regression cases for the DEX exception and excluded release assets."""
import unittest
from check_public import scan


class ReleaseChecks(unittest.TestCase):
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
