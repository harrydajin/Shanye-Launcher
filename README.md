# Shanye Launcher

**山野桌面是一款面向 Android 车机的启动器。** 只装桌面就能整理应用、设置快捷入口和调整布局。加装灵动岛、语音、壁纸或车况桥，还能在其他应用上方查看转向提示、用一句话暂停音乐，让背景随昼夜变化，或查看车辆支持的油量与水温。日常桌面和本地语音无需账号，也无需部署服务器。

**[下载 0.7.44 五应用合集 · ZIP](https://github.com/harrydajin/Shanye-Launcher/releases/download/v0.7.44/Shanye-Launcher-0.7.44-Android.zip)** · [版本说明](https://github.com/harrydajin/Shanye-Launcher/releases/tag/v0.7.44) · [SHA-256](https://github.com/harrydajin/Shanye-Launcher/releases/download/v0.7.44/SHA256SUMS.txt)

![山野桌面车机实测，富士山夜景、灵动岛和底部快捷栏](docs/images/home-night.png)

*车机台架截图 · 1280 × 720。主屏使用内置富士山夜景，天气尚未授权。*

<details>
<summary>更多实机截图 · 灵动岛、语音和车况桥</summary>

#### 灵动岛展开后，可控制音乐、查看歌词和添加常用应用

![桌面上方展开的灵动岛概览](docs/images/island.png)

#### 山野语音待命时，说「你好小野」即可唤醒

![山野语音的待命状态和示例指令](docs/images/voice.png)

#### 车况桥预览模式

![车况桥的油量、水温、电压和更多车辆详情](docs/images/vehicle.png)

图中的读数来自应用内置的示例数据。连接车辆后，可用项目取决于适配器和车辆协议。

</details>

[选择安装包](#选择安装包) · [首次使用](#首次使用) · [常用操作](#常用操作) · [接入云端](#接入云端) · [常见问题](#常见问题) · [数据与隐私](#数据与隐私) · [从源码构建](#从源码构建)

## 选择安装包

先安装**山野桌面**。点击下方图标可单独下载 APK。已经安装 0.7.43 全套的用户，这次只需更新**桌面和壁纸**。

<table>
  <thead>
    <tr><th width="120">下载 APK</th><th align="left">系统要求与功能</th></tr>
  </thead>
  <tbody>
    <tr>
      <td align="center"><a href="https://github.com/harrydajin/Shanye-Launcher/releases/download/v0.7.44/Shanye-Launcher-0.7.44.apk"><img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="38" alt=""><br>山野桌面<br>0.7.44</a></td>
      <td><strong>Android 8.0+</strong><br>将山野设为主屏幕，整理应用分类，调整图标大小和桌面卡片。</td>
    </tr>
    <tr>
      <td align="center"><a href="https://github.com/harrydajin/Shanye-Launcher/releases/download/v0.7.44/Shanye-Island-1.2.60.apk"><img src="island/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="38" alt=""><br>山野灵动岛<br>1.2.60</a></td>
      <td><strong>Android 8.0+，需允许悬浮窗</strong><br>在其他应用上方查看转向、推荐车道和播放状态。可用信息取决于地图和播放器。</td>
    </tr>
    <tr>
      <td align="center"><a href="https://github.com/harrydajin/Shanye-Launcher/releases/download/v0.7.44/Shanye-Voice-1.0.71.apk"><img src="voice/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="38" alt=""><br>山野语音<br>1.0.71</a></td>
      <td><strong>Android 8.0+，32 位 ARM</strong><br>内置中文离线模型。唤醒后可以打开应用、控制音乐和切换幻灯片，也可接入在线服务。</td>
    </tr>
    <tr>
      <td align="center"><a href="https://github.com/harrydajin/Shanye-Launcher/releases/download/v0.7.44/Shanye-Wallpaper-0.2.82.apk"><img src="wallpaper/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="38" alt=""><br>山野壁纸<br>0.2.82</a></td>
      <td><strong>Android 10+，系统支持动态壁纸</strong><br>内置富士山，支持导入图片、视频及部分 .mpkg。可按时段安排幻灯片，用语音切换。</td>
    </tr>
    <tr>
      <td align="center"><a href="https://github.com/harrydajin/Shanye-Launcher/releases/download/v0.7.44/Shanye-OBDBridge-1.0.8.apk"><img src="obdbridge/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="38" alt=""><br>山野车况桥<br>1.0.8</a></td>
      <td><strong>Android 8.0+，可选</strong><br>通过蓝牙 LE 或经典蓝牙读取 ELM327，常用数据同步至桌面和灵动岛。可在手机断开适配器后，选择「蓝牙 LE」扫描设备。<a href="docs/车况桥.md">安装和连接指南</a></td>
    </tr>
  </tbody>
</table>

**语音需要支持 32 位 ARM 应用。** 可用 ADB 执行 `adb shell getprop ro.product.cpu.abilist` 检查是否包含 `armeabi-v7a`。山野壁纸需要系统动态壁纸和 OpenGL ES 3.0。山野自带渲染代码，导入支持的 .mpkg 文件无需另装其他壁纸应用。

<details>
<summary>升级、备份与校验</summary>

- 请停车后安装。首次使用时，先确认可以返回车机原有桌面。换机或换签名前，在「设置 → 关于桌面 → 配置 → 导出配置」保存桌面设置，把文件复制到其他设备。此备份只覆盖部分桌面偏好，不能恢复所有应用数据。
- 同一发布来源可直接覆盖升级。五个应用使用同一套签名，跨应用通信也会检查签名。自行编译的 APK 和 Release 包应分开使用。切换签名前先备份，并确认能切回原桌面。
- 旧版桌面工具页可能拒绝超过 128 MiB 的安装包。请先更新桌面，再安装约 191 MiB 的语音 APK。
- 将下载文件的 SHA-256 与同一版本的 `SHA256SUMS.txt` 对照。Windows 可运行 `Get-FileHash .\Shanye-Launcher-0.7.44-Android.zip -Algorithm SHA256`，Linux 可运行 `sha256sum Shanye-Launcher-0.7.44-Android.zip`。摘要不符时请重新下载。

</details>

## 首次使用

1. **先试桌面。** 如果下载的是合集，请先解压。安装并打开山野桌面。确认常用应用可以启动后，再到车机系统设置中将默认主屏幕设为山野桌面。基础功能不用 Root。长按结束后台应用需 Root 授权，只有系统确认停止后才会移除图标。部分车机固件会锁定默认桌面，应用分屏等增强功能也受系统能力限制。
2. **需要导航和媒体提示时，打开山野灵动岛。** 授予「显示在其他应用上层」权限，打开「启用灵动岛」。若希望读取播放器曲目或控制播放，按桌面提示给山野桌面授予通知使用权。先播放一首歌，观察顶部胶囊是否更新。
3. **需要语音时，打开山野语音。** 允许使用麦克风，预留约 600 MB 可用空间，等待内置模型准备完成。看到「待命就绪」后说「你好小野」，听到应答再说「打开设置」。首次使用无需另找模型包。
4. **需要动态背景时，打开山野壁纸。** 选一张本地壁纸，按系统提示设为动态壁纸。先确认返回桌面后背景已经变化，再添加幻灯片。

## 常用操作

### 整理应用与桌面

- 在应用页打开「分类显示」，每个分类都直接展示应用。用「编辑分类」新建或重命名分类。小屏上该入口可能只显示调节图标。
- 长按应用图标拖动，可在分类内排序，也可移到另一类。每个应用只属于一个分类。长按分类标题拖动可改变整组顺序。
- 应用页上方和「设置 → 桌面 → 布局」共用一条七档滑条。可选 44、50、**56**、60、66、72、80 dp，第三档下方的小圆点标记默认大小。图标变大时，桌面会按可用宽度减少列数。小屏车机建议从第三档试起，若应用名称显示不全，再缩小一档。
- 壁纸自带时钟时，可以在「设置 → 桌面 → 布局」关闭「此壁纸显示桌面时钟」。这项设置只影响当前山野动态壁纸。

### 用语音控制车机

| 唤醒后可以说 | 预期动作 |
| --- | --- |
| 「回到桌面」「打开设置」 | 返回首页或打开设置，可用于检查离线识别 |
| 「播放音乐」「打开音乐」 | 前者尝试恢复当前音源播放，后者打开播放器界面 |
| 「暂停音乐」「停止播放音乐」「下一首」 | 控制当前媒体会话，实际效果取决于播放器 |
| 「提高音量」「降低音量」「静音」 | 调节车机音量，部分原厂音频通道受固件控制 |
| 「换一张壁纸」「上一张壁纸」 | 在已开启的幻灯片中切换壁纸 |

本地模式使用离线唤醒、Sherpa 中文流式识别和 Vosk 备用模型。常用操作有预录提示，报时、音量等动态结果可在面板上查看。需要开放式问答或朗读动态内容时，可分别接入 AI 和语音合成。

**小野还在说话时**，可以再说一次「你好小野」打断。车机支持双声道回声消除时，还可在「山野语音 → 回声消除」开启「直接说话打断播报」。如果行车噪声频繁触发打断，关闭该选项即可。

### 设置幻灯片

山野壁纸提供富士山昼夜背景，支持 JPG、PNG、WebP 图片和 MP4 等系统可解码的视频。导入单个文件上限 512 MiB。使用这些功能无需安装其他引擎。

#### 在山野中播放 .mpkg

仅安装**山野壁纸 0.2.82** 即可使用本地壁纸。首次打开只有富士山昼夜场景，其他内容由你自行导入。

1. 点「导入 .mpkg / 图片 / 视频」，选择有权使用的本地文件。
2. 查看动态预览。支持调节的场景右上角会显示「场景效果」，可按需调整图层、动效和频谱。点「保存」后再设为当前壁纸。出现系统动态壁纸选择器时选择「山野壁纸」。
3. 确认白天和夜间的效果。如果场景没有日夜变化，可分别为日间、黄昏和夜间选择壁纸。音频响应需要系统录音权限。

如需在场景中显示歌曲，使用同签名的山野桌面 0.7.44，在「场景效果」中打开「正在播放信息」。该选项默认关闭。标题、艺人、播放位置和时长仅在本机传递，暂停或无法读取时自动隐藏。

山野会读取包内的图层、纹理和部分特效参数，支持常见二维场景和视频包。**并非所有 .mpkg 都能完整还原**，特别是依赖自定义脚本、特殊着色器、复杂粒子或三维模型的作品。详见[渲染能力、实测与限制](docs/壁纸渲染.md)。

在山野壁纸中开启「幻灯片」，长按壁纸拖入播放列表。支持原生日夜变化的壁纸放在「日夜通用」，其他壁纸可分别加入日间、黄昏和夜间列表。确保**当前时段至少有两张可用壁纸**。

- 在桌面顶栏轻点图片图标切到下一张，长按返回上一张。也可以在山野壁纸中直接点「上一张」或「下一张」。
- 手动或语音切换后重新计时，原来的播放间隔和日夜列表保留。随机播放时，返回上一张会优先选最近看过、当前仍可用的壁纸。

### 用语音选目的地

使用山野候选列表需要[配置地理查询服务](#接入云端)并登录，车机还需安装兼容的地图应用。以高德车机版为例，先唤醒小野，说「导航到市人民医院」。

1. **看地点。** 候选列表默认高亮第一项。点某一行或说「预选第二个」，先核对名称、地址和地图标点。
2. **看路线。** 说「第二个」会高亮目的地并开始 5 秒倒计时。说「等等」暂停，点或说「确认路线」提前核对。计时结束只进入核对页。
3. **确认出发。** 说「确认出发」或点同名按钮。说「重新选择」回列表，说「取消选点」关闭卡片。正在引导时说「取消导航」，留意结果提示。高德未回报时请在地图内核对，其他地图请在各自应用中结束。

桌面从 0.7.42 起支持两种预览方式。

- **通用预览**适用于无 Root 或其他地图版本。在核对页说或点「在线预览」，仅本次将近期系统定位和目的地经已配置的地理服务发给高德。卡片显示一条参考路线的示意图、驾车里程和用时。需要系统定位权限和更新后的地理服务。没有定位、旧服务或地图服务不可用时，可核对地址后直接「确认出发」。实际路线由当前地图规划。
- **高德原生预览**要求已验证的高德车机版 9.5.0.600013 和前台检测能力。可说「选择第一个路线」「这条路要多久」「换第二个目的地」。在地图中手动切换方案后，请在高德内确认。地图应用可能另有倒计时，请留意提示。

### 接入车辆数据

安装同一签名的桌面、车况桥和可选的灵动岛，打开「设置 → 工具 → 山野车况桥」。手机先断开 OBD 连接，再选「蓝牙 LE → 扫描设备 → 选中适配器 → 开始读取」。可用「预览车况」查看示例，示例不会同步至桌面。详见[车况桥安装、连接与排查](docs/车况桥.md)。

## 接入云端

**只想用天气？** 点天气卡片，或打开「设置 → 桌面 → 布局 → 天气联网」，同意后即可使用。没有可用定位时可手动选择常驻城市，也可单独开启 IP 城市定位。天气不需要山野账号或服务器。

**想使用 AI、动态语音播报或地点搜索？** 应用没有预设云端地址或公共账号。已有可用服务器和账号时，直接看[连接车机](#连接车机)。需要自己部署时，先[下载云端构建工具](https://github.com/harrydajin/Shanye-Launcher/releases/tag/v0.7.44)，再按需开通下表中的服务。

| 想增加的能力 | 服务器需要准备的内容 |
| --- | --- |
| 车机账号、壁纸库、更新与工具 | 无需第三方 Key。管理员负责发布资源与版本清单 |
| 在线听写 | 讯飞听写的 AppID、API Key 和 API Secret |
| AI 意图理解、连续对话 | DeepSeek API Key，或兼容 Chat Completions 的服务地址、模型名及密钥 |
| 地点搜索与候选列表 | 高德 **Web 服务** Key |
| 动态语音合成 | 百炼 API Key 及匹配的模型、地域和音色，或具有合成权限的讯飞凭据 |

<details>
<summary><strong>部署服务器</strong> · Windows 图形向导和 Linux 命令行任选一种</summary>

准备一台 Linux 服务器、指向它的域名、Python 3.10+、Docker Engine 和 Compose v2。确认公网能访问 TCP 80 和 443，且端口没有被其他站点占用。Windows 远程部署还需先验证 SSH 主机指纹，并能使用密钥或 SSH Agent 登录。

| 构建工具 1.2 | 使用方式 |
| --- | --- |
| [Windows x64 图形版](https://github.com/harrydajin/Shanye-Launcher/releases/download/v0.7.44/Shanoye-Cloud-1.2-Windows-x64.exe) | 在电脑上打开，填写域名和 SSH 目标，点「检查服务器并继续」 |
| [Linux 完整版](https://github.com/harrydajin/Shanye-Launcher/releases/download/v0.7.44/Shanoye-Cloud-1.2-Full.pyz) | 上传到服务器，在交互终端执行 `python3 Shanoye-Cloud-1.2-Full.pyz --local` |
| [Linux 轻量版](https://github.com/harrydajin/Shanye-Launcher/releases/download/v0.7.44/Shanoye-Cloud-1.2-Lite.pyz) | 执行 `python3 Shanoye-Cloud-1.2-Lite.pyz --local`，后续自行发布资源 |

已有部署如需「在线预览」，请使用 1.2 版工具更新地理服务，或按[手动升级说明](extras/server/README.md#通用驾车预览)更新配置。首次部署可以跳过暂时不用的服务。请先核对上游服务地址，并为付费接口设置用量提醒。部署后保存首个账号及初始密码，确认 HTTPS 检查通过。完整包中的初始资源可能早于当前版本，请核对服务器提供的 APK 版本。要更新资源，请参考[内容发布说明](extras/server/README.md#发布自己的内容)。

[部署与维护指南](extras/server/BUILDER.md) · [手动部署](extras/server/README.md) · [工具校验文件](https://github.com/harrydajin/Shanye-Launcher/releases/download/v0.7.44/SHA256SUMS.txt)

</details>

### 连接车机

1. 打开「设置 → 账号 → 自建服务配置」，展开「自建服务」。在「语音服务」填写服务器根地址，例如 `https://cloud.example.com`。请替换为自己的域名，末尾不要加 `/voice`、`/geo` 或 `/car`。
2. 点「将语音地址用于全部服务」，清空不需要的项目。启用的地址须使用相同的 HTTPS 主机和端口。**服务商密钥只填在部署向导或服务器上**，车机上的会话令牌栏可以留空。
3. 点「保存自建配置」，用管理员创建的账号登录，再点「测试连通性」。同签名的语音和壁纸会跟随桌面配置。需要 AI 时再试一句开放式问题，需要地点查询时实际搜索一次。连通性检查不会验证每个服务商的授权和余额。
4. 要恢复本地模式，先退出账号，再选「清除并仅本地使用」。天气有独立开关，需在「设置 → 桌面 → 布局」中单独关闭。

## 常见问题

| 遇到的情况 | 建议先检查 |
| --- | --- |
| 系统提示“应用未安装” | 对照系统版本和 CPU 架构，检查剩余空间及同包名旧版的签名。不要直接卸载当前唯一可用的桌面 |
| 语音一直未就绪 | 检查麦克风权限和可用空间，进入「山野语音 → 运行诊断 → 离线语音资源 → 恢复内置模型」。恢复后回到「语音首页」查看状态 |
| 能唤醒，但暂停音乐没反应 | 先在播放器里手动播放一首歌，检查山野桌面的通知使用权。若只有一个音源无法控制，检查该播放器是否提供媒体控制接口 |
| 打开灵动岛后立刻回到桌面 | 已启用时，应用入口会启动顶部胶囊并返回。若看不到胶囊，检查悬浮窗权限、总开关和系统后台限制 |
| 顶栏没有换图按钮 | 确认系统当前使用山野动态壁纸、幻灯片已开启、桌面和壁纸均已更新。单张模式下不会显示按钮 |
| 天气位置不准 | IP 定位可能指向网络出口所在城市。可搜索「省名 + 城市名」并核对候选地址，选择常驻城市 |
| 登录后仍无法使用某项服务 | 检查该项地址是否留空、服务商权限和配额是否可用。更新或资源请求返回 `404` 时，再检查服务端是否已发布对应清单与文件 |

反馈问题时请附上车机型号、Android 版本、屏幕分辨率、相关应用版本、复现步骤和预期结果。涉及导航或音乐时，请同时提供地图或播放器版本。分享前请遮住账号、位置、车牌和服务器信息，移除日志中的令牌和密钥。

## 数据与隐私

- **设备与语音**　离线唤醒和本地识别在车机上运行。使用在线听写、对话或播报时，相关音频、文本和必要的对话上下文可能经已配置的服务器转发给相应服务商。地理查询可能包含目的地、位置和用于粗略定位的 IP。请只连接信任的服务器，向管理员确认服务商、费用和数据保存方式。
- **天气**　天气联网默认关闭。开启后，车机直接向 [Open-Meteo](https://open-meteo.com/) 发送保留一位小数的经纬度，查询天气和空气质量。优先使用设备定位或一小时内的历史位置。显示上次天气时会标注缓存状态。缺少近期位置且另行开启 IP 定位时，才会向 [ipwho.is](https://ipwhois.io/documentation) 查询网络出口所在城市，服务方可见公网 IP。
- **选城**　选择常驻城市会关闭 IP 定位。设备定位恢复后仍优先使用设备位置。重新开启 IP 定位后，常驻城市在 IP 查询失败时生效。天气授权、常驻城市、大致位置与缓存保存在本机，不随布局导出。关闭天气联网会清除这些数据。
- **地名来源**　手动选城先查本地索引，未命中时才将搜索词发给 [Open-Meteo 城市搜索](https://open-meteo.com/en/docs/geocoding-api)。本地索引将 [GeoNames](https://www.geonames.org/) 中国地名数据（[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)）与[行政区划名称](https://github.com/modood/Administrative-divisions-of-China)匹配，规范了拼音并将坐标舍入到一位小数。
- **歌词与第三方应用**　登录并配置「内容资源」后，在线歌词可直接向网易云音乐和酷狗查询歌曲。不需要时可留空该项，这也会关闭对应的云端资源入口。地图、播放器和系统服务各自管理联网行为。

## 从源码构建

五个应用分别位于 [app](app/)、[island](island/)、[voice](voice/)、[wallpaper](wallpaper/) 和 [obdbridge](obdbridge/)。壁纸的独立渲染库位于 [scene-engine](scene-engine/)，可用[合成测试和场景取帧](docs/壁纸渲染.md#离屏回归测试)验证图层和特效。共用的数据模型与界面组件放在 [shared](shared/) 和 [shared-ui](shared-ui/)，服务端与部署工具在 [extras/server](extras/server/)。

使用 JDK 17 和仓库内的 Gradle Wrapper。安装 Android SDK 34、Build Tools 34.0.0，构建语音时还需 NDK 26.1.10909125 和 CMake 3.22.1。配置 `ANDROID_HOME` 或在本机 `local.properties` 中指定 SDK 路径。首次构建需要联网获取依赖。

在仓库根目录执行以下命令即可单独编译桌面，无需预先准备语音模型。Windows PowerShell 请将 `./gradlew` 换成 `.\gradlew.bat`。

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

<details>
<summary><strong>构建五个应用、准备模型与签名发布</strong></summary>

准备 Python 3.10 或更高版本，把本页提供的 `Shanye-Voice-1.0.71.apk` 放在仓库外。以下示例假设 APK 位于仓库的上一级目录。脚本只提取两份固定模型，逐个校验大小和 SHA-256，无需安装或运行 APK。模型文件不纳入 Git。

```sh
python3 scripts/prepare_voice_models.py ../Shanye-Voice-1.0.71.apk
./gradlew :app:testDebugUnitTest :island:testDebugUnitTest :voice:testDebugUnitTest :wallpaper:testDebugUnitTest :obdbridge:testDebugUnitTest assembleDebug
```

Windows 安装了 Python 启动器时可将 `python3` 换为 `py -3`。调试包位于各模块的 `build/outputs/apk/debug/`。

正式发行时，用自己的密钥签名五个模块并离线备份密钥。将[配置模板](keystore.properties.example)复制到仓库外，填写签名参数，用环境变量 `CARCC_SIGNING_PROPERTIES` 指向该文件。不要把密码写进命令历史或使用调试签名分发。

```sh
./gradlew assembleRelease
python3 scripts/check_public.py app/build/outputs/apk/release/app-release.apk island/build/outputs/apk/release/island-release.apk voice/build/outputs/apk/release/voice-release.apk wallpaper/build/outputs/apk/release/wallpaper-release.apk obdbridge/build/outputs/apk/release/obdbridge-release.apk
```

检查脚本扫描 Git 已跟踪内容和指定的 APK，新文件请先纳入暂存区。发布前还需人工核对来源、配置变化、项目许可及第三方组件与素材的再分发授权。

</details>

[主题包格式](docs/主题包格式.md) · [接口与数据协议](docs/protocol/README.md) · [安全说明](SECURITY.md) · [第三方清单](THIRD_PARTY_NOTICES.md)

## 许可与素材

山野项目的自有源代码采用 [Apache License 2.0](LICENSE)。应用名称、标志、预录语音、壁纸和主题插图不在此授权范围内。第三方库、模型及其他素材按其各自条款提供，详见 [NOTICE](NOTICE) 和[第三方声明](THIRD_PARTY_NOTICES.md)。
