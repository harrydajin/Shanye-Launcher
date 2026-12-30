"""CarCloud 在线服务凭据健康状态与上游错误分类。

目标：API Key 过期/无效、服务商额度耗尽、配置缺失等问题不再被中继折叠成
笼统的 503，而是把「哪项服务、什么原因、去哪里处理」统一记录到状态文件，
供 /voice/ping、车机账号服务页、语音助手状态页和发布中心 API 密钥页展示。

状态文件只存脱敏后的摘要，不保存 API Key 明文。
"""
from __future__ import annotations

import hashlib
import json
import os
import re
import tempfile
import threading
import time
from typing import Any

try:
    import fcntl
except ImportError:  # Windows 本地调试
    fcntl = None

HEALTH_PATH = "/opt/carcloud/service_health.json"
_LOCK = threading.Lock()

SERVICE_ORDER = ("asr", "ai", "tts", "geo")

SERVICE_LABELS = {
    "asr": "讯飞语音识别",
    "ai": "云端 AI",
    "tts": "语音合成",
    "geo": "高德地图",
}

PERSISTENT_FAILURES = {"invalid_key", "quota_exhausted", "config_error", "unconfigured"}
TRANSIENT_FAILURES = {"network", "rate_limited", "upstream_error"}

_FAILURE_TEXT = {
    "ai": {
        "invalid_key": ("云端 AI 密钥已过期或无效，请到发布中心更新", "服务端 carcloud.env 中的 AI_API_KEY"),
        "quota_exhausted": ("云端 AI 额度已用完，请检查模型账户余额", "服务端 carcloud.env 中的 检查 AI_API_KEY 对应账户的余额/额度"),
        "config_error": ("云端 AI 配置有误，请检查接口地址和模型", "服务端 carcloud.env 中的 AI_API_URL / AI_MODEL"),
        "unconfigured": ("未配置云端 AI 密钥，请到发布中心填写", "服务端 carcloud.env 中的 填写 AI_API_URL / AI_API_KEY / AI_MODEL"),
        "network": ("无法连接云端 AI，请检查网络", ""),
        "rate_limited": ("云端 AI 请求过于频繁，请稍后再试", ""),
        "upstream_error": ("云端 AI 服务暂时异常，请稍后再试", ""),
        "unknown": ("云端 AI 状态尚未检测", ""),
    },
    "tts": {
        "invalid_key": ("语音合成密钥已过期或无效，请到发布中心更新", "山野发布中心 → API 密钥 / 音色配置 → 更新当前 TTS 服务商凭据"),
        "quota_exhausted": ("语音合成额度已用完，请检查服务商账户余额", "山野发布中心 → API 密钥 / 音色配置 → 检查 TTS 服务商余额/额度"),
        "config_error": ("语音合成配置不完整，请检查音色与服务商配置", "山野发布中心 → API 密钥 / 音色配置"),
        "unconfigured": ("未配置语音合成凭据，请到发布中心填写", "山野发布中心 → API 密钥 / 音色配置"),
        "network": ("无法连接语音合成服务，请检查网络", ""),
        "rate_limited": ("语音合成请求过于频繁，请稍后再试", ""),
        "upstream_error": ("语音合成服务暂时异常，请稍后再试", ""),
        "unknown": ("语音合成状态尚未检测", ""),
    },
    "asr": {
        "invalid_key": ("讯飞语音凭据已过期或无效，请到发布中心更新", "服务端 carcloud.env 中的 XF_APPID / XF_APIKEY / XF_APISECRET"),
        "quota_exhausted": ("讯飞语音识别额度已用完，请检查讯飞账户余量", "讯飞开放平台 → 语音听写服务余量；或在山野发布中心更换讯飞凭据"),
        "config_error": ("讯飞语音识别配置有误，请检查讯飞凭据", "服务端 carcloud.env 中的 XF_APPID / XF_APIKEY / XF_APISECRET"),
        "unconfigured": ("未配置讯飞语音凭据，请到发布中心填写", "服务端 carcloud.env 中的 填写 XF_APPID / XF_APIKEY / XF_APISECRET"),
        "network": ("无法连接讯飞语音识别，请检查网络", ""),
        "rate_limited": ("讯飞语音识别请求过于频繁，请稍后再试", ""),
        "upstream_error": ("讯飞语音识别服务暂时异常，请稍后再试", ""),
        "unknown": ("讯飞语音识别状态尚未检测", ""),
    },
    "geo": {
        "invalid_key": ("高德地图 Key 已过期或无效，请到发布中心更新", "部署目录 .env 中的 AMAP_KEY"),
        "quota_exhausted": ("高德地图额度已用完，请检查高德账户配额", "高德开放平台 → Web 服务配额；或在山野发布中心更换 AMAP_KEY"),
        "config_error": ("高德地图配置有误，请检查 Web 服务 Key", "部署目录 .env 中的 AMAP_KEY"),
        "unconfigured": ("未配置高德地图 Key，请到发布中心填写", "服务端 carcloud.env 中的 填写 AMAP_KEY"),
        "network": ("无法连接高德地图服务，请检查网络", ""),
        "rate_limited": ("高德地图请求过于频繁，请稍后再试", ""),
        "upstream_error": ("高德地图服务暂时异常，请稍后再试", ""),
        "unknown": ("高德地图状态尚未检测", ""),
    },
}


class ProviderError(RuntimeError):
    """上游在线服务的结构化错误，可直接转成客户端 JSON。"""

    def __init__(
        self,
        kind: str,
        service: str,
        message: str,
        hint: str = "",
        detail: str = "",
        http_status: int | None = None,
        provider: str = "",
    ) -> None:
        super().__init__(message)
        self.kind = kind
        self.service = service
        self.message = message
        self.hint = hint
        # Never echo raw provider responses, request URLs or exceptions to clients.
        self.detail = ""
        self.http_status = http_status
        self.provider = provider

    def payload(self) -> dict[str, Any]:
        return {
            "error": self.kind,
            "error_code": self.kind,
            "service": self.service,
            "message": self.message,
            "hint": self.hint,
            "detail": self.detail,
        }


def health_path() -> str:
    return os.environ.get("CARCLOUD_HEALTH_PATH") or HEALTH_PATH


def fingerprint(*parts: Any) -> str:
    h = hashlib.sha256()
    for part in parts:
        h.update(("" if part is None else str(part)).encode("utf-8", "replace"))
        h.update(b"\0")
    return h.hexdigest()[:16]


def sanitize_detail(text: Any, limit: int = 240) -> str:
    s = str(text or "").replace("\r", " ").replace("\n", " ").strip()
    s = re.sub(r"(?i)bearer\s+[A-Za-z0-9._\-]{6,}", "Bearer ***", s)
    s = re.sub(r"\bsk-[A-Za-z0-9_\-]{6,}", "sk-***", s)
    return s[:limit]


def message_for(service: str, kind: str) -> tuple[str, str]:
    table = _FAILURE_TEXT.get(service) or _FAILURE_TEXT["ai"]
    return table.get(kind) or table["upstream_error"]


def classify_provider(service: str, status: int | None = None, code: Any = "", detail: Any = "") -> str:
    """把供应商 HTTP 状态/错误码/响应文本归一化为可展示的失败类型。"""
    code_text = str(code or "")
    detail_text = str(detail or "")
    hay = f"{code_text} {detail_text}".lower()

    quota_markers = (
        "insufficient_quota", "insufficient quota", "quota_exceeded", "quota exceeded",
        "exceeded your current quota", "allocationquota", "arrearage", "insufficient balance",
        "insufficient_balance", "billing_not_active", "credit balance", "余额不足", "欠费",
        "额度", "配额", "daily_query_over_limit", "user_daily_query_over_limit",
        "over_quota", "quota", "free tier", "daily limit", "日调用量", "调用量已用完",
    )
    invalid_markers = (
        "invalid_api_key", "invalidapikey", "invalid api key", "invalid_api_key",
        "incorrect api key", "api key not valid", "api key expired", "api_key_expired",
        "invalid authentication", "authentication failed", "unauthorized", "invalid access token",
        "invalid_user_key", "invalid user key", "invalid_user_scode", "userkey_plan_expire",
        "userkey_plat_nomatch", "user_key_recycled", "invalid_user_signature",
        "鉴权失败", "认证失败", "密钥无效", "密钥过期", "授权失败", "非法授权",
    )
    rate_markers = (
        "rate_limit", "rate limit", "rate_limit_exceeded", "throttl", "too many requests",
        "access_too_frequent", "qps_has_exceeded", "qps exceeded", "并发超限",
        "请求过于频繁", "qps超限", "频率限制", "tpm limit", "rpm limit",
    )
    network_markers = (
        "timed out", "timeout", "connection refused", "connection reset", "name or service not known",
        "temporary failure in name resolution", "network is unreachable", "connection aborted",
        "remote end closed", "连接超时", "网络不可达", "域名解析",
    )
    config_markers = (
        "not configured", "missing api_key", "missing api key", "api key is required",
        "必须填写", "未配置", "model not found", "does not exist", "unknown model",
        "invalid model", "invalid endpoint", "no such model", "模型不存在",
    )

    # 已知讯飞错误码（WebAPI / 听写 / 合成）
    numeric = re.sub(r"\D", "", code_text)
    if service == "asr":
        if numeric in {"11202", "11200"}:
            return "quota_exhausted"
        if numeric in {"11201"}:
            return "rate_limited"
        if numeric in {"10105", "10110", "10313", "11203"}:
            return "invalid_key"

    if any(m in hay for m in quota_markers):
        return "quota_exhausted"
    if any(m in hay for m in invalid_markers):
        return "invalid_key"
    if status in (401, 403):
        return "invalid_key"
    if status == 402:
        return "quota_exhausted"
    if any(m in hay for m in rate_markers) or status == 429:
        return "rate_limited"
    if any(m in hay for m in network_markers):
        return "network"
    if str(code or "").strip().lower() in {"config", "invalid_config", "invalid_provider"}:
        return "config_error"
    if any(m in hay for m in config_markers):
        return "config_error"
    if status == 404:
        return "config_error"
    return "upstream_error"


def provider_error(
    service: str,
    status: int | None = None,
    code: Any = "",
    detail: Any = "",
    provider: str = "",
) -> ProviderError:
    kind = classify_provider(service, status=status, code=code, detail=detail)
    message, hint = message_for(service, kind)
    raw = " ".join(str(x) for x in (code, detail) if x)
    return ProviderError(
        kind=kind,
        service=service,
        message=message,
        hint=hint,
        detail=raw,
        http_status=status,
        provider=provider,
    )


def _default_store() -> dict[str, Any]:
    return {"version": 1, "services": {}}


def _read_store_unlocked(path: str) -> dict[str, Any]:
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
        if isinstance(data, dict) and isinstance(data.get("services"), dict):
            data.setdefault("version", 1)
            return data
    except (OSError, ValueError):
        pass
    return _default_store()


def _read_store() -> dict[str, Any]:
    return _read_store_unlocked(health_path())


def _write_store_unlocked(path: str, data: dict[str, Any]) -> None:
    directory = os.path.dirname(path) or "."
    fd, tmp = tempfile.mkstemp(prefix=".service_health.", suffix=".tmp", dir=directory)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(data, f, ensure_ascii=False, indent=2, sort_keys=True)
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp, path)
    finally:
        try:
            if os.path.exists(tmp):
                os.unlink(tmp)
        except OSError:
            pass


def _update(service: str, mutate) -> None:
    if service not in SERVICE_LABELS:
        return
    path = health_path()
    with _LOCK:
        lock_file = None
        try:
            if fcntl is not None:
                lock_file = open(path + ".lock", "a+")
                fcntl.flock(lock_file.fileno(), fcntl.LOCK_EX)
            data = _read_store_unlocked(path)
            services = data.setdefault("services", {})
            before = services.get(service)
            after = mutate(before if isinstance(before, dict) else None)
            if after is None:
                return
            if after == before:
                return
            services[service] = after
            _write_store_unlocked(path, data)
        except OSError:
            # 状态记录失败不能影响正常业务请求
            pass
        finally:
            if lock_file is not None:
                try:
                    fcntl.flock(lock_file.fileno(), fcntl.LOCK_UN)
                except OSError:
                    pass
                try:
                    lock_file.close()
                except OSError:
                    pass


def record(
    service: str,
    state: str,
    message: str = "",
    hint: str = "",
    credential: str = "",
    provider: str = "",
    detail: str = "",
    fp: str = "",
) -> None:
    if message == "":
        message, default_hint = message_for(service, state)
        hint = hint or default_hint

    def mutate(old: dict[str, Any] | None) -> dict[str, Any] | None:
        if old and fp and old.get("fingerprint") == fp:
            old_state = old.get("state")
            if old_state in PERSISTENT_FAILURES and state in TRANSIENT_FAILURES:
                # 凭据失效/额度耗尽后，偶发网络抖动不能把明确的凭据问题覆盖掉
                return None
            if (
                state == "ok"
                and old_state == "ok"
                and old.get("message") == message
                and old.get("fingerprint") == fp
            ):
                return None
        return {
            "state": state,
            "message": message,
            "hint": hint,
            "credential": credential,
            "provider": provider,
            "detail": sanitize_detail(detail),
            "fingerprint": fp,
            "checked_at": int(time.time()),
        }

    _update(service, mutate)


def record_ok(service: str, credential: str = "", provider: str = "", fp: str = "") -> None:
    record(
        service,
        "ok",
        message="服务正常",
        hint="",
        credential=credential,
        provider=provider,
        detail="",
        fp=fp,
    )


def record_error(service: str, exc: ProviderError, credential: str = "", provider: str = "", fp: str = "") -> None:
    record(
        service,
        exc.kind,
        message=exc.message,
        hint=exc.hint,
        credential=credential,
        provider=provider or exc.provider,
        detail=exc.detail,
        fp=fp,
    )


def snapshot(expected: dict[str, dict[str, Any]]) -> dict[str, dict[str, Any]]:
    """返回每个服务的当前状态。

    expected 形如:
      {"ai": {"configured": True, "fingerprint": "...", "provider": "云端 AI",
              "credential": "AI_API_KEY", "unconfigured_message": "..."}}
    """
    stored_services = (_read_store().get("services") or {})
    out: dict[str, dict[str, Any]] = {}
    for service in SERVICE_ORDER:
        info = expected.get(service) or {}
        provider = str(info.get("provider") or SERVICE_LABELS.get(service, service))
        credential = str(info.get("credential") or "")
        configured = bool(info.get("configured", True))
        fp = str(info.get("fingerprint") or "")

        if not configured:
            msg = str(info.get("unconfigured_message") or message_for(service, "unconfigured")[0])
            hint = str(info.get("unconfigured_hint") or message_for(service, "unconfigured")[1])
            out[service] = {
                "state": "unconfigured",
                "message": msg,
                "hint": hint,
                "credential": credential,
                "provider": provider,
                "detail": "",
                "checked_at": 0,
            }
            continue

        rec = stored_services.get(service)
        if not isinstance(rec, dict) or not rec.get("state"):
            msg, hint = message_for(service, "unknown")
            out[service] = {
                "state": "unknown",
                "message": msg,
                "hint": hint,
                "credential": credential,
                "provider": provider,
                "detail": "",
                "checked_at": 0,
            }
            continue

        state = str(rec.get("state") or "unknown")
        rec_fp = str(rec.get("fingerprint") or "")
        if rec_fp and fp and rec_fp != fp:
            out[service] = {
                "state": "unknown",
                "message": "密钥已更新，等待下次使用验证",
                "hint": "",
                "credential": credential,
                "provider": provider,
                "detail": "",
                "checked_at": 0,
            }
            continue

        out[service] = {
            "state": state,
            "message": str(rec.get("message") or message_for(service, state)[0]),
            "hint": str(rec.get("hint") or ""),
            "credential": str(rec.get("credential") or credential),
            "provider": str(rec.get("provider") or provider),
            "detail": "",
            "checked_at": int(rec.get("checked_at") or 0),
        }
    return out