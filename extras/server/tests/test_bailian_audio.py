import io
from pathlib import Path
import sys
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import tts_providers as tts


class BailianAudioTests(unittest.TestCase):
    def test_signed_oss_link_is_fetched_once_over_https(self):
        suffix = "audio-sample.oss-cn-beijing.aliyuncs.com/a%2Fb.mp3?x=1&sig=ab%2B%2F%3D&x=2"
        data = b"ID3" + bytes(256)
        stream = io.BytesIO(data)
        stream.headers = {"Content-Length": str(len(data))}
        with patch.object(tts, "urlopen", return_value=stream) as opened:
            value = tts._bailian_extract_audio({"output": {"audio": {"url": "http://" + suffix}}}, 8, 1024)
        self.assertEqual(data, value)
        opened.assert_called_once()
        request = opened.call_args.args[0]
        self.assertEqual("https://" + suffix, request.full_url)
        self.assertIsNone(request.get_header("Authorization"))

    def test_no_downgrade_when_tls_download_fails(self):
        url = "http://sample.oss-ap-southeast-1.aliyuncs.com/file.wav"
        with patch.object(tts, "urlopen", side_effect=tts.URLError("unavailable")) as opened:
            with self.assertRaises(tts.TtsProviderError) as err:
                tts._http_get_audio(url, 5, 1024)
        self.assertEqual("network", err.exception.code)
        opened.assert_called_once()
        self.assertTrue(opened.call_args.args[0].full_url.startswith("https://"))

    def test_existing_secure_urls_and_inline_audio(self):
        import base64
        url = "https://cdn.example.org/public/file.wav?opaque=%2B"
        self.assertEqual(url, tts._bailian_audio_url(url))
        raw = b"ID3" + bytes(256)
        item = {"data": base64.b64encode(raw).decode(), "url": url}
        with patch.object(tts, "urlopen") as opened:
            self.assertEqual(raw, tts._bailian_extract_audio({"output": {"audio": item}}, 5, 1024))
            opened.assert_not_called()

    def test_untrusted_plaintext_and_ambiguous_urls_are_rejected_before_download(self):
        host = "sample.oss-cn-beijing.aliyuncs.com"
        urls = [
            "http://127.0.0.1/a", "http://cdn.example.org/file", "http://example.aliyuncs.com/a",
            "http://" + host + ".example.org/a", "http://example." + host + "/a",
            "http://" + host + ":8080/a", "http://" + host + "@/x",
            "http://user@" + host + "/a", "https://@" + host + "/a",
            "http://" + host + "/a#fragment", "http://" + host + "/a\nb",
            "http://" + host + "/" + "a" * 4096, "https://[invalid/a",
            "http://a\\b@" + host + "/a", "file:///tmp/a",
        ]
        with patch.object(tts, "urlopen") as opened:
            for url in urls:
                with self.subTest(url=url[:60]), self.assertRaises(tts.TtsProviderError) as err:
                    tts._http_get_audio(url, 5, 1024)
                self.assertEqual("invalid_response", err.exception.code)
            opened.assert_not_called()
