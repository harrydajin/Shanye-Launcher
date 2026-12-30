package com.shanoye.voice

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File

/**
 * 离线语音识别增强：sherpa-onnx 流式 Zipformer（中文 int8）。
 *
 * 模型来自 k2-fsa 官方发布（Apache-2.0）：
 * sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30。
 * 模型不随 APK 打包，首启由 ModelDownloader 下载到应用私有目录；未安装时
 * VoiceEngine 仍会回退到原有的 Vosk 小模型，保证离线识别可用。
 */
object SherpaAsr {

    private const val TAG = "SherpaAsr"
    private const val SR = 16000

    const val MODEL_ROOT_NAME = "sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30"
    const val ZIP_NAME = "$MODEL_ROOT_NAME.zip"
    const val MODEL_SIZE = 128_003_197L
    const val MODEL_SHA256 =
        "fe837386269150926091bbc684d4c3787bb6ece14aafb435a06f633cbe63fb92"

    @Volatile
    private var recognizer: OnlineRecognizer? = null

    @Volatile
    private var loading = false

    fun modelDir(ctx: Context): File = File(ctx.filesDir, MODEL_ROOT_NAME)

    fun isModelReady(ctx: Context): Boolean {
        val d = modelDir(ctx)
        return OfflineModelFiles.complete(d, OfflineModelFiles.sherpa)
    }

    /** 加载并缓存流式识别器；模型缺失或加载失败返回 null，由调用方回退 Vosk。 */
    fun ensureModel(ctx: Context): OnlineRecognizer? {
        recognizer?.let { return it }
        synchronized(this) {
            recognizer?.let { return it }
            if (loading) return null
            loading = true
            try {
                if (!isModelReady(ctx)) {
                    Log.i(TAG, "流式 Zipformer 模型未安装")
                    return null
                }
                val d = modelDir(ctx)
                val t0 = System.currentTimeMillis()
                val config = OnlineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = SR, featureDim = 80),
                    modelConfig = OnlineModelConfig(
                        transducer = OnlineTransducerModelConfig(
                            encoder = File(d, "encoder.int8.onnx").absolutePath,
                            decoder = File(d, "decoder.onnx").absolutePath,
                            joiner = File(d, "joiner.int8.onnx").absolutePath,
                        ),
                        tokens = File(d, "tokens.txt").absolutePath,
                        numThreads = 2,
                        provider = "cpu",
                        modelType = "zipformer2",
                    ),
                    decodingMethod = "greedy_search",
                    maxActivePaths = 4,
                    enableEndpoint = true,
                )
                val r = OnlineRecognizer(assetManager = null, config = config)
                recognizer = r
                Log.i(TAG, "流式 Zipformer 模型加载完成 ${System.currentTimeMillis() - t0}ms")
                return r
            } catch (t: Throwable) {
                Log.w(TAG, "流式 Zipformer 模型加载失败", t)
                return null
            } finally {
                loading = false
            }
        }
    }

    fun createStream(rec: OnlineRecognizer): OnlineStream? = runCatching { rec.createStream() }
        .onFailure { Log.w(TAG, "创建 Zipformer stream 失败", it) }
        .getOrNull()

    /** 释放模型，低内存或退出时调用。 */
    fun release() {
        synchronized(this) {
            val r = recognizer
            recognizer = null
            if (r != null) runCatching { r.release() }
        }
    }
}