package com.example.carlauncher.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class AppGroup(
    val id: String,
    val title: String,
    val columns: Int = AUTO,
    val order: List<String> = emptyList()
) {
    val removable get() = id != AppFolder.OTHER.id

    fun span(size: Int, capacity: Int): Int = when (columns) {
        FULL -> capacity
        AUTO -> size.coerceAtLeast(2)
        else -> columns
    }.coerceIn(1, capacity.coerceAtLeast(1))

    companion object {
        const val AUTO = 0
        const val FULL = -1
    }
}

internal data class AppSection(val folder: AppGroup, val apps: List<AppInfo>) {
    fun span(columns: Int) = folder.span(apps.size, columns)
}

/** 只存用户调整过的归属。新安装的应用仍按原有规则分类，改名、排序不改变分类 ID。 */
internal data class AppGroupLayout(
    val groups: List<AppGroup> = AppFolder.entries.map { AppGroup(it.id, it.title) },
    val overrides: Map<String, String> = emptyMap()
) {
    private val byId = groups.associateBy { it.id }

    fun automatic(app: AppInfo): AppGroup =
        byId[AppFolder.detect(app).id] ?: byId.getValue(AppFolder.OTHER.id)

    fun sections(
        visible: List<AppInfo>, pinned: Set<String> = emptySet(), showEmptyCustom: Boolean = false
    ): List<AppSection> {
        val members = visible.groupBy { overrides[it.packageName]?.let(byId::get) ?: automatic(it) }
        return groups.mapNotNull { group ->
            val apps = members[group] ?: if (showEmptyCustom && group.id.startsWith("custom_"))
                emptyList() else return@mapNotNull null
            val rank = group.order.withIndex().associate { it.value to it.index }
            val sorted = if (rank.isEmpty() && pinned.isEmpty()) apps else apps.sortedWith(
                compareByDescending<AppInfo> { it.packageName in pinned }
                    .thenBy { rank[it.packageName] ?: Int.MAX_VALUE }
            )
            AppSection(group, sorted)
        }
    }

    fun nameError(input: String, editing: String? = null): String? {
        val name = input.trim()
        return when {
            name.isEmpty() -> "请输入分类名称"
            name.codePointCount(0, name.length) > 12 -> "分类名称最多 12 个字"
            groups.any { it.id != editing && it.title.equals(name, ignoreCase = true) } -> "已经有这个分类了"
            else -> null
        }
    }

    fun create(name: String): AppGroupLayout {
        if (nameError(name) != null) return this
        val group = AppGroup("custom_" + UUID.randomUUID(), name.trim())
        return copy(groups = listOf(group) + groups)
    }

    private fun update(id: String, change: (AppGroup) -> AppGroup) =
        copy(groups = groups.map { if (it.id == id) change(it) else it })

    fun rename(id: String, name: String) =
        if (nameError(name, id) != null) this else update(id) { it.copy(title = name.trim()) }

    fun resize(id: String, columns: Int) =
        if (columns == AppGroup.AUTO || columns == AppGroup.FULL || columns >= 2)
            update(id) { it.copy(columns = columns) } else this

    fun move(id: String, delta: Int): AppGroupLayout {
        val from = groups.indexOfFirst { it.id == id }
        val to = from + delta
        if (from < 0 || to !in groups.indices) return this
        return copy(groups = groups.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun remove(id: String): AppGroupLayout {
        if (byId[id]?.removable != true) return this
        return copy(groups = groups.filterNot { it.id == id }, overrides = overrides.filterValues { it != id })
    }

    fun assign(pkg: String, target: String?): AppGroupLayout {
        if (pkg.isBlank() || target == overrides[pkg] || (target != null && target !in byId)) return this
        return copy(
            overrides = if (target == null) overrides - pkg else overrides + (pkg to target),
            groups = groups.map {
                if (it.id != target && pkg in it.order) it.copy(order = it.order - pkg) else it
            }
        )
    }

    /** 目标位置是移除原图标后的插入下标。跨组时一次提交归属和排序，永远只保留一份。 */
    fun placeApp(app: AppInfo, destination: AppSection, index: Int, pinned: Set<String>): AppGroupLayout {
        val id = destination.folder.id
        if (id !in byId) return this
        val pkg = app.packageName
        val packages = destination.apps.map { it.packageName }
        val from = packages.indexOf(pkg)
        val reordered = (packages - pkg).toMutableList()
        val split = reordered.count { it in pinned }
        val to = if (pkg in pinned) index.coerceIn(0, split) else index.coerceIn(split, reordered.size)
        if (from == to) return this
        reordered.add(to, pkg)
        val result = if (from >= 0) this else assign(pkg, id)
        return result.update(id) { group ->
            // 隐藏或暂时未安装的应用保留原位置。
            val sequence = reordered.filter { (it in pinned) == (pkg in pinned) }
            val visible = sequence.toSet()
            val next = sequence.iterator()
            val order = (group.order + packages + pkg).distinct().map { if (it in visible) next.next() else it }
            group.copy(order = order)
        }
    }

    fun encode(): String {
        val items = JSONArray()
        groups.forEach {
            items.put(JSONObject().put("id", it.id).put("title", it.title)
                .put("columns", it.columns).put("order", JSONArray(it.order)))
        }
        return JSONObject().put("groups", items).put("overrides", JSONObject(overrides)).toString()
    }

    companion object {
        const val PREF = "group_layout_v1"

        fun restore(raw: String?, legacy: Set<String>): AppGroupLayout {
            if (raw != null) try {
                val root = JSONObject(raw)
                val items = root.getJSONArray("groups")
                val groups = List(items.length()) { index ->
                    val obj = items.getJSONObject(index)
                    val order = obj.optJSONArray("order") ?: JSONArray()
                    val columns = obj.optInt("columns", AppGroup.AUTO)
                    AppGroup(obj.getString("id"), obj.getString("title").trim(),
                        if (columns >= 2 || columns == AppGroup.FULL) columns else AppGroup.AUTO,
                        List(order.length()) { order.getString(it) }.distinct())
                }
                val ids = groups.map { it.id }.toSet()
                require(AppFolder.OTHER.id in ids && ids.size == groups.size)
                require(groups.all { it.id.isNotBlank() && it.title.isNotBlank() })
                val entries = root.getJSONObject("overrides")
                val overrides = buildMap {
                    for (pkg in entries.keys()) {
                        val id = entries.optString(pkg)
                        if (pkg.isNotBlank() && id in ids) put(pkg, id)
                    }
                }
                return AppGroupLayout(groups, overrides)
            } catch (_: org.json.JSONException) {
                // 不完整的配置不能让桌面打不开，回退到旧版手动分类。
            } catch (_: IllegalArgumentException) {
                // 缺少兜底分类、重复 ID。
            }
            return AppGroupLayout(overrides = AppFolder.decode(legacy).mapValues { it.value.id })
        }
    }
}
