package com.example.carlauncher.data

import java.security.MessageDigest

/**
 * 配置 schema 与导出/快照文本的编解码。
 *
 * 导出文件、自动快照都走同一套文本格式：
 * ```
 * # 山野桌面 配置备份
 * # schema=2
 * key=类型:值
 * ```
 * 老版本导出的文件没有 `schema` 头，读的时候按 schema 0 处理再走迁移，
 * 这样升级后还能导入旧备份；比当前还新的 schema 则明确拒绝，避免把新字段
 * 当成旧字段强行写进来。
 *
 * 这里只有纯逻辑，不碰 Android API，方便 JVM 单测直接覆盖。
 */
object ConfigCodec {

    /** 当前配置 schema。2 = 版式串带 v2 前缀 + 导出文件带 schema 头 + 包含主题偏好 */
    const val CURRENT_SCHEMA = 2

    private val SCHEMA_RE = Regex("^#\\s*schema\\s*=\\s*(\\d+)\\s*$")
    private val REASON_RE = Regex("^#\\s*reason\\s*=\\s*(.*)$")
    private val FP_RE = Regex("^#\\s*fp\\s*=\\s*([0-9a-fA-F]+)\\s*$")

    sealed class DecodeResult {
        data class Ok(
            val schema: Int,
            val entries: Map<String, String>,
            val reason: String = "",
            val fingerprint: String = "",
        ) : DecodeResult()

        /** 文件来自比当前更新的版本，不能按旧 schema 解读 */
        data class TooNew(val schema: Int) : DecodeResult()

        /** 没有任何可读条目 */
        object Empty : DecodeResult()
    }

    /** SharedPreferences 里的值按类型加前缀，读回来时照着还原 */
    fun encodeValue(v: Any?): String? = when (v) {
        is String -> "s:$v"
        is Int -> "i:$v"
        is Long -> "l:$v"
        is Float -> "f:$v"
        is Boolean -> "b:$v"
        is Set<*> -> "t:" + v.joinToString("\u0001")
        else -> null
    }

    /** 认不出的类型/写坏的数值返回 null，由调用方跳过而不是崩 */
    fun decodeValue(raw: String): Any? {
        val kind = raw.substringBefore(':', "")
        val body = raw.substringAfter(':', "")
        return runCatching {
            when (kind) {
                "s" -> body
                "i" -> body.toInt()
                "l" -> body.toLong()
                "f" -> body.toFloat()
                "b" -> body.toBoolean()
                "t" -> if (body.isBlank()) emptySet<String>() else body.split("\u0001").toSet()
                else -> null
            }
        }.getOrNull()
    }

    fun encodeExport(
        entries: Map<String, String>,
        schema: Int = CURRENT_SCHEMA,
        reason: String = "",
        fingerprint: String = "",
    ): String = buildString {
        appendLine("# 山野桌面 配置备份")
        appendLine("# schema=$schema")
        if (reason.isNotBlank()) appendLine("# reason=$reason")
        if (fingerprint.isNotBlank()) appendLine("# fp=$fingerprint")
        appendLine("# 一行一项：key=类型:值")
        entries.forEach { (k, v) -> append(k).append('=').appendLine(v) }
    }

    fun decodeExport(text: String): DecodeResult {
        var schema = 0
        var reason = ""
        var fingerprint = ""
        val entries = LinkedHashMap<String, String>()
        text.lineSequence().forEach { line ->
            val s = line.trim()
            if (s.isEmpty()) return@forEach
            if (s.startsWith("#")) {
                SCHEMA_RE.matchEntire(s)?.let { schema = it.groupValues[1].toIntOrNull() ?: 0 }
                REASON_RE.matchEntire(s)?.let { reason = it.groupValues[1].trim() }
                FP_RE.matchEntire(s)?.let { fingerprint = it.groupValues[1].trim() }
                return@forEach
            }
            val i = s.indexOf('=')
            if (i > 0) entries[s.substring(0, i).trim()] = s.substring(i + 1)
        }
        if (schema > CURRENT_SCHEMA) return DecodeResult.TooNew(schema)
        if (entries.isEmpty()) return DecodeResult.Empty
        return DecodeResult.Ok(schema, entries, reason, fingerprint)
    }

    /** 对条目做稳定指纹，用来给自动快照去重 */
    fun fingerprint(entries: Map<String, String>): String {
        val s = entries.entries.sortedBy { it.key }
            .joinToString("\n") { "${it.key}=${it.value}" }
        return sha256(s.toByteArray(Charsets.UTF_8))
    }

    fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}