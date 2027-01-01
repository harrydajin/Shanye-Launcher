package com.example.carlauncher.data

import android.content.Context
import com.example.carlauncher.plugin.CardPlugins
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 关键配置的自动快照与回滚。
 *
 * 布局、外观、主题等改动落盘前先留一份当前配置；和上一份内容一样就不重复写。
 * 快照放在 `files/config_backups/`，最多保留最近 [MAX_KEEP] 份，格式与导出文件一致，
 * 另外附带一份插件卡片缓存。设置页的「回滚上次配置」恢复最新一份。
 *
 * 所有 IO 失败都吞掉（返回 null/false），快照是兜底手段，不能反过来把正常保存搞挂。
 */
object ConfigSnapshots {

    private const val DIR = "config_backups"
    private const val MAX_KEEP = 10
    private const val SUFFIX_PLUGIN = ".plugin.json"
    private const val PLUGIN_CACHE = "plugin_cards.json"

    /** 复合操作（恢复默认外观等）期间临时关闭自动快照，避免把中间态存成"上次配置" */
    @Volatile
    private var suppress = false

    fun withoutCapture(block: () -> Unit) {
        val old = suppress
        suppress = true
        try {
            block()
        } finally {
            suppress = old
        }
    }

    private fun dir(ctx: Context): File =
        File(ctx.applicationContext.filesDir, DIR).apply { mkdirs() }

    private fun stamp(): String =
        SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())

    /** 最近一份快照（按文件名里的时间排序）；没有返回 null */
    fun latest(ctx: Context): File? {
        val all = dir(ctx).listFiles { f -> f.isFile && f.name.startsWith("snap-") && f.name.endsWith(".txt") }
            ?: return null
        return all.maxByOrNull { it.name }
    }

    /** 最近一份快照的人读时间（给设置页做说明用） */
    fun latestLabel(ctx: Context): String? {
        val name = latest(ctx)?.name ?: return null
        // snap-yyyyMMdd-HHmmss-SSS-reason.txt
        if (name.length < 22) return null
        val raw = name.removePrefix("snap-").take(15)
        return runCatching {
            val d = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).parse(raw) ?: return null
            SimpleDateFormat("MM-dd HH:mm", Locale.SIMPLIFIED_CHINESE).format(d)
        }.getOrNull()
    }

    /**
     * 落一份当前配置快照。
     *
     * @param reason 仅英文/数字/下划线，会进文件名
     * @param force  true = 内容与上一份相同也写（迁移前等关键节点用）
     */
    fun capture(ctx: Context, reason: String, force: Boolean = false): File? = runCatching {
        if (suppress && !force) return null
        val app = ctx.applicationContext
        val entries = PortableSettings.export(app)
        val pluginFile = File(app.filesDir, PLUGIN_CACHE)
        val pluginBytes = if (pluginFile.isFile) runCatching { pluginFile.readBytes() }.getOrNull() else null
        val fp = ConfigCodec.sha256(
            (ConfigCodec.fingerprint(entries) + "|" +
                (pluginBytes?.let { ConfigCodec.sha256(it) } ?: "")).toByteArray(Charsets.UTF_8)
        )

        val latest = latest(app)
        if (!force && latest != null) {
            val old = runCatching { latest.readText() }.getOrNull().orEmpty()
            val dec = ConfigCodec.decodeExport(old)
            if (dec is ConfigCodec.DecodeResult.Ok && dec.fingerprint == fp) return latest
        }

        val safeReason = reason.replace(Regex("[^A-Za-z0-9_-]"), "_").take(32).ifBlank { "snapshot" }
        val base = "snap-${stamp()}-$safeReason"
        val d = dir(app)
        val file = File(d, "$base.txt")
        file.writeText(ConfigCodec.encodeExport(entries, ConfigCodec.CURRENT_SCHEMA, reason, fp))
        if (pluginBytes != null) {
            runCatching { File(d, "$base$SUFFIX_PLUGIN").writeBytes(pluginBytes) }
        }
        prune(d)
        file
    }.getOrNull()

    /** 快照损坏/未知版本时把原文留档，供之后排查；然后调用方回退默认 */
    fun preserveCorrupt(ctx: Context, name: String, raw: String): File? = runCatching {
        val safe = name.replace(Regex("[^A-Za-z0-9_-]"), "_").take(40)
        val f = File(dir(ctx), "corrupt-$safe-${stamp()}.txt")
        f.writeText(raw)
        f
    }.getOrNull()

    /** 回滚到最近一份快照：偏好（含主题）+ 插件缓存一起恢复 */
    fun restoreLatest(ctx: Context): Boolean = runCatching {
        val app = ctx.applicationContext
        val file = latest(app) ?: return false
        val dec = ConfigCodec.decodeExport(file.readText())
        if (dec !is ConfigCodec.DecodeResult.Ok) return false
        if (dec.entries.isEmpty()) return false
        val migrated = ConfigMigrations.migrateEntries(dec.entries, dec.schema)
        if (migrated.isEmpty()) return false
        val n = PortableSettings.restore(app, migrated)
        if (n <= 0) return false
        ConfigMigrations.markCurrent(app)
        val pluginSide = File(file.parentFile, file.nameWithoutExtension + SUFFIX_PLUGIN)
        if (pluginSide.isFile) {
            runCatching { pluginSide.copyTo(File(app.filesDir, PLUGIN_CACHE), overwrite = true) }
        }
        runCatching { CardPlugins.reload(app) }
        true
    }.getOrDefault(false)

    private fun prune(d: File) {
        val snaps = d.listFiles { f -> f.isFile && f.name.startsWith("snap-") && f.name.endsWith(".txt") }
            ?.sortedByDescending { it.name } ?: return
        snaps.drop(MAX_KEEP).forEach { old ->
            runCatching { old.delete() }
            runCatching { File(old.parentFile, old.nameWithoutExtension + SUFFIX_PLUGIN).delete() }
        }
    }
}