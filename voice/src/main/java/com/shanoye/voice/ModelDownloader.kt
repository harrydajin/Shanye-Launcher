package com.shanoye.voice

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 内置模型首启仅在后台解压缺失项，无需登录、联网或共享存储权限。 */
object ModelDownloader {

    private const val TAG = "ModelDownloader"

    private data class ModelSpec(
        val key: String,
        val title: String,
        val rootName: String,
        val zipName: String,
        val expectedSize: Long,
        val expectedSha256: String,
        val maxEntryBytes: Long,
        val maxUnzippedBytes: Long,
        val requiredFiles: Map<String, Long>,
    )

    private val VOSK = ModelSpec(
        key = "vosk",
        title = "Vosk 模型",
        rootName = "vosk-model-small-cn-0.22",
        zipName = "vosk-model-small-cn-0.22.zip",
        // 对应 /car/models/vosk-model-small-cn-0.22.zip（2026-12 线上文件）
        expectedSize = 44_294_157L,
        expectedSha256 = "f652529f6c6e75d342b8cd5ed9410071bc160233feb9f0260c04adefc19b5b2d",
        maxEntryBytes = 64L * 1024 * 1024,
        maxUnzippedBytes = 120L * 1024 * 1024,
        requiredFiles = OfflineModelFiles.vosk,
    )

    private val SHERPA = ModelSpec(
        key = "sherpa",
        title = "Sherpa 流式模型",
        rootName = SherpaAsr.MODEL_ROOT_NAME,
        zipName = SherpaAsr.ZIP_NAME,
        expectedSize = SherpaAsr.MODEL_SIZE,
        expectedSha256 = SherpaAsr.MODEL_SHA256,
        maxEntryBytes = 256L * 1024 * 1024,
        maxUnzippedBytes = 256L * 1024 * 1024,
        requiredFiles = OfflineModelFiles.sherpa,
    )

    private val MODELS = listOf(SHERPA, VOSK)

    private const val MAX_ENTRIES = 128

    @Volatile
    var downloading = false
        private set

    @Volatile
    var lastError: String? = null
        private set

    private fun isReady(ctx: Context, spec: ModelSpec): Boolean {
        val d = File(ctx.filesDir, spec.rootName)
        return OfflineModelFiles.complete(d, spec.requiredFiles)
    }

    @Volatile var preparing: String? = null
        private set
    private val firstSherpa = CountDownLatch(1)
    // Called only on the warmup thread.
    fun awaitPrimary() { firstSherpa.await(45, TimeUnit.SECONDS) }

    @Synchronized
    fun installBundled(context: Context, force: Boolean = false, done: ((String) -> Unit)? = null) {
        if (downloading || (force && VoiceEngine.isListening())) {
            done?.invoke("正在处理语音任务，请稍后重试")
            return
        }
        val ctx = context.applicationContext
        downloading = true
        lastError = null
        preparing = "正在检查内置模型"
        Thread({
            val failures = mutableListOf<String>()
            try {
                for (spec in MODELS) {
                    try {
                        val parent = ctx.filesDir
                        val dir = File(parent, spec.rootName)
                        val backup = File(parent, "." + spec.key + "-previous")
                        if (!dir.exists() && backup.isDirectory) backup.renameTo(dir)
                        parent.listFiles()?.filter { it.name.startsWith("." + spec.key + "-stage-") }
                            ?.forEach { it.deleteRecursively() }
                        if (!force && isReady(ctx, spec)) continue
                        preparing = "正在准备 " + spec.title
                        val needed = (if (spec == SHERPA) 165L else 70L) * 1024 * 1024
                        if (parent.usableSpace < needed) throw IOException("存储空间不足")
                        val start = android.os.SystemClock.elapsedRealtime()
                        // Both archives are verified before signing. Stream straight into staging.
                        ctx.assets.open("offline/" + spec.zipName, android.content.res.AssetManager.ACCESS_STREAMING)
                            .use { unzipToVerified(it, spec, parent) }
                        val elapsed = android.os.SystemClock.elapsedRealtime() - start
                        Log.i(TAG, "内置模型已就绪 " + spec.key + " $elapsed ms")
                    } catch (e: Exception) {
                        Log.w(TAG, "内置模型准备失败 " + spec.key, e)
                        val reason = if (e.message == "存储空间不足") "存储空间不足" else "请重试或重新安装完整版语音"
                        failures.add(spec.title + " · " + reason)
                    } finally {
                        if (spec == SHERPA) firstSherpa.countDown()
                    }
                }
                lastError = failures.takeIf { it.isNotEmpty() }?.joinToString("\n")
            } finally {
                firstSherpa.countDown()
                preparing = null
                downloading = false
            }
            done?.invoke(lastError ?: if (force) "已恢复内置模型，重启语音后生效" else "内置模型已就绪")
        }, "offline-asr-install").start()
    }

    fun summary(ctx: Context): String = buildString {
        append(MODELS.joinToString("\n") {
            it.title + " · " + if (isReady(ctx, it)) "已安装" else preparing ?: "待恢复"
        })
        lastError?.let { append("\n").append(it) }
        val kws = runCatching { ctx.assets.list("sherpa_kws")?.isNotEmpty() == true }.getOrDefault(false)
        val wake = listOfNotNull(
            if (kws) "sherpa-onnx 关键词" else null
        ).joinToString(" / ").ifBlank { "未内置" }
        append("\n离线唤醒资源 · 内置：").append(wake)
        val presets = runCatching {
            ctx.assets.list("tts")?.count { it.endsWith(".wav") } ?: 0
        }.getOrDefault(0)
        append("\n本地预设语音 · ").append(if (presets > 0) "已内置 $presets 段" else "未内置")
        append("\n云端识别 / 在线音色 · 登录后在状态页查看在线状态")
    }

    /** 离线导入同样验证发行包大小、摘要和解压路径。替换时保留旧目录直到落位成功。 */
    @Synchronized
    fun importZip(ctx: Context, uri: android.net.Uri, done: (String) -> Unit) {
        if (downloading || VoiceEngine.isListening()) { done("语音任务进行中，请稍后重试"); return }
        downloading = true
        Thread({
            val zip = File(ctx.cacheDir, "offline-asr.tmp")
            val message = try {
                val digest = MessageDigest.getInstance("SHA-256")
                val max = MODELS.maxOf { it.expectedSize }
                val input = ctx.contentResolver.openInputStream(uri) ?: throw IOException("无法打开模型")
                input.use { source ->
                    FileOutputStream(zip).use { target ->
                        val buf = ByteArray(65536)
                        var size = 0L
                        while (true) {
                            val n = source.read(buf)
                            if (n < 0) break
                            size += n
                            if (size > max) throw IOException("离线包超过大小上限")
                            digest.update(buf, 0, n)
                            target.write(buf, 0, n)
                        }
                    }
                }
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                val spec = MODELS.firstOrNull {
                    it.expectedSize == zip.length() && hash.equals(it.expectedSha256, true)
                } ?: throw IOException("离线包版本或完整性不符")
                zip.inputStream().use { unzipToVerified(it, spec, ctx.filesDir) }
                spec.title + " 已校验并安装，已加载的模型下次启动生效"
            } catch (e: Exception) {
                e.message ?: "模型导入失败"
            } finally {
                zip.delete()
                downloading = false
            }
            done(message)
        }, "asr-import").start()
    }

    /** 解压到独立临时目录，全部校验通过后再替换正式模型目录。 */
    private fun unzipToVerified(input: InputStream, spec: ModelSpec, destParent: File) {
        val stage = File(destParent, ".${spec.key}-stage-${System.nanoTime()}")
        if (stage.exists()) stage.deleteRecursively()
        try {
            if (!stage.mkdirs()) throw IOException("无法创建模型临时目录")
            val base = stage.canonicalFile
            val basePath = base.toPath()
            var entries = 0
            var totalBytes = 0L

            ZipInputStream(input.buffered(128 * 1024)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    entries++
                    if (entries > MAX_ENTRIES) throw IOException("zip 条目数量超限")
                    val name = entry.name.replace('\\', '/')
                    if (name.isEmpty() || name.startsWith('/') || name.contains("..")) {
                        throw IOException("非法 zip 路径: $name")
                    }
                    val target = File(base, name)
                    val targetPath = target.canonicalFile.toPath()
                    if (!targetPath.startsWith(basePath)) throw IOException("zip 路径越界: $name")
                    val rel = basePath.relativize(targetPath).toString().replace('\\', '/')
                    if (rel.isEmpty() || rel.substringBefore('/') != spec.rootName) {
                        throw IOException("zip 顶层目录异常: $rel")
                    }
                    if (entry.isDirectory) {
                        if (!target.exists() && !target.mkdirs()) throw IOException("创建目录失败: $rel")
                    } else {
                        val parent = target.parentFile
                        if (parent != null && !parent.exists() && !parent.mkdirs()) {
                            throw IOException("创建目录失败: ${parent.name}")
                        }
                        FileOutputStream(target).use { fos ->
                            val buf = ByteArray(64 * 1024)
                            var entryBytes = 0L
                            while (true) {
                                val n = zis.read(buf)
                                if (n < 0) break
                                entryBytes += n
                                totalBytes += n
                                if (entryBytes > spec.maxEntryBytes || totalBytes > spec.maxUnzippedBytes) {
                                    throw IOException("zip 解压体积超限")
                                }
                                fos.write(buf, 0, n)
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            if (entries == 0) throw IOException("zip 为空")

            val stagedRoot = File(stage, spec.rootName)
            if (!OfflineModelFiles.complete(stagedRoot, spec.requiredFiles)) {
                throw IOException("解压后的模型不完整")
            }
            val dest = File(destParent, spec.rootName)
            val backup = File(destParent, "." + spec.key + "-previous")
            if (dest.exists()) {
                if (backup.exists() && !backup.deleteRecursively()) throw IOException("无法清理备份")
                if (!dest.renameTo(backup)) throw IOException("无法备份旧模型")
            }
            if (!stagedRoot.renameTo(dest)) {
                backup.renameTo(dest)
                throw IOException("无法落位模型目录")
            }
            backup.deleteRecursively()
        } finally {
            stage.deleteRecursively()
        }
    }
}