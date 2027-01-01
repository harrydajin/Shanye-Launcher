import http.client
import json
from pathlib import Path
import sys
import threading
import unittest
from unittest.mock import patch
from urllib.parse import urlparse, parse_qs
from http.server import HTTPServer

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import geo


class RoutePreviewTests(unittest.TestCase):
    def setUp(self):
        gateway = patch.dict(geo.os.environ, {"GEO_AUTH_AT_GATEWAY": "1"})
        gateway.start()
        self.addCleanup(gateway.stop)
        self.server = HTTPServer(("127.0.0.1", 0), geo.Handler)
        self.addCleanup(self.server.server_close)
        self.thread = threading.Thread(target=self.server.serve_forever, args=(0.01,), daemon=True)
        self.thread.start()
        self.addCleanup(self.thread.join, 1)
        self.addCleanup(self.server.shutdown)
        self.data = dict(op="drive", lat=35, lon=112, dlat=35.1, dlon=112.1)

    def test_standalone_requires_login(self):
        with patch.dict(geo.os.environ, {"GEO_AUTH_AT_GATEWAY": "0"}), patch.object(geo, "_amap_get") as provider:
            self.assertEqual(401, self.call()[0])
            provider.assert_not_called()

    def lookup(self, suffix):
        client = http.client.HTTPConnection(*self.server.server_address, timeout=2)
        self.addCleanup(client.close)
        client.request("GET", "/geo" + suffix, headers={"Connection": "close"})
        r = client.getresponse()
        self.assertEqual("no-store", r.getheader("Cache-Control"))
        return r.status, json.loads(r.read())

    def test_config_probe_is_authorized_and_does_not_query_provider(self):
        with patch.object(geo, "_amap_get") as provider:
            for key in ("", "demo"):
                with patch.object(geo, "KEY", key):
                    code, result = self.lookup("?probe=1")
                    self.assertEqual(200, code)
                    self.assertIs(result["configured"], bool(key))
                    self.assertNotIn("demo", str(result))
            provider.assert_not_called()

    def test_lookup_requires_login_before_query_or_provider(self):
        with patch.dict(geo.os.environ, {"GEO_AUTH_AT_GATEWAY": "0"}), patch.object(geo, "_amap_get") as provider:
            for suffix in ("", "?probe=1", "?q=example", "?q=example&n=3"):
                self.assertEqual(401, self.lookup(suffix)[0])
            self.assertEqual(404, self.lookup("other")[0])
            provider.assert_not_called()

    @patch.object(geo, "KEY", "test")
    def test_lookup_does_not_log_places_and_coordinates(self):
        hit = {"name": "private-place", "lon": 112.123, "lat": 35.456}
        with patch.object(geo, "lookup", return_value=(hit, None)), patch.object(
            geo, "_ip_region", return_value=("city", "area")
        ), patch.object(geo, "candidates", return_value=([hit], 1)), patch("builtins.print") as log:
            for suffix in ("?q=private-query", "?q=private-query&n=3"):
                self.assertEqual(200, self.lookup(suffix)[0])
            log.assert_not_called()

    def call(self):
        client = http.client.HTTPConnection(*self.server.server_address, timeout=2)
        self.addCleanup(client.close)
        client.request("POST", "/geo", json.dumps(self.data), {"Content-Type": "application/json", "Connection": "close"})
        r = client.getresponse()
        self.assertEqual(r.getheader("Cache-Control"), "no-store")
        return r.status, json.loads(r.read())

    @patch.object(geo, "KEY", "test")
    @patch.object(geo, "_amap_get")
    def test_read_only_preview(self, amap):
        line = ";".join("112.%03d,35.100" % i for i in range(420))
        path = {"distance": "1500", "cost": {"duration": "380"}, "steps": [{"polyline": line}]}
        amap.side_effect = [{"locations": "112.006,35.005"}, {"route": {"paths": [path]}}]
        code, data = self.call()
        self.assertEqual((200, 1500, 380), (code, data["meters"], data["seconds"]))
        self.assertEqual(160, len(data["points"]))
        self.assertEqual([112.419, 35.1], data["points"][-1])
        params = parse_qs(urlparse(amap.call_args.args[0]).query)
        self.assertEqual(["112.006000,35.005000"], params["origin"])
        self.assertEqual(["112.100000,35.100000"], params["destination"])

    @patch.object(geo, "KEY", "test")
    @patch.object(geo, "_amap_get")
    def test_refuses_bad_coordinates(self, amap):
        for value in (99, "NaN", float("inf"), True, None):
            self.data["dlat"] = value
            self.assertEqual(400, self.call()[0])
        amap.assert_not_called()

    @patch.object(geo, "KEY", "test")
    @patch.object(geo, "_amap_get")
    def test_no_fabricated_estimate(self, amap):
        amap.side_effect = [{"locations": "112,35"}, {"route": {"paths": []}}, {}]
        self.assertFalse(self.call()[1]["ok"])
        self.assertEqual(502, self.call()[0])


if __name__ == "__main__":
    unittest.main()
