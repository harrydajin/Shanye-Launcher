# Shanye Launcher · 山野桌面

**[山野桌面官网 · 实机预览与下载](https://harrydajin.github.io/Shanye-Launcher/)**　·　[CNB 国内下载](https://cnb.cool/shanye-launcher/Shanye-Launcher/-/blob/main/docs/download.md)　·　[图文更新日志](https://harrydajin.github.io/Shanye-Launcher/updates.html)　·　[使用指南](docs/使用指南.md)

适用于 **Android 8.0 及以上的车机**。整理应用、调整布局、设置快捷入口无需 Root、账号或服务器。强制结束后台应用、系统小部件和高德原生多路线预览等需要 Root，应用容器以车机检测结果为准。详见[权限与兼容性](docs/车机兼容性.md)。

**[下载桌面 APK · 12.6 MiB](https://github.com/harrydajin/Shanye-Launcher/releases/download/v0.7.63/Shanye-Launcher-0.7.63.apk)**　·　**[下载五应用合集 ZIP · 207 MiB](https://github.com/harrydajin/Shanye-Launcher/releases/download/v0.7.63/Shanye-Launcher-0.7.63-Android.zip)**　·　[版本说明](https://github.com/harrydajin/Shanye-Launcher/releases/tag/v0.7.63)

**腾讯 CNB 直链**　[桌面 APK](https://cnb.cool/shanye-launcher/Shanye-Launcher/-/releases/download/v0.7.63/Shanye-Launcher-0.7.63.apk)　·　[五应用合集 ZIP](https://cnb.cool/shanye-launcher/Shanye-Launcher/-/releases/download/v0.7.63/Shanye-Launcher-0.7.63-Android.zip)　·　[全部安装包](https://cnb.cool/shanye-launcher/Shanye-Launcher/-/releases)

![山野桌面车机实测，富士山夜景、灵动岛和底部快捷栏](docs/images/home-night.png)

*台架实测截图，1280 × 720，图中为富士山夜景。山野壁纸 0.2.95 首次启用时默认显示「山野 · 栖湖」。*

不确定车机能用哪些功能？先查看[安卓版本、硬件和权限对照表](docs/车机兼容性.md)。

## 怎么安装

1. **先下载桌面。** 只想试用就选上面的 APK。车机不方便联网，建议在电脑上下载合集，解压后将需要的 APK 复制到 U 盘。GitHub 的 Source code 压缩包不能直接安装。
2. **停车后安装。** 在车机文件管理器里打开 `Shanye-Launcher-0.7.63.apk`。系统拦截时，按提示允许该文件管理器安装应用。安装后可收回这项权限。
3. **先试用，再设为默认。** 打开山野桌面，确认常用应用能启动、也能切回原厂桌面。再到车机系统设置的「默认应用 → 主屏幕」选择山野桌面。部分车机不允许更换默认桌面。
4. **按需加装工具。** 在山野桌面的「设置 → 工具」点「安装」，或直接打开合集内对应的 APK。首次使用时按提示授权。

## 还可以装什么

| 想用的功能 | 单独下载 | 首次使用 |
| --- | --- | --- |
| 导航提示、歌词和音乐控制 | [山野灵动岛](https://github.com/harrydajin/Shanye-Launcher/releases/download/v0.7.63/Shanye-Island-1.2.64.apk) | 允许显示在其他应用上层。读取曲目时给桌面开启通知使用权 |
| 离线语音控制 | [山野语音 · 通用包](https://github.com/harrydajin/Shanye-Launcher/releases/download/v0.7.63/Shanye-Voice-1.0.83-universal.apk) | 预留约 600 MB 空间，允许麦克风。待命后说「你好小野」 |
| 动态背景、视频和幻灯片 | [山野壁纸 0.2.95](https://github.com/harrydajin/Shanye-Launcher/releases/download/v0.7.63/Shanye-Wallpaper-0.2.95.apk) | 打开「启用壁纸」并按系统提示确认。栖湖可自动选择完整动态、兼容动态或静态日夜模式 |
| 查看车辆支持的油量、水温等 | [山野车况桥](https://github.com/harrydajin/Shanye-Launcher/releases/download/v0.7.63/Shanye-OBDBridge-1.0.9.apk) | 准备兼容的 OBD 适配器。没有设备也可看预览 |

语音只安装一个包。合集已经包含通用版，想减小下载量可选[对应系统架构的语音包](docs/使用指南.md#选择语音包)。

## 已经装过了

同一签名可直接覆盖，建议先更新桌面，再更新工具。在「设置 → 关于桌面 → 更新」可检查桌面版本、开启新版本提醒。遇到签名冲突请先[备份与排查](docs/使用指南.md#升级与备份)，保留可用的原厂桌面。

[最新版本](https://github.com/harrydajin/Shanye-Launcher/releases/latest) · [本版 SHA-256 校验文件](https://github.com/harrydajin/Shanye-Launcher/releases/download/v0.7.63/SHA256SUMS.txt) · [搜索帮助](https://harrydajin.github.io/Shanye-Launcher/help.html)

## 使用与帮助

- [使用指南](docs/使用指南.md) · 应用分类、语音导航、动态壁纸、天气与权限
- [场景助手](docs/场景助手.md) · 上车习惯、通勤提醒和自动化
- [车况桥](docs/车况桥.md) · 适配器连接与排查
- [云端服务](docs/云端服务.md) · 连接已有服务或部署服务器
- [开发指南](docs/开发指南.md) · 编译、测试和签名
- [反馈问题](https://github.com/harrydajin/Shanye-Launcher/issues) · [安全问题](SECURITY.md) · [数据与隐私](docs/使用指南.md#数据与隐私)

## 许可与素材

山野项目的自有源代码采用 [Apache License 2.0](LICENSE)。应用名称、标志、预录语音、壁纸和主题插图不在此授权范围内。第三方库、模型及其他素材按其各自条款提供，详见 [NOTICE](NOTICE) 和[第三方声明](THIRD_PARTY_NOTICES.md)。
