package com.example.carlauncher.util

import android.content.Context
import android.os.Environment
import com.example.carlauncher.data.ConfigCodec
import com.example.carlauncher.data.MediaRepo
import com.example.carlauncher.data.Prefs
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 本地诊断包：把排查问题最常用的几样东西打成一个 zip。
 *
 * 目录优先放 `/sdcard/YeJing/diag/`（和配置备份同一个位置，插电脑就能拷），
 * 没有存储权限时依次退到应用外置目录、应用私有目录。
 *
 * 包含：设备诊断、配置导出（含主题）、插件缓存、当前媒体状态、帧率/触摸读数、
 * 最近一段 logcat（只取末尾 400KB，避免整包过大）。
 */
object DiagPack {

    private const val LOGCAT_LIMIT = 400 * 1024
    private const val LOGCAT_TIMEOUT_MS = 2500L

    fun export(ctx: Context): File? {
        val app = ctx.applicationContext
        val entries = buildEntries(app)
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val dirs = listOf(
            File(Environment.getExternalStorageDirectory(), "YeJing/diag"),
            File(app.getExternalFilesDir(null) ?: app.filesDir, "diag"),
            File(app.filesDir, "diag"),
        )
        for (dir in dirs) {
            val ok = runCatching {
                dir.mkdirs()
                val out = File(dir, "diag-$stamp.zip")
                FileOutputStream(out).use { zipBytes(entries, it) }
                if (out.isFile && out.length() > 0) out else null
            }.getOrNull()
            if (ok != null) return ok
        }
        return null
    }

    /** 纯打包逻辑，方便单测直接调用 */
    fun zipBytes(entries: List<Pair<String, ByteArray>>, out: OutputStream) {
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    private fun buildEntries(ctx: Context): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        out += "manifest.txt" to buildString {
            appendLine("时间：${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
            appendLine("应用版本：${versionLabel(ctx)}")
            appendLine("配置 schema：${Prefs.configSchemaVersion(ctx)}")
        }.toByteArray()

        out += "health.txt" to runCatching {
            com.example.carlauncher.plugin.RuntimeDiagnostics.snapshot(ctx)
        }.getOrDefault("运行状态暂不可用").toByteArray()

        out += "device.txt" to runCatching {
            DeviceProfile.diagnostics(ctx, RootShell.isRooted(ctx))
        }.getOrElse { "诊断信息生成失败：$it" }.toByteArray()

        out += "config.txt" to runCatching {
            ConfigCodec.encodeExport(Prefs.exportAll(ctx), ConfigCodec.CURRENT_SCHEMA)
        }.getOrElse { "配置导出失败：$it" }.toByteArray()

        val plugin = File(ctx.filesDir, "plugin_cards.json")
        out += "plugins.json" to if (plugin.isFile) {
            runCatching { plugin.readBytes() }.getOrElse { "读取插件缓存失败：$it".toByteArray() }
        } else "（还没有插件缓存）".toByteArray()

        out += "media.txt" to runCatching {
            val m = MediaRepo.state.value
            buildString {
                appendLine("可用：${m.available}")
                appendLine("来源包：${m.pkg}")
                appendLine("标题：${m.title}")
                appendLine("歌手：${m.artist}")
                appendLine("播放中：${m.isPlaying}")
                appendLine("位置：${m.positionMs} / ${m.durationMs} ms")
                appendLine("歌词行数：${m.lyricLines.size}")
            }
        }.getOrElse { "媒体状态读取失败：$it" }.toByteArray()

        out += "perf.txt" to buildString {
            appendLine("fps=${PerfMeter.fps}")
            appendLine("touchMs=${PerfMeter.touchMs}")
            appendLine("frameWatchStage=${FrameWatch.stage}")
        }.toByteArray()

        out += "logcat.txt" to readLogcat()
        return out
    }

    private fun versionLabel(ctx: Context): String = runCatching {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        "${pi.versionName}（${pi.versionCode}）"
    }.getOrDefault("未知")

    private fun readLogcat(): ByteArray {
        val text = runCatching {
            val p = ProcessBuilder("logcat", "-d", "-t", "1500")
                .redirectErrorStream(true)
                .start()
            val finished = p.waitFor(LOGCAT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (!finished) p.destroyForcibly()
            val bytes = p.inputStream.use { it.readBytes() }
            val tail = if (bytes.size > LOGCAT_LIMIT) bytes.copyOfRange(bytes.size - LOGCAT_LIMIT, bytes.size) else bytes
            String(tail, Charsets.UTF_8)
        }.getOrElse { "读取 logcat 失败：$it" }
        return text.ifBlank { "（logcat 为空，可能是系统限制了非 root 应用读取）" }.toByteArray()
    }
}