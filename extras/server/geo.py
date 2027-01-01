#!/usr/bin/env python3
"""
关键词 → 坐标 / 候选地点列表。给车机导航补最后一块。

为什么需要它：高德车机版（9.5）只给了三种导航入口 ——
  arroundpoi   以当前位置为圆心的周边搜索，远的目的地召回不到
  route        必须同时给 dlat/dlon，否则弹"路线请求失败"
  searchBase   只能打开搜索页，关键词传不进去（实测）
也就是说它不认"名字"，只认坐标。那就由我们在服务端把名字换成坐标。

高德 Web 服务的 key 只放在这里（600 权限的 env），不进 APK。

接口：
  POST /geo                     已登录用户按次查询驾车参考路线
  /geo?q=关键词                  老格式，只回一条（老版本 APK 在用）
  /geo?q=关键词&n=5&lat=&lon=    新格式，回候选列表

「本地优先」怎么来的（按可靠性从高到低）：
  1. 客户端给的 lat/lon —— 最准，但车机的标准定位接口拿不到点（厂商 GPS
     走自己的服务），实际多半没有；
  2. 请求方 IP 反查城市（高德 /v3/ip）—— 4G 出口一般是市级，够用；
  3. 都没有就纯文本相关度。
"""
import json
import http.client
import math
import os
import sys
import urllib.parse
from upstream import urlopen
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.error import HTTPError, URLError

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import service_health

KEY = os.environ.get("AMAP_KEY", "").strip()
PORT = int(os.environ.get("GEO_PORT", "8897"))

# 这个半径内的结果算"本地"，排在前面。超过就当远途目的地，按高德相关度排。
LOCAL_KM = 100.0


def _meta():
    return {
        "configured": bool(KEY),
        "fingerprint": service_health.fingerprint("geo", KEY),
        "credential": "AMAP_KEY",
        "provider": "高德 Web 服务",
        "unconfigured_message": "未配置高德地图 Key，请到发布中心填写",
        "unconfigured_hint": "部署目录 .env 中的 AMAP_KEY",
    }


def _failure(kind, detail="", status=None, provider="高德 Web 服务"):
    message, hint = service_health.message_for("geo", kind)
    return service_health.ProviderError(
        kind=kind, service="geo", message=message, hint=hint,
        detail=detail, http_status=status, provider=provider,
    )


def _record_error(err):
    info = _meta()
    service_health.record_error(
        "geo", err, credential=info["credential"],
        provider=info["provider"], fp=info["fingerprint"],
    )


def _record_ok():
    info = _meta()
    service_health.record_ok(
        "geo", credential=info["credential"],
        provider=info["provider"], fp=info["fingerprint"],
    )


def _dist_km(lat1, lon1, lat2, lon2):
    r = 6371.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = p2 - p1
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(min(1.0, math.sqrt(a)))


def _get(url):
    with urlopen(url, timeout=6) as r:
        return json.loads(r.read().decode("utf-8"))


def _amap_get(url):
    """调用高德 Web 服务并记录凭据/额度健康状态。"""
    try:
        d = _get(url)
    except HTTPError as exc:
        err = service_health.provider_error(
            "geo", status=exc.code, code="http_%s" % exc.code,
            detail="http_%s" % exc.code, provider="高德 Web 服务",
        )
        _record_error(err)
        raise err from exc
    except (URLError, TimeoutError, OSError) as exc:
        err = _failure("network", type(exc).__name__)
        _record_error(err)
        raise err from exc
    if not isinstance(d, dict):
        err = _failure("upstream_error", "invalid amap response")
        _record_error(err)
        raise err
    if d.get("status") != "1":
        code = "%s %s" % (d.get("infocode") or "", d.get("info") or "")
        err = service_health.provider_error(
            "geo", code=code, detail=str(d.get("info") or ""), provider="高德 Web 服务"
        )
        _record_error(err)
        raise err
    _record_ok()
    return d


def _parse(p):
    loc = (p.get("location") or "").split(",")
    if len(loc) != 2:
        return None
    try:
        lon, lat = float(loc[0]), float(loc[1])
    except ValueError:
        return None
    return {
        "name": p.get("name") or "",
        "lat": lat,
        "lon": lon,
        "addr": "".join([
            p.get("pname") or "",
            p.get("cityname") or "",
            p.get("adname") or "",
            p.get("address") or "",
        ]).strip(),
        "type": p.get("type") or "",
    }


def _text(q, size=25, city=None, citylimit=False):
    params = {
        "keywords": q,
        "key": KEY,
        "offset": size,
        "page": 1,
        "extensions": "base",
    }
    if city:
        params["city"] = city
        # citylimit=false：优先给这个城市的，但不够时也允许外地（"去太原"
        # 这种远途目的地还得能搜出来）
        params["citylimit"] = "true" if citylimit else "false"
    url = "https://restapi.amap.com/v3/place/text?" + urllib.parse.urlencode(params)
    d = _amap_get(url)
    return [x for x in (_parse(p) for p in (d.get("pois") or [])) if x], d.get("count")


def _around(q, lat, lon, size=10, radius=50000):
    """以车机当前位置为圆心搜周边。"""
    url = "https://restapi.amap.com/v3/place/around?" + urllib.parse.urlencode({
        "keywords": q,
        "key": KEY,
        "location": f"{lon},{lat}",
        "radius": radius,
        "sortrule": "distance",
        "offset": size,
        "page": 1,
        "extensions": "base",
    })
    d = _amap_get(url)
    return [x for x in (_parse(p) for p in (d.get("pois") or [])) if x]


def _ip_region(ip):
    """公网 IP → (adcode, city)。私网/回环直接给 None。"""
    if not ip:
        return None, None
    for pfx in ("127.", "10.", "172.16.", "172.17.", "172.18.", "172.19.",
                "172.20.", "172.21.", "172.22.", "172.23.", "172.24.",
                "172.25.", "172.26.", "172.27.", "172.28.", "172.29.",
                "172.30.", "172.31.", "192.168."):
        if ip.startswith(pfx):
            return None, None
    try:
        d = _amap_get("https://restapi.amap.com/v3/ip?" + urllib.parse.urlencode({
            "ip": ip, "key": KEY,
        }))
        adcode = d.get("adcode")
        city = d.get("city")
        if isinstance(adcode, list):
            adcode = None
        if isinstance(city, list):
            city = None
        return adcode or None, city or None
    except Exception:
        # IP 反查只影响候选排序，失败不阻断后续文本搜索；
        # 如果是 Key/额度问题，_text 会拿到同样的错误并上报给客户端。
        return None, None


def _same(a, b):
    """同名且相距 300m 以内算同一个点，避免周边/文本两路结果重复。"""
    return a["name"] == b["name"] and _dist_km(a["lat"], a["lon"], b["lat"], b["lon"]) < 0.3


def candidates(q, lat, lon, n, adcode=None):
    fatal_kinds = {"invalid_key", "quota_exhausted", "config_error"}

    def _swallow_or_raise(exc):
        if isinstance(exc, service_health.ProviderError) and exc.kind in fatal_kinds:
            raise exc

    if lat is not None and lon is not None:
        around, text, count = [], [], None
        try:
            around = _around(q, lat, lon)
        except Exception as exc:
            _swallow_or_raise(exc)
            around = []
        try:
            text, count = _text(q)
        except Exception as exc:
            _swallow_or_raise(exc)
            text = []

        merged = []
        for it in around + text:
            if any(_same(o, it) for o in merged):
                continue
            merged.append(it)

        for it in merged:
            it["dist"] = int(_dist_km(lat, lon, it["lat"], it["lon"]) * 1000)

        def _key(x):
            # 本地优先 → 名字和说的完全一致的优先 → 距离近的优先。
            local = 0 if x["dist"] <= LOCAL_KM * 1000 else 1
            exact = 0 if x["name"] == q else 1
            return (local, exact, x["dist"])

        return sorted(merged, key=_key)[:n], count

    # 没有坐标：用 IP 定位出来的城市限定搜索范围
    text, count = [], None
    if adcode:
        try:
            text, count = _text(q, city=adcode)
        except Exception as exc:
            _swallow_or_raise(exc)
            text = []
    if not text:
        try:
            text, count = _text(q)
        except Exception as exc:
            _swallow_or_raise(exc)
            text = []

    # 名称和说的完全一致的第一。高德相关度本身不错，其余保持原序。
    exact = [p for p in text if p["name"] == q]
    rest = [p for p in text if p["name"] != q]
    return (exact + rest)[:n], count


def lookup(q):
    """老格式：只回一条，保持老版本 APK 能用。"""
    pois, count = _text(q)
    if not pois:
        return None, "no poi"
    pick = next((p for p in pois if p["name"] == q), pois[0])
    return {
        "ok": True,
        "name": pick["name"] or q,
        "lat": pick["lat"],
        "lon": pick["lon"],
        "addr": pick["addr"],
        "type": pick["type"],
        "count": count,
    }, None


def _client_ip(handler):
    xff = handler.headers.get("X-Forwarded-For")
    if xff:
        return xff.split(",")[0].strip()
    real = handler.headers.get("X-Real-IP")
    if real:
        return real.strip()
    return handler.client_address[0]


def _geo_authorized(headers):
    # 单机部署在本机 relay 核验。Compose 的 geo 仅接入私网，网关已做 forward_auth。
    if os.environ.get("GEO_AUTH_AT_GATEWAY") == "1":
        return True
    token = headers.get("X-CarCloud-Token", "").strip()
    if not token or len(token) > 2048:
        return False
    conn = http.client.HTTPConnection("127.0.0.1", 8896, timeout=2)
    try:
        conn.request("GET", "/auth/verify", headers={"X-CarCloud-Token": token})
        with conn.getresponse() as result:
            return result.status == 200
    except (OSError, http.client.HTTPException, ValueError):
        return False
    finally:
        conn.close()


def _coord(lon, lat):
    if isinstance(lon, bool) or isinstance(lat, bool):
        raise ValueError("coordinate")
    x, y = float(lon), float(lat)
    if not (-180 <= x <= 180 and -90 <= y <= 90) or (x == 0 and y == 0):
        raise ValueError("coordinate")
    return "%.6f,%.6f" % (x, y)


def _drive_preview(origin, target):
    # Android GPS 为 WGS84，搜索结果已经是高德坐标，只转换起点。
    converted = _amap_get("https://restapi.amap.com/v3/assistant/coordinate/convert?" +
                          urllib.parse.urlencode(dict(key=KEY, locations=origin, coordsys="gps")))
    start = _coord(*converted["locations"].split(","))
    result = _amap_get("https://restapi.amap.com/v5/direction/driving?" +
                       urllib.parse.urlencode(dict(key=KEY, origin=start, destination=target,
                                                  strategy="32", show_fields="cost,polyline")))
    paths = result.get("route", {}).get("paths") or []
    if not paths:
        return {"ok": False, "err": "no route"}
    path = paths[0]
    meters, seconds = int(path["distance"]), int(path["cost"]["duration"])
    if not (0 < meters <= 20000000 and 0 < seconds <= 2592000):
        raise ValueError("route limits")
    points = []
    for step in path.get("steps") or []:
        for pair in (step.get("polyline") or "").split(";"):
            if not pair:
                continue
            x, y = _coord(*pair.split(",")).split(",")
            pt = [float(x), float(y)]
            if not points or pt != points[-1]:
                points.append(pt)
    # 车机侧卡只需缩略图，限制点数，并始终保留终点。
    if len(points) > 160:
        points = [points[i * (len(points) - 1) // 159] for i in range(160)]
    return {"ok": True, "meters": meters, "seconds": seconds, "points": points}


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_POST(self):
        # 起终点只放请求体，不进入 URL、访问日志或错误详情。
        self.close_connection = True
        # 先限时读完小请求体，避免部分系统在拒绝时直接重置仍有未读数据的连接。
        try:
            size = int(self.headers.get("Content-Length", "0"))
            if not 0 < size <= 1024:
                raise ValueError("length")
            self.connection.settimeout(4)
            body = self.rfile.read(size)
        except (OSError, ValueError):
            return self._json({"ok": False, "err": "invalid length"}, 400)
        if not _geo_authorized(self.headers):
            return self._json({"ok": False, "err": "unauthorized"}, 401)
        if self.path != "/geo" or self.headers.get_content_type() != "application/json":
            return self._json({"ok": False, "err": "unsupported"}, 400)
        try:
            data = json.loads(body)
            if not isinstance(data, dict) or data.get("op") != "drive":
                raise ValueError("operation")
            origin = _coord(data["lon"], data["lat"])
            target = _coord(data["dlon"], data["dlat"])
        except (ValueError, TypeError, KeyError, OverflowError):
            return self._json({"ok": False, "err": "invalid preview"}, 400)
        if not KEY:
            return self._json({"ok": False, "err": "unconfigured"}, 503)
        try:
            result = _drive_preview(origin, target)
        except service_health.ProviderError:
            return self._json({"ok": False, "err": "provider unavailable"}, 503)
        except (KeyError, ValueError, TypeError, AttributeError, OverflowError):
            return self._json({"ok": False, "err": "invalid route"}, 502)
        self._json(result)

    def do_GET(self):
        u = urllib.parse.urlparse(self.path)
        if u.path != "/geo":
            self._json({"ok": False, "err": "not found"}, 404)
            return

        if not _geo_authorized(self.headers):
            return self._json({"ok": False, "err": "unauthorized"}, 401)
        qs = urllib.parse.parse_qs(u.query)
        q = (qs.get("q") or [""])[0].strip()
        if not q and qs.get("probe") == ["1"]:
            # Do not submit a dummy POI, location or IP lookup to the provider.
            return self._json({"ok": bool(KEY), "configured": bool(KEY),
                               "error_code": "" if KEY else "unconfigured"})
        if not q:
            self._json({"ok": False, "err": "empty"})
            return
        if not KEY:
            message, hint = service_health.message_for("geo", "unconfigured")
            self._json({
                "ok": False, "err": "no key", "error": "unconfigured",
                "error_code": "unconfigured", "service": "geo",
                "message": message, "hint": hint,
            }, 503)
            return

        n = _int(qs, "n", 0)
        lat = _float(qs, "lat")
        lon = _float(qs, "lon")

        try:
            if n > 0:
                ip = _client_ip(self)
                adcode, city = _ip_region(ip)
                items, count = candidates(q, lat, lon, max(1, min(n, 10)), adcode)
                if not items:
                    self._json({"ok": False, "err": "no poi"})
                    return
                self._json({"ok": True, "list": items, "count": count, "city": city})
            else:
                hit, err = lookup(q)
                if hit is None:
                    self._json({"ok": False, "err": err or "not found"})
                    return
                self._json(hit)
        except service_health.ProviderError as exc:
            payload = {"ok": False, "err": exc.detail or exc.message}
            payload.update(exc.payload())
            self._json(payload, 503)
        except Exception as exc:  # 网络/解析异常都别把服务带崩
            err = _failure("upstream_error", type(exc).__name__)
            _record_error(err)
            payload = {"ok": False, "err": "upstream error"}
            payload.update(err.payload())
            self._json(payload, 503)

    def _json(self, obj, code=200):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Cache-Control", "no-store")
        if self.close_connection:
            self.send_header("Connection", "close")
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, fmt, *args):
        pass  # 请求行可能包含地点、坐标，不记录原文。


def _int(qs, key, default):
    try:
        return int((qs.get(key) or [default])[0])
    except (TypeError, ValueError):
        return default


def _float(qs, key):
    try:
        return float((qs.get(key) or [""])[0])
    except (TypeError, ValueError):
        return None


if __name__ == "__main__":
    bind = os.environ.get("CARCLOUD_BIND", "127.0.0.1")
    print(f"[geo] listen {bind}:{PORT}", flush=True)
    ThreadingHTTPServer((bind, PORT), Handler).serve_forever()
