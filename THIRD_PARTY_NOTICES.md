# 第三方组件与素材说明

项目自有源码采用 [Apache License 2.0](LICENSE)。授权范围见 [NOTICE](NOTICE)。

## 桌面字体

经典桌面可嵌入小米 MiSans 字体，使用情况见「关于桌面 → 本机信息」。MiSans 由小米提供，遵循[小米字体许可协议](https://hyperos.mi.com/font/download)，不适用本项目的 Apache-2.0 许可。源码仓库不单独提供字库。

## 二进制 SDK / 原生库

| 位置/组件 | 用途 | 来源及许可 |
| --- | --- | --- |
| `voice` 内 Vosk 库与内置中文模型 | 离线语音识别 | [Vosk small CN 0.22](https://alphacephei.com/vosk/models)，Apache-2.0，包内保留许可与来源说明 |
| 山野语音内置中文流式模型 | 离线听写 | [Sherpa Zipformer 中文 int8 2025-06-30](https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30)，Apache-2.0，包内保留许可与来源说明 |
| `voice/src/main/jniLibs/<ABI>/libonnxruntime.so`、`libsherpa-onnx-jni.so` 与 `voice/src/main/java/com/k2fsa/sherpa/onnx/**` | 开源离线唤醒（KWS） | 来自 `k2-fsa/sherpa-onnx` v1.13.8（[Android AAR](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v1.13.8)，SHA-256 `633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96`），Apache-2.0；保留 `voice/src/main/assets/sherpa_kws/LICENSE-sherpa-onnx.txt` |
| `voice/src/main/assets/sherpa_kws/*.onnx`、`tokens.txt` | 中英双语 KWS 模型 | 官方模型 `sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20`，Apache-2.0；模型卡与许可随官方发布提供 |
| `voice/src/main/assets/pinyin/chars.txt`、`phrases.txt` | 自定义中文唤醒词转拼音。桌面在构建时从单字表提取常用汉字的归一音节，随 APK 保留单字表许可 | 来自 `mozillazg/pinyin-data`、`mozillazg/phrase-pinyin-data`，MIT；保留同目录 LICENSE 文本 |
| `voice` 内云知声 `libaec.so` | 可选回声消除 | 闭源，不随仓库分发；默认使用开源 SpeexDSP，用户自行提供 `libaec.so` 并通过 `unisoundJniLibDir` / `CARCLOUD_UNISOUND_AEC_LIB_DIR` 配置 |
| JNA | AEC / 原生接口 | LGPL-2.1 或 Apache-2.0（需保留许可声明） |

## 显示与媒体

- 桌面使用 Android 系统字体。山野壁纸使用本项目独立编写的 Kotlin 文件读取器、OpenGL ES 渲染器、着色器和 Android 媒体接口。仅预置富士山，不依赖或分发其他壁纸应用的内核、场景、着色器和字体。
- .mpkg 表示支持读取的文件格式。此功能为独立兼容实现，未获其他厂商背书。导入的作品仍由各自权利人授权。
- 富士山昼夜图片、主题插图、图标和预录语音由维护者提供，可随本项目发行，未按 Apache License 2.0 授权单独使用。
- 灵动岛保留 xiaotang-daozai 的 [MIT 声明](island/src/main/assets/notices/Daozai-LICENSE.txt)。项目名称和第三方应用名称用于标识或说明兼容性，不表示第三方提供支持或背书。

## 其他组件

- SpeexDSP 的 BSD 许可见 [COPYING](voice/src/main/cpp/speexdsp/COPYING)。ONNX Runtime 按 [MIT](https://github.com/microsoft/onnxruntime/blob/main/LICENSE) 许可发布。
- AndroidX、Compose、Kotlin、OkHttp 与 Gradle Wrapper 各自遵循上游许可。模型的来源及许可见 [离线语音说明](voice/src/main/assets/offline/NOTICE.txt)。
- 云端工具源码位于 [extras/server](extras/server/)。Windows 版使用 Python、Tcl/Tk 与 PyInstaller 打包，这些组件的许可归各自权利人所有。
