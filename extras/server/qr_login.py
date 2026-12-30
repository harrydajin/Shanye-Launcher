#!/usr/bin/env python3
"""扫码登录（车机二维码 + 手机确认码 + 账号密码）公共辅助。

流程：
1. 车机 POST /auth/qr/start 获取会话、二维码 PNG、6 位确认码；
2. 手机扫描二维码打开确认页，输入车机上的确认码，再输入 CarCloud 账号和密码；
3. 校验通过后服务端批准本次扫码，车机轮询 /auth/qr/status 获得一次性设备会话令牌。

本模块只放无状态的辅助函数，不直接读写数据库；会话状态由 TokenStore 或 mock 持有。
不开放注册账号，确认页只允许已有账号登录。
"""
import base64
import html
import io
import secrets

QR_TTL_SECONDS = 180
QR_MAX_ATTEMPTS = 5
QR_POLL_INTERVAL_MS = 2000


def new_confirm_code() -> str:
    return "%06d" % secrets.randbelow(1_000_000)


def qr_png_base64(content: str) -> str:
    """把二维码登录链接渲染成 PNG 并返回 base64 文本。"""
    try:
        import qrcode
    except Exception as exc:  # pragma: no cover - 依赖缺失时由上层返回服务不可用
        raise RuntimeError("qrcode dependency unavailable") from exc
    qr = qrcode.QRCode(
        version=None,
        error_correction=qrcode.constants.ERROR_CORRECT_M,
        box_size=8,
        border=3,
    )
    qr.add_data(content)
    qr.make(fit=True)
    img = qr.make_image(fill_color="black", back_color="white")
    buf = io.BytesIO()
    img.save(buf, format="PNG")
    return base64.b64encode(buf.getvalue()).decode("ascii")


def _page(title: str, body: str, status_hint: str = "") -> str:
    return """<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
<meta name="referrer" content="no-referrer">
<title>%s</title>
<style>
:root { color-scheme: light; }
body { margin: 0; padding: 28px 18px 48px; background: #f4f6f8; color: #17212b;
  font: 16px/1.6 -apple-system, BlinkMacSystemFont, "PingFang SC", "Microsoft YaHei", sans-serif; }
.card { max-width: 460px; margin: 0 auto; background: #fff; border-radius: 18px;
  padding: 24px 20px 22px; box-shadow: 0 10px 34px rgba(23, 33, 43, .10); }
h1 { margin: 0 0 6px; font-size: 22px; }
.sub { margin: 0 0 18px; color: #697586; font-size: 14px; }
.device { background: #f5f7fa; border-radius: 12px; padding: 12px 14px; margin: 0 0 18px; }
.device b { color: #17212b; }
label { display: block; font-size: 14px; color: #46505c; margin: 14px 0 6px; }
input[type=text], input[type=password] { width: 100%%; box-sizing: border-box; border: 1px solid #d7dde5;
  border-radius: 12px; padding: 13px 14px; font-size: 18px; outline: none; background: #fff; }
input[type=text] { letter-spacing: 1px; font-weight: 600; }
input[type=password] { font-size: 16px; letter-spacing: 0; }
input:focus { border-color: #2f7df6; box-shadow: 0 0 0 3px rgba(47, 125, 246, .14); }
button { width: 100%%; margin-top: 20px; padding: 14px; border: 0; border-radius: 12px;
  background: #1677ff; color: #fff; font-size: 17px; font-weight: 600; }
button:active { opacity: .86; }
.error { margin: 12px 0 0; padding: 10px 12px; border-radius: 10px; background: #fff1f0; color: #b42318; font-size: 14px; }
.ok { margin: 12px 0 0; padding: 12px; border-radius: 10px; background: #ecfdf3; color: #067647; font-size: 15px; }
.note { margin: 18px 0 0; color: #8a94a3; font-size: 13px; }
%s
</style>
</head>
<body>
<main class="card">
<h1>账号登录确认</h1>
%s
</main>
</body>
</html>""" % (html.escape(title), status_hint, body)


def render_confirm_page(
    state: str,
    *,
    session: dict = None,
    error: str = "",
    username: str = "",
) -> str:
    """渲染手机确认页。state: pending / approved / consumed / expired / locked / invalid。"""
    session = session or {}
    error_html = '<p class="error">%s</p>' % html.escape(error) if error else ""
    if state in ("approved", "consumed"):
        body = (
            '<p class="sub">车机端将自动完成登录，请回到车机查看。</p>'
            '<p class="ok">已确认登录，请回到车机查看。</p>'
        )
        return _page("已确认登录", body)
    if state in ("expired", "locked"):
        body = (
            '<p class="sub">二维码或确认码已失效。</p>'
            '<p class="error">登录请求已过期，请在车机上刷新二维码后重新扫码。</p>'
        )
        return _page("二维码已过期", body)
    if state == "invalid":
        body = (
            '<p class="sub">无法识别本次登录请求。</p>'
            '<p class="error">登录二维码无效，请在车机上重新获取二维码。</p>'
        )
        return _page("二维码无效", body)

    device = html.escape(str(session.get("device_name") or "未知设备"))
    platform = html.escape(str(session.get("platform") or "Android"))
    username_value = html.escape(username or "", quote=True)
    body = (
        '<p class="sub">请用手机微信扫车机二维码后，核对设备并输入车机上显示的 6 位确认码。</p>'
        '<div class="device">设备：<b>%s</b><br>平台：%s</div>'
        '<form method="post" action="">'
        '<label for="username">CarCloud 账号</label>'
        '<input id="username" name="username" type="text" autocomplete="username"'
        ' autocapitalize="none" spellcheck="false" maxlength="32"'
        ' value="%s" placeholder="输入账号" required>'
        '<label for="password">登录密码</label>'
        '<input id="password" name="password" type="password" autocomplete="current-password"'
        ' maxlength="128" placeholder="输入密码" required>'
        '<label for="confirm_code">车机确认码</label>'
        '<input id="confirm_code" name="confirm_code" type="text" inputmode="numeric"'
        ' pattern="[0-9]{6}" maxlength="6" autocomplete="one-time-code"'
        ' placeholder="输入 6 位数字" required>'
        '<button type="submit">确认登录</button>'
        '</form>'
        '%s'
        '<p class="note">确认后，车机将获得该账号的一次登录会话；如非本人操作，请勿确认。暂不开放注册账号。</p>'
    ) % (device, platform, username_value, error_html)
    return _page("账号登录确认", body)