# 山野云端构建工具

适用于第一次自建和后续更新。工具在自己的 Linux 主机上创建一套独立的山野服务。所有服务共用一个 HTTPS 域名，不需要改车机 APK，也没有公共账号或共享额度。

## 准备一台主机

- Linux、Python 3.10 或以上、Docker Engine 和 Compose v2。登录用户需要能直接执行 `docker info` 与 `docker compose version`。向导不会改动防火墙、安装系统组件或停掉其他网站。
- 将域名解析到该主机。确认 DNS 里所有 A 和 AAAA 记录都指向能接收请求的地址。向公网开放 TCP 80、443，避免已有网站占用这两个端口。首次构建需能访问 Docker 镜像仓库和 Python 包索引。
- Windows 图形版通过系统 OpenSSH 登录。请先在终端用 `ssh 用户名@主机名` 核对服务器指纹，并确认能通过密钥、SSH Agent 或已有 SSH 配置无交互登录。遇到指纹变化请先找管理员核实原因。SSH 目标和 HTTPS 域名可以不同，务必确认域名指向的就是所选服务器。
- 如果只有密码登录权限，可以把 `.pyz` 文件上传到自己的服务器，登录后直接运行终端版。仅运行来自可信来源的程序。

## 选一种方式开始

**Windows**　打开「Shanoye-Cloud-1.4-Windows-x64.exe」。已安装 Python 和 Tk 的电脑也可以用 `python Shanoye-Cloud-1.4-Full.pyz --gui`。填写云端域名，例如 `cloud.example.com`。SSH 使用默认配置时其他项目可以留空。点击「检查服务器并继续」，此时只发送环境检查程序和域名。

**Linux**　将一个构建包上传到服务器，在 SSH 交互终端中运行。密钥输入时不回显。

```sh
python3 Shanoye-Cloud-1.4-Full.pyz --local
```

如果手头只有源码，可在 `extras/server` 下运行 `python3 cloud_builder.py --local`，效果与轻量版相同。安装包、听写模型及壁纸都可以后续自行发布。

## 填写要使用的能力

| 想要的功能 | 填什么 | 默认设置 |
| --- | --- | --- |
| 车机账号、资源托管 | 不填任何 Key 也可以 | 自动建库。要求登录时可指定首个车机账号，默认 driver |
| 语音听写 | 讯飞 AppID、API Key、API Secret 三项 | 开通对应的语音听写服务 |
| AI 意图、连续对话 | DeepSeek API Key | `deepseek-flash`，关闭思考模式。可改用其他兼容 Chat Completions 的完整 HTTPS 地址和模型 |
| 语音导航找地点 | 高德 Web 服务 Key | 关键词、位置和候选地点查询，车机本地仍需相应地图应用 |
| 动态语音播报 | 百炼 API Key | 北京地域 `qwen-audio-3.1-tts-flash` 与 `longanhuan_v3.1`。没有百炼 Key 时优先复用已填写的讯飞凭据，需有合成权限 |

在「模型与音色」可设置自己的模型、地域、工作空间地址及音色 ID。百炼专属空间地址示例为 `https://{WorkspaceId}.cn-beijing.maas.aliyuncs.com/api/v1`。复刻音色只能使用自己有权调用的 ID，并且模型、地域和账号要匹配。Qwen3-TTS 需选择相应的非实时模型及音色。车机 APK 里的固定提示音不会被自动重录。更换上游地址或地域时必须重新填写对应密钥，以免将原密钥发到新地址。

首次可跳过任何服务。更新时留空表示保留上次配置，填新值表示替换。请分别在供应商控制台设置权限、调用预算和超额告警。默认账号日限额为 AI 100 次，语音合成 200 次，听写 300 次。

## 确认和连接

1. 在「确认部署」页选择「要求登录认证」。首次默认开启，更新时保留当前设置。公网部署建议保持开启。若取消勾选，能访问地址的设备可直接使用已启用的 AI、听写、合成、地理和下载服务，匿名请求不受账号日额度限制。请仅在限制访问的网络内使用。核对目标和上游地址再部署，整个过程保持 SSH 连接。
2. 开启认证后，填写首个车机账号和两次密码。账号可用 2 至 32 位英文、数字及 `_.@-`，密码可用 6 至 128 个字符。留空时会生成密码，只展示一次。关闭认证时不创建账号，已有账号仍保留。更新部署不会覆盖原密码。
3. 等待 HTTPS 检查通过。也可用 `python3 cloud_builder.py --check cloud.example.com` 验证登录模式，免登录模式追加 `--expect-anonymous`。
4. 在车机「设置 → 云端服务」输入域名，点「连接云端」。不必填写协议和接口路径。服务器要求认证时，用上一步的车机账号登录，或选择扫码，在手机上核对域名、填写账号和车机确认码。免登录时可以直接使用。服务商 Key 只填在向导或服务器里。
5. 点「测试连通性」检查配置。再用实际指令验证听写、问答、播报和地点搜索。连通性检查无法验证供应商余额。轻量版没有应用清单，需要桌面从 GitHub 更新时，在「修改 → 高级设置」中清空更新地址并保存。

## 添加用户和收回授权

Windows 向导首页输入域名与 SSH 连接信息，点「管理车机账号」。也可以从部署结果页进入。无需重启服务，管理操作仅通过 SSH 执行。

- **添加车机**。点「新增账号」前填写新账号和两次密码。把账号只交给该用户，无需提供 SSH 身份或 API 密钥。
- **忘记密码**。选中账号，输入两次新密码，点「重置密码」。旧会话立即失效，需重新登录。
- **设备不再使用**。选中账号，点「退出设备」撤销该账号全部会话。若设备记住密码，还需重置密码或停用账号才能阻止再次登录。恢复账号不会恢复旧会话。
- **免登录服务**。停用账号不能拦截匿名访问。要限制访问，请开启认证或收紧服务器网络访问范围。

## 更新与日常管理

重复运行同一向导、使用同一 Linux 用户和域名可以更新服务。向导使用 `~/.shanoye-cloud`，数据在 `data/`，静态发布目录在 `release/`。不接管其他方式创建的服务。构建失败时不切换运行中的服务，更新后启动检查失败时尝试重新启动上一版。保留最近两版的服务器配置。操作前请备份数据库和发布目录，密钥备份需加密保存。

```sh
~/.shanoye-cloud/manage ps
~/.shanoye-cloud/manage logs --tail 60 relay geo caddy
~/.shanoye-cloud/manage exec relay python token_admin.py list
~/.shanoye-cloud/manage exec relay python token_admin.py issue --username second
```

如果首次连接中断、没有收到密码，可在图形向导中重置密码，也可用最后一条命令另建账号，通过 `token_admin.py list` 确认旧账号 ID，再用 `token_admin.py revoke --id 旧账号ID` 撤销。谨慎脱敏日志，切勿公开服务器配置目录。

**完整包**会初始化同一套签名的五个应用的更新清单和空壁纸目录，不覆盖已有清单。后续构建不会自动替你升级这些资源。**轻量版**只建立空资源目录。完整包中的语音 APK 已自带两套听写模型。两个工具均不含个人云资源库、供应商账号或私人音色。如需提供独立模型下载，模型 ZIP 需要和语音客户端内置的长度与 SHA-256 匹配，放在 `release/models/`。自建服务与原版功能范围的差异还取决于车机固件、第三方权限和用户自行发布的内容。

## 从源码打包

在 `extras/server` 执行以下命令。第二条命令需要仓库内五个模块已有经过审核的正式签名构建产物。请使用新的输出文件名。只将打包好的公开内容交给使用者，不要打包运行中的服务器目录。

```sh
python3 cloud_builder.py --package builder.pyz
python3 cloud_builder.py --package full.pyz --include-apks
python3 cloud_builder.py --check cloud.example.com
```

Windows 可使用 PyInstaller 生成独立程序。将要嵌入的那一份向导命名为 `builder.pyz`，再在源码目录执行 `python -m PyInstaller --onefile --noconsole --add-data "builder.pyz;." --hidden-import cloud_ui --hidden-import cloud_builder cloud_builder.py`。请在发布前验证程序与内部资源包，另行核对素材与组件授权。
