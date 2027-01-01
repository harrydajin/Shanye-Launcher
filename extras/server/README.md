# Shanye Launcher 云端服务

服务端按需启用。桌面可独立在本地运行。参考部署需要已安装 Docker Compose 的 Linux 主机、自己控制的域名及到主机的 DNS 解析。只向外开放网关的 TCP 80 和 443。车机需能验证证书且系统时间正确。

## 推荐使用构建工具

首次搭建可[下载山野云端构建工具 1.6](https://github.com/harrydajin/Shanye-Launcher/releases/tag/v0.7.56)，按[中文使用指南](BUILDER.md)操作。图形版可在部署时设置首个账号，首页「管理车机账号」支持新增、重置密码、撤销会话及停用或恢复。Linux 本地终端运行 `python3 cloud_builder.py --local`。

## 车机登录策略

使用 1.3 及以上的向导，在「确认部署」页勾选或取消「要求登录认证」。首次部署默认勾选，更新时读取原配置。手动部署在 `carcloud.env` 设置 `CARCLOUD_REQUIRE_TOKEN=1` 或 `0`，再运行 `docker compose up -d --build`。只有明确填 `0` 才会免登录。

免登录对语音听写、AI、合成、地理和资源生效。能够连到服务器的设备可使用这些接口，匿名请求没有账号日额度限制。请仅在有访问限制的网络中启用。已有账号继续保留，显式提交的无效凭据会被拒绝。开启认证后，车机需要使用账号或有效的设备令牌。

## 手动启动

在源码的 `extras/server` 目录内操作。首次部署执行以下命令，已有配置时请保留原文件。

```sh
umask 077
mkdir -p data release
cp -n .env.example .env
cp -n carcloud.env.example carcloud.env
chmod 600 .env carcloud.env
```

在 `.env` 里填写 `CARCLOUD_DOMAIN`，只写域名，例如 `cloud.example.com`，不要带协议或路径。按需填写高德 Web 服务的 `AMAP_KEY`。在 `carcloud.env` 中选择需要的上游能力，空白配置不提供相应服务。

| 能力 | 配置 | 说明 |
| --- | --- | --- |
| 账号与发布 | 只需域名 | 账号和会话保存在 `data/tokens.db`。静态文件由管理员上传到 `release/` |
| 语音听写 | `XF_APPID`、`XF_APIKEY`、`XF_APISECRET` | 需要开通对应听写服务，客户端经 `/asr` 连接 |
| AI 对话及指令 | `AI_API_URL`、`AI_API_KEY`、`AI_MODEL` | 填写兼容 Chat Completions 的完整 HTTPS 接口 URL，由服务器转发 |
| 讯飞合成 | `TTS_PROVIDER=xfyun` 和讯飞三项凭据 | 需具有合成权限，可指定 `TTS_VOICE` |
| 百炼合成 | `TTS_PROVIDER=bailian`、`TTS_API_KEY`、`TTS_VOICE`、`TTS_MODEL`、`TTS_REGION` | 音色、模型和区域必须与自己账户的授权相符。自定义音色需自行创建 |
| 其他合成 | `TTS_PROVIDER=openai` 或 `azure` | 按 `tts_providers.py` 填写 API Key、区域、模型、音色或 HTTPS 根地址 |

无需把上游密钥交给车机。先只配置域名和账号也可以验证登录。按需设置 `TOKEN_AI_DAILY_LIMIT`、`TOKEN_ASR_DAILY_LIMIT` 和 `TOKEN_TTS_DAILY_LIMIT` 并核对账号配额。修改环境变量后重新执行 `up -d --build`。

```sh
docker compose config --quiet
docker compose up -d --build
docker compose ps
docker compose exec relay python token_admin.py issue --username driver --name 车主
```

最后一条命令在终端交互设置密码。默认没有公共账号，也没有开放注册。请为每位使用者单独建号。Caddy 为配置的域名申请并续期证书，保留 Caddy 数据卷。`relay` 和 `geo` 仅监听容器网络，不要为它们添加宿主机端口映射。

## 验收和连接

把示例域名换成实际域名。不要用 `-k` 忽略证书错误。以下三次匿名访问都应得到 `401`，无论资源是否存在。

```sh
for path in /auth/verify /geo /car/version.json
do
  curl -sS -o /dev/null -w '%{http_code}\n' "https://cloud.example.com$path"
done
```

在桌面「设置 → 云端服务」填写域名，点「连接云端」。要求认证时使用管理员创建的账号或手机扫码登录。分路径部署在「高级设置」中填写。连接成功后可测试连通性，供应商的授权和余额需要另行核对。

若出现 `502`，查看 `docker compose logs --tail 60 relay geo caddy`，核对域名、证书、容器状态和持久化目录权限。请先脱敏再分享日志。只有网关可对外服务，手动修改代理时必须保留 `/geo` 和 `/car/*` 的前置鉴权、`/asr` 的 WebSocket 升级和设备令牌请求头。

## 发布自己的内容

`release/` 映射为网站的 `/car/`。只放要提供给已登录设备的文件。不要放密钥、备份或指向其他目录的符号链接。空目录下登录后查询资源得到 `404` 是正常现象。

| 服务器相对路径 | 用途 |
| --- | --- |
| `release/version.json`、`release/channels/<channel>/version.json` | 桌面稳定版与其他通道清单 |
| `release/tools/<id>.json` | 配套应用清单，包括车况桥的 obdbridge.json |
| `release/wallpapers/catalog.json` | 云壁纸目录 |
| `release/models/<模型文件名>.zip` | 与客户端固定字节数和 SHA-256 匹配的听写模型 |

清单见[协议与 Schema](../../docs/protocol/README.md)。下载文件与清单使用同一 HTTPS 来源。应用升级须保持包名和签名一致，并核对版本、文件长度及 SHA-256。只发布有权再分发的素材和模型。

## 维护

```sh
docker compose exec relay python token_admin.py list
docker compose exec relay python token_admin.py revoke-sessions --id ACCOUNT_ID
docker compose exec relay python token_admin.py revoke --id ACCOUNT_ID --reason lost
```

撤销会话或停用账号时用列表中的真实账号 ID 替换 `ACCOUNT_ID`。使用 SQLite 的一致性备份方式或停止写入后备份 `data/`，凭据和证书单独加密备份。账号库缺失或为空时，不会退回匿名访问。

开发环境可在当前目录用 Python 3.12 执行 `python -m pip install -r requirements.txt` 和 `python -m unittest discover -s tests -v`。测试只在本机使用模拟数据，`mock_server.py` 不应部署到公网。

### 通用驾车预览

桌面 0.7.42 增加只读的 POST /geo，保留旧版地点查询 GET /geo。更新同版本的 geo.py，重新构建并重启地理服务。网关应保持 HTTPS 和原有账号鉴权，转发 JSON 请求体，勿记录请求体。已部署的旧版服务需要单独升级。

桌面 0.7.54 的连通性检查会使用 `GET /geo?probe=1`。新版地理服务在原有鉴权后返回布尔字段 `configured`，只检查是否填写高德 Web 服务 Key，不返回密钥、不消耗搜索额度。旧版缺少该字段时桌面会提示尚未核实。更新地理服务后，仍建议用一个公开地点验证上游接口和配额。

沿用服务器上的 AMAP_KEY。请确认此 Web 服务 Key 可使用[坐标转换](https://lbs.amap.com/api/webservice/guide/api/convert)和[驾车路径规划 2.0](https://lbs.amap.com/api/webservice/guide/api/newroute)，并核对额度。一次在线预览会转换一次 Android 定位起点，再查询一次驾车路线。终点使用搜索结果中的高德坐标。客户端只接收距离、时长和最多 160 个示意点。接口不启动导航，不提供可直接交给地图的路线编号。普通选点和确认出发不依赖此新增接口。

单机运行默认通过本机 relay 的 /auth/verify 校验预览请求。Compose 在内网通过 Caddy 的 forward_auth 验证账号，仅在这种部署方式下设置 GEO_AUTH_AT_GATEWAY=1，禁止直接发布地理服务端口。原有安装升级时请一起更新 Compose 配置和服务代码。
