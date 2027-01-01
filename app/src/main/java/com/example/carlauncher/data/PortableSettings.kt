package com.example.carlauncher.data

import android.content.Context
import com.example.carlauncher.scene.BoardRoutine
import com.example.carlauncher.scene.SceneEvent

/** Explicit allowlist. Keep observations, location, permissions, sessions and diagnostics on this device. */
internal object PortableSettings {
    enum class Part(val label: String) {
        HOME("桌面与主题"), APPS("应用分类与排序"), SCENES("场景规则和已采纳的习惯")
    }
    private val drawer = mapOf("hidden" to 't', "pinned" to 't', "columns" to 'i', "grouped" to 'b',
        "folders" to 't', AppGroupLayout.PREF to 's')
    private val rule = mapOf("" to 's', "_on" to 'b', "_delay" to 'i', "_phone" to 'b',
        "_outside_nav" to 'b', "_time" to 's', "_restore_trip" to 'b', "_slots" to 's')
    private val keys = mapOf(
        "app_drawer_ui" to drawer,
        "home_presentation" to mapOf("scene_clock_hidden" to 't'),
        "scene_tips" to mapOf("patterns" to 't', "board_saved" to 't', "enabled" to 'b'),
        "driving_scenes" to buildMap {
            put("quiet_night", 'b')
            put("paused", 'b')
            for (event in SceneEvent.values()) for ((suffix, kind) in rule) put(event.name + suffix, kind)
        }
    )
    private fun section(group:String) = when (group) {
        "app_drawer_ui" -> Part.APPS
        "home_presentation" -> Part.HOME
        else -> Part.SCENES
    }
    fun valid(group:String, k:String, raw:String): Boolean =
        raw.length in 2..524288 && raw[1] == ':' && keys[group]?.get(k) == raw.first() &&
        (raw.first() != 'b' || raw == "b:true" || raw == "b:false") && ConfigCodec.decodeValue(raw) != null

    fun export(ctx:Context): Map<String,String> = buildMap {
        putAll(Prefs.exportAll(ctx).filterKeys { !it.startsWith("@") })
        for ((group, entries) in PortableSettings.keys) {
            val store = ctx.getSharedPreferences(group,0).all
            put("@$group/!", "b:true")
            for ((key, _) in entries) {
                val data = ConfigCodec.encodeValue(store[key]) ?: continue
                if (valid(group,key,data)) put("@$group/$key",data)
            }
        }
    }

    fun restore(ctx:Context, data:Map<String,String>, choices:Set<Part> = Part.values().toSet(), pause:Boolean=false): Int {
        var count = 0
        val updates = mutableMapOf<String,android.content.SharedPreferences.Editor>()
        for ((group, fields) in keys) {
            if (section(group) !in choices || data["@$group/!"] != "b:true") continue
            val e = ctx.getSharedPreferences(group,0).edit()
            for (key in fields.keys) {
                val raw = data["@$group/$key"]
                if (raw == null) { e.remove(key); continue }
                require(valid(group,key,raw))
                when(val value = ConfigCodec.decodeValue(raw)) {
                    is Boolean -> e.putBoolean(key,value)
                    is String -> e.putString(key,value)
                    is Int -> e.putInt(key, if (key == "columns") value.coerceIn(0,16) else value.coerceIn(0,3600))
                    is Set<*> -> {
                        val items = value.filterIsInstance<String>().filter {
                            when(key) {
                                "board_saved" -> BoardRoutine.decode(it) != null
                                "patterns" -> com.example.carlauncher.scene.ManualPattern.parse(it) != null
                                else -> it.length <= 1024
                            }
                        }
                        e.putStringSet(key,items.toSet())
                    }
                }
                count++
            }
            if (group == "driving_scenes" && pause) e.putBoolean("paused",true)
            if (group == "scene_tips" && pause && data["@driving_scenes/!"] != "b:true")
                throw IllegalArgumentException("缺少配套场景规则")
            updates[group] = e
        }
        if (Part.HOME in choices) count += Prefs.importAll(ctx,data.filterKeys { !it.startsWith("@") })
        updates.values.forEach { check(it.commit()) }
        if ("driving_scenes" in updates) android.os.Handler(android.os.Looper.getMainLooper()).post {
            com.example.carlauncher.scene.SceneAssistant.reloadSettings(ctx.applicationContext)
        }
        return count + updates.size
    }
}
