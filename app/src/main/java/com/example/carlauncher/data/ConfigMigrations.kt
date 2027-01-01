package com.example.carlauncher.data

import android.content.Context
import com.example.carlauncher.ui.home.FreeLayouts

/**
 * 配置 schema 迁移。
 *
 * 版本线：
 *  - 0：未标版本的老配置（版式串没有前缀，导出文件没有 `schema` 头）
 *  - 2：当前版本。版式串统一带 `v2;` 前缀；导出文件带 `schema=2`；主题偏好并入
 *
 * 启动时在 CarApp 里跑一次 [migrateIfNeeded]：先留迁移前快照，再把每份版式
 * 解析后重写成新格式；解析不了的原文归档到 `config_backups/corrupt-*`，键清空
 * 回退主题默认版式，不影响启动。
 */
object ConfigMigrations {

    fun migrateIfNeeded(ctx: Context): Boolean {
        val app = ctx.applicationContext
        val from = Prefs.configSchemaVersion(app)
        if (from >= ConfigCodec.CURRENT_SCHEMA) return false
        ConfigSnapshots.capture(app, "pre_migration_v$from", force = true)
        migrateLayouts(app)
        Prefs.setConfigSchemaVersion(app, ConfigCodec.CURRENT_SCHEMA)
        return true
    }

    fun markCurrent(ctx: Context) {
        Prefs.setConfigSchemaVersion(ctx.applicationContext, ConfigCodec.CURRENT_SCHEMA)
    }

    /** 把旧 schema 的导出条目迁到当前格式，只改认识的键，其余原样带过 */
    fun migrateEntries(entries: Map<String, String>, schema: Int): Map<String, String> {
        if (schema > ConfigCodec.CURRENT_SCHEMA) return entries
        val out = LinkedHashMap<String, String>(entries.size)
        for ((k, v) in entries) {
            if (!isLayoutKey(k) || !v.startsWith("s:")) {
                out[k] = v
                continue
            }
            val raw = v.removePrefix("s:")
            if (schema == ConfigCodec.CURRENT_SCHEMA) {
                // 即使备份的格式版本相同，其中也可能包含旧版展示的状态卡。
                out[k] = "s:" + FreeLayouts.withoutStatusCards(raw)
                continue
            }
            if (raw.isBlank()) {
                out[k] = v
                continue
            }
            val boxes = FreeLayouts.parse(raw) ?: continue // 损坏的版式丢掉，导入后走默认
            out[k] = "s:" + FreeLayouts.format(boxes)
        }
        return out
    }

    fun isLayoutKey(key: String): Boolean =
        key == "home_free_layout" || key.startsWith("home_free_layout_") ||
            key == "music_free_layout" || key == "apps_free_layout"

    private fun migrateLayouts(ctx: Context) {
        for (key in Prefs.rawKeys(ctx)) {
            if (!isLayoutKey(key)) continue
            val raw = Prefs.rawString(ctx, key) ?: continue
            if (raw.isBlank()) continue
            val boxes = FreeLayouts.parse(raw)
            if (boxes == null) {
                ConfigSnapshots.preserveCorrupt(ctx, key, raw)
                Prefs.putRawString(ctx, key, "")
                continue
            }
            if (!FreeLayouts.isVersioned(raw)) {
                Prefs.putRawString(ctx, key, FreeLayouts.format(boxes))
            }
        }
    }
}