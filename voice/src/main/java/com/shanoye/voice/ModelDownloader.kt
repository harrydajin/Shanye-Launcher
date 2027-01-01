package com.shanoye.voice

import com.example.carshared.ResourceTransfer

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
        // 兼容旧版山野语音导出的重打包 ZIP。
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
    private const val CHECK_LOCAL = "正在检查本地模型"

    fun canReuse(ctx: Context) =
        (!downloading || preparing == CHECK_LOCAL) && SherpaAsr.isModelReady(ctx)

    private const val MAX_ENTRIES = 128

    @Volatile
    var downloading = false
        private set

    @Volatile
    var lastError: String? = null
        private set

    private fun revision(ctx: Context, spec: ModelSpec) =
        OfflineModelFiles.revision(File(ctx.filesDir, spec.rootName), spec.requiredFiles)

    fun bundled(ctx: Context) = ctx.assets.list("offline")?.contains(SHERPA.zipName) == true

    @Volatile var preparing: String? = null
        private set
    @Volatile var transfer: String? = null
        private set
    @Volatile var transferError: String? = null
        private set
    @Volatile private var cancelled = false
    private val firstSherpa = CountDownLatch(1)
    fun awaitPrimary() { firstSherpa.await(45, TimeUnit.SECONDS) }
    @Volatile private var pausing = false
    @Volatile internal var resumable: SpeechModelRelease? = null
        private set
    @Volatile internal var fetching = false
        private set
    @Volatile internal var progress = 0
        private set
    fun pause() { if (fetching) { pausing = true; cancelled = true } }
    fun cancel() { if (transfer != null) { pausing = false; cancelled = true } }
    private fun partial(ctx: Context, release: SpeechModelRelease) =
        File(ctx.cacheDir, "asr-${release.sha256}.part")

    internal fun discard(ctx: Context) {
        if (!downloading) {
            resumable?.let { partial(ctx, it).delete() }
            resumable = null
            transferError = null
            progress = 0
        }
    }

    @Synchronized
    fun installBundled(context: Context, force: Boolean = false, done: ((String) -> Unit)? = null) {
        if (downloading || (force && VoiceEngine.isListening())) {
            done?.invoke("正在处理语音任务，请稍后重试")
            return
        }
        val ctx = context.applicationContext
        downloading = true
        lastError = null
        preparing = CHECK_LOCAL
        Thread({
            try {
                val parent = ctx.filesDir
                for (spec in MODELS) {
                    val dir = File(parent, spec.rootName)
                    val backup = File(parent, "." + spec.key + "-previous")
                    if (!dir.exists() && backup.isDirectory) backup.renameTo(dir)
                    if (backup.exists() && revision(ctx, spec) > 0) backup.deleteRecursively()
                    parent.listFiles()?.filter { it.name.startsWith("." + spec.key + "-stage-") }
                        ?.forEach { it.deleteRecursively() }
                }
                File(ctx.cacheDir, "offline-asr.tmp").delete()
                val installed = revision(ctx, SHERPA)
                if (force && installed > 1) throw IOException("已保留独立更新的新版 Sherpa")
                if (installed == 0 || (force && installed == 1)) {
                    if (!bundled(ctx)) throw IOException("更新包不含主模型，请从文件导入 Sherpa 或安装同版本完整包")
                    preparing = "正在准备 Sherpa 中文识别"
                    if (parent.usableSpace < 165L * 1024 * 1024) throw IOException("存储空间不足")
                    ctx.assets.open("offline/" + SHERPA.zipName, android.content.res.AssetManager.ACCESS_STREAMING)
                        .use { unzipToVerified(it, SHERPA, parent) }
                    Log.i(TAG, "Sherpa 内置模型已就绪")
                }
            } catch (e: Exception) {
                Log.w(TAG, "内置模型准备失败", e)
                lastError = e.message ?: "请重试或重新安装完整版语音"
            } finally {
                firstSherpa.countDown()
                preparing = null
                downloading = false
            }
            done?.invoke(lastError ?: "Sherpa 已就绪，已加载的模型下次启动生效")
        }, "offline-asr-install").start()
    }

    fun summary(ctx: Context): String = buildString {
        for (spec in MODELS) {
            val installed = revision(ctx, spec)
            append(spec.title).append(" · ").append(when {
                installed > 0 -> "已安装 r$installed"
                spec == VOSK -> "可选，未下载"
                else -> preparing ?: "未安装"
            }).append('\n')
        }
        transfer?.let { append(it).append('\n') }
        transferError?.let { append(it).append('\n') }
        resumable?.let { append("已暂停 · ").append(ResourceTransfer.Progress(partial(ctx, it).length(), it.size).label()).append('\n') }
        val kws = runCatching { ctx.assets.list("sherpa_kws")?.isNotEmpty() == true }.getOrDefault(false)
        append("离线唤醒 · ").append(if (kws) "已内置" else "未内置")
        val count = ctx.assets.list("tts")?.count { it.endsWith(".wav") } ?: 0
        append("   本地应答 · $count 段")
    }

    private fun checkCancelled() {
        if (cancelled) throw java.util.concurrent.CancellationException()
    }

    @Suppress("DEPRECATION")
    private fun signer(ctx: Context): java.security.PublicKey {
        val sign = ctx.packageManager.getPackageInfo(ctx.packageName,
            android.content.pm.PackageManager.GET_SIGNATURES).signatures!!.single()
        return java.security.cert.CertificateFactory.getInstance("X.509")
            .generateCertificate(sign.toByteArray().inputStream()).publicKey
    }

    private fun latest(ctx: Context, spec: ModelSpec): SpeechModelRelease {
        val key = signer(ctx)
        for (url in SpeechModelRelease.manifests(spec.key)) {
            checkCancelled()
            try {
                return ModelHttp.read(url) { conn ->
                    val bytes = conn.inputStream.use { it.readBytesLimited(8192) }
                    SpeechModelRelease.verify(bytes.toString(Charsets.UTF_8), spec.key, key)
                }
            } catch (_: Exception) { /* Try the other public source, never accept an unsigned version. */ }
        }
        throw IOException("无法获取已签名的模型清单，请稍后重试")
    }

    private fun InputStream.readBytesLimited(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val n = read(buf)
            if (n < 0) break
            require(out.size() + n <= max)
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** Checking is explicit. A check never starts an archive download. */
    @Synchronized
    internal fun checkUpdates(context: Context, result: (List<SpeechModelRelease>, String) -> Unit) {
        if (downloading) { result(emptyList(), "已有任务进行中"); return }
        val ctx = context.applicationContext
        downloading = true
        cancelled = false
        transferError = null
        transfer = "正在检查模型更新…"
        Thread({
            val found = mutableListOf<SpeechModelRelease>()
            val failed = mutableListOf<String>()
            try {
                for (spec in MODELS) {
                    val local = revision(ctx, spec)
                    if (spec == VOSK && local == 0) continue
                    try {
                        val release = latest(ctx, spec)
                        if (release.revision > local) found += release
                    } catch (_: Exception) { failed.add(spec.key) }
                }
            } finally {
                transfer = null
                downloading = false
            }
            val message = when {
                cancelled -> "已取消检查"
                failed.isNotEmpty() -> "未能验证 " + failed.joinToString("、") + " 的更新清单"
                found.isEmpty() -> "本地模型已是最新版本"
                else -> "可单独更新以下模型"
            }
            result(if (cancelled) emptyList() else found, message)
        }, "asr-check").start()
    }

    fun downloadVosk(ctx: Context, done: (String) -> Unit) =
        download(ctx, SpeechModelRelease("vosk", 1, SpeechModelRelease.VOSK_SIZE,
            SpeechModelRelease.VOSK_SHA, VOSK.requiredFiles), done)

    @Synchronized
    internal fun download(context: Context, release: SpeechModelRelease, done: (String) -> Unit) {
        if (downloading) { done("已有任务进行中"); return }
        val ctx = context.applicationContext
        val spec = MODELS.single { it.key == release.key }
        if (revision(ctx, spec) >= release.revision) {
            if (resumable == release) discard(ctx)
            done("已安装此版本或更新版本")
            return
        }
        downloading = true
        cancelled = false
        transferError = null
        pausing = false
        resumable = null
        progress = 0
        fetching = true
        transfer = "正在连接模型下载源…"
        Thread({
            val tmp = partial(ctx, release)
            val message = try {
                if (tmp.length() >= release.size) tmp.delete()
                val needed = release.size - tmp.length().coerceAtMost(release.size) + release.lengths.values.sum() + (8L shl 20)
                if (ctx.filesDir.usableSpace < needed) throw IOException("空间不足，请至少预留 " +
                    ((needed shr 20) + 1) + " MiB")
                val urls = if (spec == VOSK && release.revision == 1 &&
                    release.sha256 == SpeechModelRelease.VOSK_SHA)
                    listOf(SpeechModelRelease.VOSK_URL) + release.urls else release.urls
                for ((index, url) in urls.withIndex()) {
                    checkCancelled()
                    try {
                        fun load(offset: Long): Boolean = ModelHttp.read(url, offset) { conn ->
                            if (conn.responseCode == 416) return@read false
                            val start = ResourceTransfer.start(offset, release.size, conn.responseCode,
                                conn.getHeaderField("Content-Range"), conn.contentLengthLong)
                            conn.inputStream.use { source ->
                                VerifiedModelCopy.copy(source, tmp, release, start, ::checkCancelled) { tick ->
                                    progress = tick.percent
                                    transfer = "${spec.title} · ${tick.label()}"
                                }
                            }
                            true
                        }
                        val offset = tmp.length().takeIf { it in 1 until release.size } ?: 0L
                        if (!load(offset)) load(0L)
                        break
                    } catch (e: IOException) {
                        checkCancelled()
                        if (index == urls.lastIndex) throw IOException("下载中断或校验失败，可重试或从文件导入")
                    }
                }
                checkCancelled()
                fetching = false
                transfer = "正在安装 " + spec.title
                installVerifiedRelease(tmp, ctx.filesDir, release)
                if (spec == SHERPA) lastError = null
                spec.title + " 已安装，已加载的模型下次启动生效"
            } catch (_: java.util.concurrent.CancellationException) {
                if (pausing) {
                    resumable = release
                    "下载已暂停，原模型未改变"
                } else "已取消，原模型未改变"
            } catch (e: Exception) {
                if (fetching && tmp.length() in 1 until release.size) resumable = release
                (e.message ?: "模型更新失败").also { transferError = it }
            } finally {
                fetching = false
                if (resumable == null) tmp.delete()
                transfer = null
                downloading = false
            }
            done(message)
        }, "asr-download").start()
    }

    /** 离线导入同样验证发行包大小、摘要和解压路径。替换时保留旧目录直到落位成功。 */
    @Synchronized
    fun importZip(ctx: Context, uri: android.net.Uri, done: (String) -> Unit) {
        if (downloading || VoiceEngine.isListening()) { done("语音任务进行中，请稍后重试"); return }
        downloading = true
        transferError = null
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
                } ?: (if (zip.length() == SpeechModelRelease.VOSK_SIZE && hash == SpeechModelRelease.VOSK_SHA)
                    VOSK else null) ?: throw IOException("离线包版本或完整性不符")
                if (revision(ctx, spec) > 1) throw IOException("已有新版模型，未覆盖")

                zip.inputStream().use { unzipToVerified(it, spec, ctx.filesDir) }
                if (spec == SHERPA) lastError = null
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

    internal fun installVerifiedRelease(zip: File, dest: File, release: SpeechModelRelease) {
        val spec = MODELS.single { it.key == release.key }
        val dir = File(dest, spec.rootName)
        require(release.revision > OfflineModelFiles.revision(dir, spec.requiredFiles)) { "已安装此版本或更新版本" }
        zip.inputStream().use { unzipToVerified(it, spec, dest, release) }
    }

    /** 解压到独立临时目录，全部校验通过后再替换正式模型目录。 */
    private fun unzipToVerified(input: InputStream, spec: ModelSpec, destParent: File, release: SpeechModelRelease? = null) {
        val stage = File(destParent, ".${spec.key}-stage-${System.nanoTime()}")
        if (stage.exists()) stage.deleteRecursively()
        try {
            if (!stage.mkdirs()) throw IOException("无法创建模型临时目录")
            val base = stage.canonicalFile
            val basePath = base.toPath()
            var entries = 0
            var totalBytes = 0L
            val expected = release?.lengths ?: spec.requiredFiles
            val seen = mutableSetOf<String>()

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
                    if (release != null) checkCancelled()
                    if (entry.isDirectory) {
                        if (!target.exists() && !target.mkdirs()) throw IOException("创建目录失败: $rel")
                    } else {
                        val fileKey = rel.substringAfter('/')
                        if (fileKey !in expected || !seen.add(fileKey)) throw IOException("模型文件不在清单或重复")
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
            if (!OfflineModelFiles.complete(stagedRoot, release?.lengths ?: spec.requiredFiles)) {
                throw IOException("解压后的模型不完整")
            }
            if (release != null) {
                OfflineModelFiles.mark(stagedRoot, release)
                checkCancelled()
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