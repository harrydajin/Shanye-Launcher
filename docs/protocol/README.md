# 服务端公开协议（v1）

本目录定义客户端与服务端之间的 HTTP / WebSocket / 静态发布清单契约。所有 JSON 均为 UTF-8；客户端不依赖特定服务端实现，只要满足以下协议即可替换为自己的服务。

## 通用约定

- 除登录及扫码建会话等引导接口外，语音、资源、地理查询与会话验证需要 `X-CarCloud-Token: <token>`。
- 错误响应为 JSON：`{"error":"invalid request|unauthorized|rate limited|quota exceeded|..."}`；
- 语音 HTTP 鉴权失败返回 `401`，限额/频控返回 `429`（`rate limited` 或 `quota exceeded`），上游不可用返回 `503`；
- `/asr` WebSocket 鉴权失败以关闭码 `1008` 断开，频控/限额以 `1013` 断开；
- 服务端账号使用唯一用户名与加盐密码摘要；登录后签发设备会话令牌 `cct_<session_id>_<secret>`，参考服务端只保存其 SHA-256 摘要，支持按账号的每分钟/每日限额、退出会话、撤销与停用。

## 端点与 Schema

| 路径 | 方法 | 请求/响应 | Schema |
| --- | --- | --- | --- |
| `/voice/ping` | POST | 连通性与登录会话校验，不消耗 AI/TTS 额度 | `voice-ping.v1.schema.json` |
| `/auth/login` | POST `{"username":"...","password":"...","device_name":"...","platform":"android"}` | 校验账号密码，返回 `token` 与 `account`；失败 401 并带 `reason` | — |
| `/auth/logout` | POST | 携带 `X-CarCloud-Token`，撤销当前设备会话（幂等） | — |
| `/voice/understand` | POST `{"text":"..."}` | 返回 `status/reply/actions` 动作协议 | `voice-understand.request.v1.schema.json`、`voice-understand.response.v1.schema.json` |
| `/voice/tts` | POST `{"text":"..."}` | 返回 `audio/mpeg` 二进制，文本 ≤120 字 | `voice-tts.request.v1.schema.json` |
| `/asr` | WebSocket | 16k/16bit/单声道 PCM，40ms 帧；结束发文本 `END`；返回 JSON 文本帧 | `asr-message.v1.schema.json` |
| `/auth/verify` | GET/POST | 登录会话校验（反向代理 `forward_auth` 使用），200 放行 / 401 拒绝 | — |
| `/auth/qr/start` | POST `{"device_name":"...","platform":"android"}` | 创建扫码登录会话，返回 `session_id/poll_secret/confirm_code/qr_url/qr_png_base64/expires_in/poll_interval_ms` | — |
| `/auth/qr/status?session_id=...` | GET | 请求头 `X-CarCloud-QR-Poll`；返回 `pending` / `approved`（含 `token` 与 `account`）/ `expired` | — |
| `/auth/qr/<scan_token>` | GET / POST | 手机确认页；POST 提交 `username`、`password` 与 `confirm_code` | — |
| `/geo?q=&n=&lat=&lon=` | GET | 关键词→坐标/候选列表 | `geo-response.v1.schema.json` |
| `/car/version.json` | GET | 桌面更新清单（stable 通道） | `release-manifest.v1.schema.json` |
| `/car/channels/<channel>/version.json` | GET | 其他更新通道清单 | `release-manifest.v1.schema.json` |
| `/car/tools/<id>.json` | GET | 工具清单 | `tool-manifest.v1.schema.json` |
| `/car/wallpapers/catalog.json` | GET | 云壁纸库清单 | `wallpaper-catalog.v1.schema.json` |

此外桌面向同签名生态共享的 ContentProvider `/config` 响应遵循 `service-config.v1.schema.json`（非 HTTP，不对外暴露）。

客户端初始无云端地址。先在桌面填写相同 HTTPS 来源的服务地址，再登录服务器账号或填写设备令牌。参考服务端即使账号库为空也拒绝匿名访问。

## 语音端点补充说明

`POST /voice/ping` 成功响应示例（多用户模式可能附带 `token` 与 `usage` 字段）

```json
{"ok": true, "auth_required": true}
```

`/voice/understand` 动作白名单与 `extras/server/ai_intent_protocol.schema.json` 保持一致：最多 3 个有序动作，客户端与服务端都需校验。

下载类资源（APK、壁纸包、离线模型）均须在清单中提供 `size` 与 64 位十六进制 `sha256`；客户端下载后会强制核对大小、摘要、包名、版本与签名证书，缺失摘要会被拒绝。

## Mock 服务端

`extras/server/mock_server.py` 提供零第三方云依赖的本地 mock，可直接用于联调或契约回归：

```bash
cd extras/server
python3 mock_server.py --http-port 8890 --ws-port 8891 --username mock --password mock-password
```

Mock 只用于回环地址上的自动化测试，返回的 APK 是占位字节。正式客户端仅接受 HTTPS，车机联调请按[部署指南](../../extras/server/README.md)启用可信证书和账号鉴权。

## 契约测试

```bash
cd extras/server
python3 -m unittest discover -s tests -v
```

测试包含：账号密码校验、设备会话登录/退出/撤销/过期、限额、用户名密码编辑与列表脱敏、旧令牌迁移、扫码流程、relay HTTP 鉴权与配额、mock 所有端点的 Schema 校验及 `/asr` WebSocket 帧校验。请先安装 `extras/server/requirements.txt` 中的依赖。