"""Shared TTS provider adapters for carcloud relay and preset synthesis.

Supported providers
- xfyun  : iFlytek WebAPI v2 (reuses XF_APPID / XF_APIKEY / XF_APISECRET)
- openai : OpenAI-compatible POST {base_url}/audio/speech
- azure  : Azure Speech REST (region + subscription key)
- edge   : Microsoft Edge TTS via edge-tts (no API key; requires edge-tts/miniaudio)
- bailian: Alibaba Cloud Model Studio (DashScope HTTP TTS API; API key)

Realtime synthesis returns MP3 bytes because the Android voice plugin saves the
response to a `.mp3` temp file and plays it with MediaPlayer.
Batch preset synthesis returns 16 kHz mono signed 16-bit little-endian PCM.
PCM output is intentionally just bytes; callers wrap it into WAV as needed.
"""
import array
import asyncio
import base64
import hashlib
import hmac
import io
import json
import re
import sys
import time
import wave
from email.utils import formatdate
from urllib.error import HTTPError, URLError
from urllib.parse import quote, urlsplit
from urllib.request import Request
from upstream import urlopen
from xml.sax.saxutils import escape as xml_escape

PROVIDER_IDS = ("xfyun", "openai", "azure", "edge", "bailian")
PROVIDER_ALIASES = {
    "xfyun": "xfyun", "iflytek": "xfyun", "xf": "xfyun", "讯飞": "xfyun",
    "openai": "openai", "openai_compatible": "openai", "openai-compatible": "openai",
    "openai兼容": "openai", "兼容": "openai",
    "azure": "azure", "azure_speech": "azure", "azure-speech": "azure", "微软": "azure",
    "edge": "edge", "edge_tts": "edge", "edge-tts": "edge", "edgetts": "edge",
    "bailian": "bailian", "百炼": "bailian", "阿里云百炼": "bailian", "dashscope": "bailian",
    "aliyun": "bailian", "阿里云": "bailian", "modelstudio": "bailian", "model_studio": "bailian",
    "alibaba": "bailian",
}
DEFAULT_VOICES = {
    "xfyun": "x4_lingxiaolu_en",
    "openai": "alloy",
    "azure": "zh-CN-XiaoxiaoNeural",
    "edge": "zh-CN-XiaoxiaoNeural",
    "bailian": "longanhuan_v3.1",
}
DEFAULT_OPENAI_BASE = "https://api.openai.com/v1"
DEFAULT_BAILIAN_MODEL = "qwen-audio-3.1-tts-flash"
BAILIAN_SHARED_BASE_URLS = {
    "beijing": "https://dashscope.aliyuncs.com/api/v1",
    "singapore": "https://dashscope-intl.aliyuncs.com/api/v1",
    "cn-hongkong": "https://cn-hongkong.dashscope.aliyuncs.com/api/v1",
    "us-east-1": "https://dashscope-us.aliyuncs.com/api/v1",
}
BAILIAN_REGION_ALIASES = {
    "": "beijing", "beijing": "beijing", "cn-beijing": "beijing", "cn_beijing": "beijing",
    "china": "beijing", "北京": "beijing", "华北2": "beijing",
    "singapore": "singapore", "ap-southeast-1": "singapore", "intl": "singapore",
    "international": "singapore", "新加坡": "singapore",
    "cn-hongkong": "cn-hongkong", "hongkong": "cn-hongkong", "香港": "cn-hongkong",
    "us-east-1": "us-east-1", "virginia": "us-east-1", "弗吉尼亚": "us-east-1",
    "ap-northeast-1": "ap-northeast-1", "tokyo": "ap-northeast-1", "东京": "ap-northeast-1",
    "eu-central-1": "eu-central-1", "frankfurt": "eu-central-1", "法兰克福": "eu-central-1",
}
BAILIAN_REGION_RE = re.compile(r"^[a-z0-9-]{2,40}$")
BAILIAN_MODEL_RE = re.compile(r"^[A-Za-z0-9_.:-]{2,120}$")
MAX_AUDIO_BYTES = 256 * 1024
MAX_PCM_BYTES = 2 * 1024 * 1024
MAX_JSON_BYTES = 4 * 1024 * 1024
DEFAULT_TIMEOUT = 10.0
AZURE_REGION_RE = re.compile(r"^[A-Za-z0-9-]{2,40}$")
VOICE_SAFE_RE = re.compile(r"^[^\x00-\x1f\x7f]{1,120}$")


class TtsProviderError(RuntimeError):
    def __init__(self, code, message=None):
        self.code = str(code)
        super().__init__(message or "TTS provider error")


def normalize_provider(raw) -> str:
    s = str(raw or "").strip().lower()
    if not s:
        return "xfyun"
    provider = PROVIDER_ALIASES.get(s)
    if not provider:
        raise TtsProviderError("invalid_provider", "不支持的 TTS 平台：" + str(raw))
    return provider


def default_voice(provider: str) -> str:
    return DEFAULT_VOICES.get(normalize_provider(provider), DEFAULT_VOICES["xfyun"])


def looks_like_mp3(data: bytes) -> bool:
    if len(data) < 128:
        return False
    if data[:3] == b"ID3":
        return True
    return data[0] == 0xFF and (data[1] & 0xE0) == 0xE0


def normalize_openai_speech_url(base_url: str) -> str:
    s = str(base_url or "").strip().rstrip("/")
    if not s:
        s = DEFAULT_OPENAI_BASE
    if any(ch.isspace() for ch in s):
        raise TtsProviderError("config", "OpenAI 兼容接口地址不能包含空格")
    parts = urlsplit(s)
    if parts.scheme != "https" or not parts.netloc:
        raise TtsProviderError("config", "OpenAI 兼容接口地址必须是合法的 https:// 地址")
    if parts.username or parts.password:
        raise TtsProviderError("config", "OpenAI 兼容接口地址不能包含账号密码")
    if parts.query or parts.fragment:
        raise TtsProviderError("config", "OpenAI 兼容接口地址不能带查询参数或 # 片段")
    if not parts.path.rstrip("/").endswith("/audio/speech"):
        s = s + "/audio/speech"
    return s


def normalize_bailian_region(raw) -> str:
    s = str(raw or "").strip().lower()
    if s in BAILIAN_REGION_ALIASES:
        return BAILIAN_REGION_ALIASES[s]
    if s in ("cn-hongkong", "us-east-1", "ap-northeast-1", "eu-central-1"):
        return s
    if BAILIAN_REGION_RE.fullmatch(s):
        return s
    raise TtsProviderError("config", "百炼区域格式不正确，例如 beijing 或 singapore")


def normalize_bailian_base_url(base_url) -> str:
    s = str(base_url or "").strip().rstrip("/")
    if not s:
        return ""
    if len(s) > 300:
        raise TtsProviderError("config", "百炼接口地址过长")
    if any(ch.isspace() for ch in s):
        raise TtsProviderError("config", "百炼接口地址不能包含空格")
    if any(ch in s for ch in ("\n", "\r", "\x00")):
        raise TtsProviderError("config", "百炼接口地址包含非法字符")
    parts = urlsplit(s)
    if parts.scheme != "https" or not parts.netloc:
        raise TtsProviderError("config", "百炼接口地址必须是合法的 https:// 地址")
    if parts.username or parts.password:
        raise TtsProviderError("config", "百炼接口地址不能包含账号密码")
    if parts.query or parts.fragment:
        raise TtsProviderError("config", "百炼接口地址不能带查询参数或 # 片段")
    path = parts.path.rstrip("/")
    if "/services/" in path:
        path = path.split("/services/", 1)[0]
    if path.endswith("/compatible-mode/v1"):
        raise TtsProviderError("config", "百炼语音合成需填写 DashScope 接口地址（.../api/v1），不是 compatible-mode 地址")
    if not path or path == "/":
        path = "/api/v1"
    return "%s://%s%s" % (parts.scheme, parts.netloc, path)


def bailian_root_url(cfg: dict) -> str:
    base_url = normalize_bailian_base_url(cfg.get("base_url") or "")
    if base_url:
        return base_url
    region = normalize_bailian_region(cfg.get("region") or "")
    shared = BAILIAN_SHARED_BASE_URLS.get(region)
    if not shared:
        raise TtsProviderError("config", "百炼该地域需要填写业务空间专属接口地址（TTS_BASE_URL）")
    return shared


def bailian_is_multimodal(model: str) -> bool:
    m = str(model or "").strip().lower()
    return m == "qwen-tts" or m.startswith("qwen-tts-") or m.startswith("qwen3-tts")


def _require_voice(cfg: dict) -> str:
    provider = normalize_provider(cfg.get("provider"))
    voice = str(cfg.get("voice") or "").strip() or default_voice(provider)
    if not VOICE_SAFE_RE.fullmatch(voice):
        raise TtsProviderError("config", "音色参数不能为空或包含控制字符")
    return voice


def _timeout(cfg: dict, override=None) -> float:
    raw = override if override is not None else cfg.get("timeout", DEFAULT_TIMEOUT)
    try:
        value = float(raw)
    except (TypeError, ValueError):
        value = DEFAULT_TIMEOUT
    return max(2.0, min(30.0, value))


def config_from_env(env: dict) -> dict:
    """Build a normalized provider config from carcloud.env variables."""
    provider = normalize_provider(env.get("TTS_PROVIDER", "xfyun"))
    return {
        "provider": provider,
        "voice": str(env.get("TTS_VOICE") or "").strip() or default_voice(provider),
        "model": str(env.get("TTS_MODEL") or "").strip(),
        "base_url": str(env.get("TTS_BASE_URL") or "").strip(),
        "api_key": str(env.get("TTS_API_KEY") or "").strip(),
        "region": str(env.get("TTS_REGION") or "").strip(),
        "xf_appid": str(env.get("XF_APPID") or "").strip(),
        "xf_apikey": str(env.get("XF_APIKEY") or "").strip(),
        "xf_apisecret": str(env.get("XF_APISECRET") or "").strip(),
    }


def validate_config(cfg: dict) -> dict:
    """Validate and normalize a config dict; raises TtsProviderError('config')."""
    provider = normalize_provider((cfg or {}).get("provider"))
    voice = _require_voice(cfg or {})
    out = {
        "provider": provider,
        "voice": voice,
        "model": str((cfg or {}).get("model") or "").strip(),
        "base_url": str((cfg or {}).get("base_url") or "").strip(),
        "api_key": str((cfg or {}).get("api_key") or "").strip(),
        "region": str((cfg or {}).get("region") or "").strip(),
        "xf_appid": str((cfg or {}).get("xf_appid") or "").strip(),
        "xf_apikey": str((cfg or {}).get("xf_apikey") or "").strip(),
        "xf_apisecret": str((cfg or {}).get("xf_apisecret") or "").strip(),
        "timeout": _timeout(cfg or {}),
    }
    if provider == "xfyun":
        if not (out["xf_appid"] and out["xf_apikey"] and out["xf_apisecret"]):
            raise TtsProviderError("config", "服务器缺少讯飞凭据 XF_APPID / XF_APIKEY / XF_APISECRET")
    elif provider == "openai":
        out["base_url"] = normalize_openai_speech_url(out["base_url"])
        if not out["model"]:
            raise TtsProviderError("config", "OpenAI 兼容方案必须填写模型名（TTS_MODEL）")
        if not out["api_key"]:
            raise TtsProviderError("config", "OpenAI 兼容方案必须填写 API Key")
    elif provider == "azure":
        if not AZURE_REGION_RE.fullmatch(out["region"]):
            raise TtsProviderError("config", "Azure 区域（region）格式不正确，例如 eastasia")
        if not out["api_key"]:
            raise TtsProviderError("config", "Azure 方案必须填写订阅密钥")
    elif provider == "edge":
        pass
    elif provider == "bailian":
        out["model"] = out["model"] or DEFAULT_BAILIAN_MODEL
        if not BAILIAN_MODEL_RE.fullmatch(out["model"]):
            raise TtsProviderError("config", "百炼模型名格式不正确（如 qwen-audio-3.1-tts-flash）")
        if "realtime" in out["model"].lower():
            raise TtsProviderError("config", "百炼非实时合成不支持 realtime 模型，请使用 qwen-audio-3.1-tts-flash 等非实时模型")
        if not out["api_key"]:
            raise TtsProviderError("config", "百炼方案必须填写 API Key")
        out["region"] = normalize_bailian_region(out["region"])
        out["base_url"] = normalize_bailian_base_url(out["base_url"])
        if not out["base_url"] and out["region"] not in BAILIAN_SHARED_BASE_URLS:
            raise TtsProviderError("config", "百炼该地域需要填写业务空间专属接口地址（TTS_BASE_URL）")
    return out


def _http_post(url: str, payload: bytes, headers: dict, timeout: float,
               max_bytes: int = MAX_AUDIO_BYTES) -> bytes:
    req = Request(url, data=payload, headers=headers, method="POST")
    try:
        with urlopen(req, timeout=timeout) as resp:
            raw = resp.read(max_bytes + 1)
    except HTTPError as exc:
        raise TtsProviderError("http_%s" % exc.code, "TTS 服务返回 HTTP %s" % exc.code) from exc
    except URLError as exc:
        raise TtsProviderError("network", "TTS 网络请求失败") from exc
    except TimeoutError as exc:
        raise TtsProviderError("timeout", "TTS 请求超时") from exc
    if len(raw) > max_bytes:
        raise TtsProviderError("too_large", "TTS 音频过大")
    return raw


# ---------------- iFlytek WebAPI v2 ----------------
def _xf_tts_url(cfg: dict) -> str:
    host = "tts-api.xfyun.cn"
    path = "/v2/tts"
    date = formatdate(usegmt=True)
    origin = "host: %s\ndate: %s\nGET %s HTTP/1.1" % (host, date, path)
    sig = base64.b64encode(
        hmac.new(cfg["xf_apisecret"].encode(), origin.encode("utf-8"), hashlib.sha256).digest()
    ).decode()
    auth_origin = (
        'api_key="%s", algorithm="hmac-sha256", headers="host date request-line", signature="%s"'
        % (cfg["xf_apikey"], sig)
    )
    auth = base64.b64encode(auth_origin.encode()).decode()
    return "wss://%s%s?host=%s&date=%s&authorization=%s" % (
        host, path, host, quote(date, safe=""), quote(auth, safe=""),
    )


async def _xf_synthesize(text: str, cfg: dict, audio_format: str, timeout: float) -> bytes:
    try:
        from websockets.asyncio.client import connect
    except Exception as exc:
        raise TtsProviderError("dependency", "缺少 websockets 依赖") from exc
    raw_mode = audio_format == "pcm"
    business = {
        "aue": "raw" if raw_mode else "lame",
        "auf": "audio/L16;rate=16000",
        "vcn": cfg["voice"],
        "tte": "UTF8",
        "speed": 50,
        "volume": 50,
        "pitch": 50,
        "bgs": 0,
    }
    if not raw_mode:
        business["sfl"] = 1
    request = {
        "common": {"app_id": cfg["xf_appid"]},
        "business": business,
        "data": {"status": 2, "text": base64.b64encode(text.encode("utf-8")).decode()},
    }
    chunks = []
    total = 0
    limit = MAX_PCM_BYTES if raw_mode else MAX_AUDIO_BYTES
    async with connect(
        _xf_tts_url(cfg), max_size=1024 * 1024, open_timeout=5,
        close_timeout=0.05, ping_interval=None,
    ) as ws:
        await ws.send(json.dumps(request, ensure_ascii=False))
        while True:
            raw = await asyncio.wait_for(ws.recv(), timeout=timeout)
            if isinstance(raw, bytes):
                raw = raw.decode("utf-8", "strict")
            msg = json.loads(raw)
            header = msg.get("header") or {}
            code = msg.get("code", header.get("code"))
            if code not in (0, None):
                raise TtsProviderError(str(code), "讯飞 TTS 返回错误 code=%s" % code)
            data = msg.get("data") or {}
            audio_b64 = data.get("audio")
            if audio_b64:
                chunk = base64.b64decode(audio_b64)
                total += len(chunk)
                if total > limit:
                    raise TtsProviderError("too_large", "TTS 音频过大")
                chunks.append(chunk)
            if data.get("status") == 2:
                break
    audio = b"".join(chunks)
    if raw_mode:
        if len(audio) < 320:
            raise TtsProviderError("empty_audio", "讯飞 TTS 返回音频为空或过短")
        return audio
    if not looks_like_mp3(audio):
        raise TtsProviderError("invalid_audio", "讯飞 TTS 返回音频不是有效 MP3")
    return audio


# ---------------- OpenAI-compatible /audio/speech ----------------
async def _openai_synthesize(text: str, cfg: dict, response_format: str, timeout: float) -> bytes:
    url = cfg["base_url"]
    body = json.dumps({
        "model": cfg["model"],
        "input": text,
        "voice": cfg["voice"],
        "response_format": response_format,
    }, ensure_ascii=False).encode("utf-8")
    headers = {
        "Authorization": "Bearer " + cfg["api_key"],
        "Content-Type": "application/json",
        "Accept": "audio/*, application/json",
        "User-Agent": "shanoye-carcloud/1.0",
    }
    limit = MAX_PCM_BYTES if response_format != "mp3" else MAX_AUDIO_BYTES
    return await asyncio.to_thread(_http_post, url, body, headers, timeout, limit)


# ---------------- Azure Speech REST ----------------
def _azure_endpoint(cfg: dict) -> str:
    region = cfg["region"]
    if not AZURE_REGION_RE.fullmatch(region):
        raise TtsProviderError("config", "Azure 区域格式不正确")
    return "https://%s.tts.speech.microsoft.com/cognitiveservices/v1" % region


def _azure_ssml(text: str, voice: str) -> bytes:
    m = re.match(r"^([a-z]{2}-[A-Z]{2})-", voice)
    lang = m.group(1) if m else "zh-CN"
    ssml = (
        "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='%s'>"
        "<voice name='%s'>%s</voice></speak>"
        % (lang, xml_escape(voice, {'"': '&quot;', "'": '&apos;'}), xml_escape(text))
    )
    return ssml.encode("utf-8")


async def _azure_synthesize(text: str, cfg: dict, output_format: str, timeout: float) -> bytes:
    headers = {
        "Ocp-Apim-Subscription-Key": cfg["api_key"],
        "Content-Type": "application/ssml+xml; charset=utf-8",
        "X-Microsoft-OutputFormat": output_format,
        "User-Agent": "shanoye-carcloud/1.0",
    }
    limit = MAX_PCM_BYTES if output_format != "audio-24khz-48kbitrate-mono-mp3" else MAX_AUDIO_BYTES
    return await asyncio.to_thread(
        _http_post, _azure_endpoint(cfg), _azure_ssml(text, cfg["voice"]), headers, timeout, limit
    )


# ---------------- Microsoft Edge TTS ----------------
async def _edge_mp3(text: str, cfg: dict, timeout: float) -> bytes:
    try:
        import edge_tts
    except Exception as exc:
        raise TtsProviderError("dependency", "服务器缺少 edge-tts 依赖") from exc

    async def collect():
        comm = edge_tts.Communicate(text, cfg["voice"])
        chunks = []
        total = 0
        async for item in comm.stream():
            if item.get("type") == "audio":
                chunk = item.get("data") or b""
                total += len(chunk)
                if total > MAX_AUDIO_BYTES:
                    raise TtsProviderError("too_large", "TTS 音频过大")
                chunks.append(chunk)
        return b"".join(chunks)

    try:
        audio = await asyncio.wait_for(collect(), timeout=max(timeout, 8.0))
    except asyncio.TimeoutError as exc:
        raise TtsProviderError("timeout", "Edge TTS 请求超时") from exc
    except TtsProviderError:
        raise
    except Exception as exc:
        raise TtsProviderError("edge", "Edge TTS 合成失败（%s）" % type(exc).__name__) from exc
    if not looks_like_mp3(audio):
        raise TtsProviderError("invalid_audio", "Edge TTS 返回音频不是有效 MP3")
    return audio


# ---------------- Alibaba Cloud Model Studio (Bailian / DashScope) ----------------
def _bailian_error_detail(exc) -> str:
    try:
        raw = exc.read(4096)
        data = json.loads(raw.decode("utf-8", "replace"))
        code = str(data.get("code") or "").strip()
        msg = str(data.get("message") or data.get("msg") or "").strip()
        parts = [p for p in (code, msg[:120]) if p]
        return "（%s）" % " · ".join(parts) if parts else ""
    except Exception:
        return ""


def _bailian_post_json(url: str, payload: dict, api_key: str, timeout: float) -> bytes:
    body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    headers = {
        "Authorization": "Bearer " + api_key,
        "Content-Type": "application/json",
        "Accept": "application/json",
        "User-Agent": "shanoye-carcloud/1.0",
    }
    req = Request(url, data=body, headers=headers, method="POST")
    try:
        with urlopen(req, timeout=timeout) as resp:
            raw = resp.read(MAX_JSON_BYTES + 1)
    except HTTPError as exc:
        raise TtsProviderError(
            "http_%s" % exc.code, "百炼 TTS 返回 HTTP %s%s" % (exc.code, _bailian_error_detail(exc))
        ) from exc
    except URLError as exc:
        raise TtsProviderError("network", "百炼 TTS 网络请求失败") from exc
    except TimeoutError as exc:
        raise TtsProviderError("timeout", "百炼 TTS 请求超时") from exc
    if len(raw) > MAX_JSON_BYTES:
        raise TtsProviderError("too_large", "百炼 TTS 响应过大")
    return raw


# 百炼部分模型返回 HTTP 格式的 OSS 临时签名地址。只升级标准 OSS 域名，
# 保留原始路径和签名查询串，首次请求即使用 HTTPS，失败时不降级。
_BAILIAN_OSS_HOST = re.compile(
    r"[a-z0-9][a-z0-9-]{1,61}[a-z0-9]\.oss-[a-z0-9]+(?:-[a-z0-9]+)*\.aliyuncs\.com",
    re.ASCII | re.IGNORECASE,
)


def _bailian_audio_url(url: str) -> str:
    invalid = TtsProviderError("invalid_response", "百炼音频地址格式无效")
    if len(url) > 4096 or re.search(r"[\x00-\x20\x7f\\#]", url):
        raise invalid
    try:
        parts = urlsplit(url)
        port = parts.port
    except ValueError:
        raise invalid from None
    if not parts.hostname or parts.username is not None or parts.password is not None:
        raise invalid
    if parts.scheme == "https" and port != 0:
        return url
    if (parts.scheme == "http" and _BAILIAN_OSS_HOST.fullmatch(parts.netloc)
            and len(url) < 4096):
        return "https" + url[4:]
    raise invalid


def _http_get_audio(url: str, timeout: float, max_bytes: int) -> bytes:
    url = _bailian_audio_url(url)
    req = Request(url, headers={"User-Agent": "shanoye-carcloud/1.0", "Accept": "audio/*, */*"})
    try:
        with urlopen(req, timeout=timeout) as resp:
            try:
                clen = int(resp.headers.get("Content-Length") or "0")
            except Exception:
                clen = 0
            if clen > max_bytes:
                raise TtsProviderError("too_large", "TTS 音频过大")
            raw = resp.read(max_bytes + 1)
    except HTTPError as exc:
        raise TtsProviderError("http_%s" % exc.code, "百炼音频下载返回 HTTP %s" % exc.code) from exc
    except URLError as exc:
        raise TtsProviderError("network", "百炼音频下载失败") from exc
    except TimeoutError as exc:
        raise TtsProviderError("timeout", "百炼音频下载超时") from exc
    if len(raw) > max_bytes:
        raise TtsProviderError("too_large", "TTS 音频过大")
    if len(raw) < 128:
        raise TtsProviderError("empty_audio", "百炼 TTS 返回音频为空或过短")
    return raw


def _bailian_extract_audio(data: dict, timeout: float, max_bytes: int) -> bytes:
    if not isinstance(data, dict):
        raise TtsProviderError("invalid_response", "百炼 TTS 响应格式无效")
    status_code = data.get("status_code")
    code_raw = str(data.get("code") or "").strip()
    if code_raw or (status_code not in (None, 200, "200")):
        safe = re.sub(r"[^A-Za-z0-9_-]", "_", code_raw or str(status_code) or "error")[:40] or "error"
        msg = str(data.get("message") or data.get("msg") or "").strip()[:120]
        raise TtsProviderError(
            "bailian_" + safe,
            "百炼 TTS 返回错误（%s）" % (msg or code_raw or ("status=%s" % status_code)),
        )
    output = data.get("output")
    audio = output.get("audio") if isinstance(output, dict) else None
    if not isinstance(audio, dict):
        audio = {}
    data_b64 = str(audio.get("data") or "").strip()
    url = str(audio.get("url") or "").strip()
    if data_b64:
        if data_b64.startswith("data:") and "," in data_b64:
            data_b64 = data_b64.split(",", 1)[1]
        try:
            audio_bytes = base64.b64decode(data_b64, validate=False)
        except Exception:
            audio_bytes = b""
        if len(audio_bytes) >= 128:
            if len(audio_bytes) > max_bytes:
                raise TtsProviderError("too_large", "TTS 音频过大")
            return audio_bytes
    if url:
        return _http_get_audio(url, timeout, max_bytes)
    raise TtsProviderError("empty_audio", "百炼 TTS 未返回音频数据或下载地址")


def _bailian_build_request(text: str, cfg: dict, response_format: str):
    model = cfg["model"] or DEFAULT_BAILIAN_MODEL
    if bailian_is_multimodal(model):
        return "/services/aigc/multimodal-generation/generation", {
            "model": model,
            "input": {
                "text": text,
                "voice": cfg["voice"],
                "language_type": "Auto",
            },
        }
    audio_format = "mp3" if response_format == "mp3" else "wav"
    sample_rate = 22050 if audio_format == "mp3" else 24000
    return "/services/audio/tts/SpeechSynthesizer", {
        "model": model,
        "input": {
            "text": text,
            "voice": cfg["voice"],
            "format": audio_format,
            "sample_rate": sample_rate,
        },
    }


async def _bailian_synthesize(text: str, cfg: dict, response_format: str, timeout: float) -> bytes:
    root = bailian_root_url(cfg)
    path, payload = _bailian_build_request(text, cfg, response_format)
    raw = await asyncio.to_thread(_bailian_post_json, root + path, payload, cfg["api_key"], timeout)
    try:
        data = json.loads(raw.decode("utf-8", "replace"))
    except Exception as exc:
        raise TtsProviderError("invalid_response", "百炼 TTS 响应不是合法 JSON") from exc
    max_bytes = MAX_PCM_BYTES
    return await asyncio.to_thread(_bailian_extract_audio, data, timeout, max_bytes)


def transcode_audio_to_mp3(data: bytes) -> bytes:
    """Normalize non-MP3 provider audio (e.g. Qwen3-TTS WAV) to MP3 for MediaPlayer."""
    if looks_like_mp3(data):
        return data
    try:
        import lameenc
        import miniaudio
    except Exception as exc:
        raise TtsProviderError(
            "dependency",
            "该百炼模型返回非 MP3 音频，服务器需安装 miniaudio 与 lameenc；也可改用 qwen-audio-3.1-tts-flash 模型",
        ) from exc
    try:
        decoded = miniaudio.decode(
            bytes(data), output_format=miniaudio.SampleFormat.SIGNED16,
            nchannels=1, sample_rate=24000,
        )
        pcm = array.array("h", decoded.samples)
        if sys.byteorder != "little":
            pcm.byteswap()
        encoder = lameenc.Encoder()
        encoder.set_bit_rate(64)
        encoder.set_in_sample_rate(24000)
        encoder.set_channels(1)
        encoder.set_quality(2)
        # lameenc can return bytearray. The miniaudio C binding requires immutable bytes.
        mp3 = bytes(encoder.encode(pcm.tobytes()) + encoder.flush())
    except Exception as exc:
        raise TtsProviderError("decode", "百炼返回音频转 MP3 失败") from exc
    if not looks_like_mp3(mp3):
        raise TtsProviderError("invalid_audio", "百炼返回音频转 MP3 失败")
    return mp3


# ---------------- PCM helpers ----------------
def _downmix_and_resample_pcm16(pcm: bytes, src_rate: int, channels: int, dst_rate: int = 16000) -> bytes:
    if len(pcm) < 2:
        raise TtsProviderError("empty_audio", "合成音频为空")
    if len(pcm) % 2:
        pcm = pcm[:-1]
    src = array.array("h")
    src.frombytes(pcm)
    if sys.byteorder != "little":
        src.byteswap()
    channels = max(1, int(channels))
    if channels > 1:
        usable = (len(src) // channels) * channels
        mono = array.array("h", [0]) * (usable // channels)
        for i in range(len(mono)):
            acc = 0
            base = i * channels
            for c in range(channels):
                acc += src[base + c]
            mono[i] = int(acc / channels)
        src = mono
    if src_rate != dst_rate and src_rate > 0:
        n_in = len(src)
        n_out = max(1, int(round(n_in * dst_rate / float(src_rate))))
        out = array.array("h", [0]) * n_out
        step = src_rate / float(dst_rate)
        for i in range(n_out):
            pos = i * step
            j = int(pos)
            if j >= n_in - 1:
                out[i] = src[n_in - 1]
            else:
                frac = pos - j
                a = src[j]
                b = src[j + 1]
                out[i] = int(round(a + (b - a) * frac))
        src = out
    out_pcm = src.tobytes()
    if sys.byteorder != "little":
        arr = array.array("h")
        arr.frombytes(out_pcm)
        arr.byteswap()
        out_pcm = arr.tobytes()
    if len(out_pcm) < 320:
        raise TtsProviderError("empty_audio", "合成音频过短")
    return out_pcm


def decode_mp3_to_pcm16k(data: bytes) -> bytes:
    try:
        import miniaudio
    except Exception as exc:
        raise TtsProviderError("dependency", "服务器缺少 miniaudio，无法把 MP3 转为预制 WAV") from exc
    try:
        decoded = miniaudio.decode(
            bytes(data), output_format=miniaudio.SampleFormat.SIGNED16,
            nchannels=1, sample_rate=16000,
        )
        pcm = array.array("h", decoded.samples).tobytes()
    except Exception as exc:
        raise TtsProviderError("decode", "MP3 解码失败") from exc
    if sys.byteorder != "little":
        arr = array.array("h")
        arr.frombytes(pcm)
        arr.byteswap()
        pcm = arr.tobytes()
    if len(pcm) < 320:
        raise TtsProviderError("empty_audio", "解码后的音频过短")
    return pcm


def wav_to_pcm16k(data: bytes) -> bytes:
    try:
        with wave.open(io.BytesIO(data), "rb") as wf:
            channels = wf.getnchannels()
            width = wf.getsampwidth()
            rate = wf.getframerate()
            frames = wf.readframes(wf.getnframes())
    except Exception as exc:
        raise TtsProviderError("decode", "WAV 响应解析失败") from exc
    if width != 2:
        raise TtsProviderError("decode", "仅支持 16bit WAV")
    return _downmix_and_resample_pcm16(frames, rate, channels)


def decode_audio_to_pcm16k(data: bytes) -> bytes:
    if data[:4] == b"RIFF" and data[8:12] == b"WAVE":
        return wav_to_pcm16k(data)
    return decode_mp3_to_pcm16k(data)


# ---------------- public dispatch ----------------
async def synthesize_mp3_async(text: str, cfg: dict, timeout=None) -> bytes:
    """Return MP3 bytes for realtime /voice/tts playback."""
    cfg = validate_config(cfg)
    t = _timeout(cfg, timeout)
    text = str(text or "").strip()
    if not text:
        raise TtsProviderError("config", "合成文本不能为空")
    provider = cfg["provider"]
    if provider == "xfyun":
        return await _xf_synthesize(text, cfg, "mp3", t)
    if provider == "openai":
        audio = await _openai_synthesize(text, cfg, "mp3", t)
        if not looks_like_mp3(audio):
            raise TtsProviderError("invalid_audio", "OpenAI 兼容服务返回的不是 MP3")
        return audio
    if provider == "azure":
        audio = await _azure_synthesize(text, cfg, "audio-24khz-48kbitrate-mono-mp3", t)
        if not looks_like_mp3(audio):
            raise TtsProviderError("invalid_audio", "Azure TTS 返回的不是 MP3")
        return audio
    if provider == "edge":
        return await _edge_mp3(text, cfg, t)
    if provider == "bailian":
        audio = await _bailian_synthesize(text, cfg, "mp3", t)
        if not looks_like_mp3(audio):
            audio = await asyncio.to_thread(transcode_audio_to_mp3, audio)
        if len(audio) > MAX_AUDIO_BYTES:
            raise TtsProviderError("too_large", "TTS 音频过大")
        return audio
    raise TtsProviderError("invalid_provider", "不支持的 TTS 平台")


async def synthesize_pcm16k_async(text: str, cfg: dict, timeout=None) -> bytes:
    """Return 16k mono signed 16-bit little-endian PCM for preset WAVs."""
    cfg = validate_config(cfg)
    t = _timeout(cfg, timeout)
    text = str(text or "").strip()
    if not text:
        raise TtsProviderError("config", "合成文本不能为空")
    provider = cfg["provider"]
    if provider == "xfyun":
        return await _xf_synthesize(text, cfg, "pcm", t)
    if provider == "openai":
        # Requesting MP3 works across OpenAI-compatible platforms; decode locally
        # on the server so every provider yields the same 16k mono PCM preset.
        audio = await _openai_synthesize(text, cfg, "mp3", t)
        if not looks_like_mp3(audio):
            raise TtsProviderError("invalid_audio", "OpenAI 兼容服务返回的不是 MP3")
        return await asyncio.to_thread(decode_mp3_to_pcm16k, audio)
    if provider == "azure":
        audio = await _azure_synthesize(text, cfg, "audio-24khz-48kbitrate-mono-mp3", t)
        if not looks_like_mp3(audio):
            raise TtsProviderError("invalid_audio", "Azure TTS 返回的不是 MP3")
        return await asyncio.to_thread(decode_mp3_to_pcm16k, audio)
    if provider == "edge":
        mp3 = await _edge_mp3(text, cfg, t)
        return await asyncio.to_thread(decode_mp3_to_pcm16k, mp3)
    if provider == "bailian":
        audio = await _bailian_synthesize(text, cfg, "wav", t)
        return await asyncio.to_thread(decode_audio_to_pcm16k, audio)
    raise TtsProviderError("invalid_provider", "不支持的 TTS 平台")