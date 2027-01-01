package com.example.carwallpaper

import com.shanye.scene.SceneArchive

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/**
 * 壁纸日夜变化方案。
 *
 * - NATIVE：壁纸自带日夜过渡（例如 Mt. Fuji 的日/黄昏/夜间三层），跟随系统状态即可。
 * - LIGHTING：壁纸本身没有日夜变化，由太阳高度角计算亮度/色温/饱和度做光照模拟。
 * - SCHEDULE：壁纸本身没有日夜变化，由用户为日间、夜间（可选黄昏）分别指定一套壁纸，
 *   系统按当前时段自动切换并在切换时淡出淡入。
 *
 * 时段用 Slot 枚举描述，后续若新增「清晨」「深夜」等状态，只需要扩展 Slot 与
 * resolveSlot 的时段判断，存储格式、界面选择行和渲染切换逻辑都会自动适配。
 */
object DayNight {
    enum class Mode(val key: String, val label: String) {
        NATIVE("native", "自带日夜"),
        LIGHTING("lighting", "光照调色"),
        SCHEDULE("schedule", "日夜切换");

        companion object {
            fun fromKey(key: String?): Mode? = entries.firstOrNull { it.key == key }
        }
    }

    enum class Slot(val key: String, val label: String, val shortLabel: String, val optional: Boolean) {
        DAY("day", "日间壁纸", "日间", false),
        DUSK("dusk", "黄昏壁纸（可选）", "黄昏", true),
        NIGHT("night", "夜间壁纸", "夜间", false),
    }

    data class Plan(
        val mode: Mode,
        val slots: Map<String, String> = emptyMap(),
    ) {
        fun slotRaw(slot: Slot): String = slots[slot.key]?.trim().orEmpty()
    }

    data class ActiveScene(
        val baseKey: String,
        val path: String,
        val mode: Mode,
        val slot: Slot?,
    )

    private const val PREFS = "wallpaper_daynight"
    private const val KEY_PLANS = "plans_json"

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 统一路径：Mt.Fuji 用 special 标识，文件统一绝对路径 */
    fun canonical(ctx: Context, path: String): String {
        val p = path.trim()
        if (p.isEmpty()) return ""
        if (p.startsWith("special:")) return p
        if (p.startsWith("/")) return File(p).absolutePath
        return SceneStore.resolveFile(ctx, p)?.absolutePath ?: p
    }

    fun isAvailable(ctx: Context, path: String): Boolean {
        val key = canonical(ctx, path)
        if (key.isEmpty()) return false
        if (key == LakeScene.PATH) return true
        if (MtFujiScene.isMtFuji(key)) return MtFujiScene.isInstalled(ctx)
        if (key.startsWith("special:")) return false
        val f = File(key)
        return f.isFile && f.length() > 1024
    }

    /**
     * 自带日夜过渡的壁纸：Mt. Fuji 特殊场景、云端清单标注了 dayNight.native 的壁纸包，
     * 或包内场景脚本直接读取 engine.timeOfDay（如宁静沙滩）。后一种即使本地导入或
     * 云端没标 native，也应该按自带日夜运行，避免再叠加光照调色。
     */
    fun supportsNative(ctx: Context, path: String): Boolean {
        val key = canonical(ctx, path)
        if (LakeScene.isLandscape(key)) return true
        val f = File(key)
        if (!f.isFile || f.length() <= 1024) return false
        if (SceneStore.isCloudFile(f) && SceneStore.cloudSupportsNative(ctx, f)) return true
        return SceneArchive.isPackage(key) && SceneCapabilities.usesTimeOfDay(f)
    }

    fun defaultPlan(ctx: Context, path: String): Plan =
        if (supportsNative(ctx, path)) Plan(Mode.NATIVE) else Plan(Mode.LIGHTING)

    @Synchronized
    private fun loadPlans(ctx: Context): MutableMap<String, Plan> {
        val raw = prefs(ctx).getString(KEY_PLANS, null)
        val out = LinkedHashMap<String, Plan>()
        if (raw.isNullOrBlank()) return out
        runCatching {
            val root = JSONObject(raw)
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val o = root.optJSONObject(k) ?: continue
                val mode = Mode.fromKey(o.optString("mode")) ?: continue
                val slotsObj = o.optJSONObject("slots")
                val slots = LinkedHashMap<String, String>()
                if (slotsObj != null) {
                    for (slot in Slot.entries) {
                        val v = slotsObj.optString(slot.key).trim()
                        if (v.isNotEmpty()) slots[slot.key] = v
                    }
                }
                out[k] = Plan(mode, slots)
            }
        }
        return out
    }

    private fun savePlans(ctx: Context, plans: Map<String, Plan>) {
        val root = JSONObject()
        for ((k, plan) in plans) {
            val o = JSONObject()
            o.put("mode", plan.mode.key)
            val slotsObj = JSONObject()
            for ((slotKey, value) in plan.slots) {
                if (value.isNotBlank()) slotsObj.put(slotKey, value)
            }
            o.put("slots", slotsObj)
            root.put(k, o)
        }
        prefs(ctx).edit().putString(KEY_PLANS, root.toString()).apply()
    }

    fun planFor(ctx: Context, path: String): Plan {
        val key = canonical(ctx, path)
        if (supportsNative(ctx, key)) return Plan(Mode.NATIVE)
        val stored = loadPlans(ctx)[key]
        if (stored != null && stored.mode != Mode.NATIVE) {
            return stored.copy(
                slots = stored.slots.mapValues { (slotKey, value) ->
                    if (Slot.entries.any { it.key == slotKey }) canonical(ctx, value) else ""
                }.filterValues { it.isNotBlank() }
            )
        }
        return Plan(Mode.LIGHTING)
    }

    @Synchronized
    fun setPlan(ctx: Context, path: String, plan: Plan) {
        val key = canonical(ctx, path)
        if (key.isEmpty() || supportsNative(ctx, key)) return
        val plans = loadPlans(ctx)
        if (plan.mode == Mode.LIGHTING || plan.mode == Mode.NATIVE) {
            plans.remove(key)
        } else {
            val cleanSlots = LinkedHashMap<String, String>()
            for (slot in Slot.entries) {
                val v = plan.slots[slot.key]?.trim().orEmpty()
                if (v.isNotEmpty()) {
                    val c = canonical(ctx, v)
                    if (c.isNotEmpty()) cleanSlots[slot.key] = c
                }
            }
            plans[key] = Plan(Mode.SCHEDULE, cleanSlots)
        }
        savePlans(ctx, plans)
    }

    @Synchronized
    fun removePlan(ctx: Context, path: String) {
        val key = canonical(ctx, path)
        if (key.isEmpty()) return
        val plans = loadPlans(ctx)
        if (plans.remove(key) != null) savePlans(ctx, plans)
    }

    /** 删除本地壁纸时清掉所有指向它的时段引用及它自己的方案 */
    @Synchronized
    fun removeReferences(ctx: Context, path: String) {
        val key = canonical(ctx, path)
        if (key.isEmpty()) return
        val plans = loadPlans(ctx)
        var changed = plans.remove(key) != null
        for ((planKey, plan) in plans.toList()) {
            val cleaned = plan.slots.filterValues { canonical(ctx, it) != key }
            if (cleaned.size != plan.slots.size) {
                plans[planKey] = plan.copy(slots = cleaned)
                changed = true
            }
        }
        if (changed) savePlans(ctx, plans)
        WallpaperSlideshow.removeReferences(ctx, key)
    }

    /** 当前方案中指定时段配置的有效壁纸路径（未配置或文件已不在则返回 null） */
    fun configuredSlot(ctx: Context, plan: Plan, slot: Slot): String? {
        val raw = plan.slotRaw(slot)
        if (raw.isEmpty()) return null
        val key = canonical(ctx, raw)
        return if (isAvailable(ctx, key)) key else null
    }

    /**
     * 当前应处于哪个时段。日夜总开关（SceneClock.followSystem）关闭时固定 DAY；
     * 开启时按 SceneClock 的太阳高度角/桌面档位判断，状态不可用则回退到固定时段表。
     * 后续新增时段（如清晨）时只需在这里补充判定分支。
     */
    fun resolveSlot(ctx: Context, plan: Plan, nowMs: Long, allowDusk: Boolean = false): Slot {
        if (!SceneClock.followSystem(ctx)) return Slot.DAY
        val hasDusk = allowDusk || configuredSlot(ctx, plan, Slot.DUSK) != null
        val st = runCatching { SceneClock.state(ctx, nowMs) }.getOrNull()
        if (st != null) {
            // nightMix>=0.5 与桌面主题/SceneStateProvider 的夜间判定保持一致
            if (st.nightMix >= 0.5f) return Slot.NIGHT
            if (hasDusk && st.solarElevation < 6f) return Slot.DUSK
            return Slot.DAY
        }
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val minutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return when {
            minutes in 6 * 60 until 17 * 60 -> Slot.DAY
            minutes in 17 * 60 until 19 * 60 -> if (hasDusk) Slot.DUSK else Slot.DAY
            else -> Slot.NIGHT
        }
    }

    /**
     * 解析当前实际应显示的壁纸：幻灯片播放开启且播放列表有可用项时由幻灯片接管，
     * 否则回退到「生效区」的单张/日夜方案；日夜总开关关闭时固定显示日间主壁纸。
     */
    fun resolveActive(ctx: Context, nowMs: Long, systemPreview: Boolean = false): ActiveScene? {
        if (!systemPreview && !SceneStore.isEnabled(ctx)) return null
        val slide = runCatching { WallpaperSlideshow.resolve(ctx, nowMs) }.getOrNull()
        if (slide != null) {
            val base = runCatching { SceneStore.currentKey(ctx) }.getOrNull()
                ?: slide.choice.path
            // 用户明确放进日间/夜间列表的壁纸直接显示原画，不再叠加光照调色；
            // 只有夜间列表为空、夜间沿用日间列表时，才给普通壁纸补一层夜间调色。
            val needsLighting = !slide.choice.native &&
                slide.fallbackToDay && (slide.slot == Slot.NIGHT || slide.slot == Slot.DUSK)
            return ActiveScene(
                baseKey = base,
                path = slide.choice.path,
                mode = if (needsLighting) Mode.LIGHTING else Mode.NATIVE,
                slot = slide.slot,
            )
        }
        val base = runCatching { SceneStore.currentKey(ctx) }.getOrNull() ?: return null
        val plan = planFor(ctx, base)
        if (!SceneClock.followSystem(ctx)) {
            return ActiveScene(base, base, plan.mode, null)
        }
        if (plan.mode == Mode.SCHEDULE) {
            val slot = resolveSlot(ctx, plan, nowMs)
            val chosen = configuredSlot(ctx, plan, slot)
            return ActiveScene(
                baseKey = base,
                path = chosen ?: base,
                mode = Mode.SCHEDULE,
                slot = slot,
            )
        }
        return ActiveScene(base, base, plan.mode, null)
    }

    fun activePathFor(ctx: Context, baseKey: String, plan: Plan, nowMs: Long): String {
        if (!SceneClock.followSystem(ctx)) return baseKey
        if (plan.mode != Mode.SCHEDULE) return baseKey
        val slot = resolveSlot(ctx, plan, nowMs)
        return configuredSlot(ctx, plan, slot) ?: baseKey
    }

    /**
     * 可被车机端直接驱动的原生场景（包内暴露 car_night 属性）的目标夜间权重：
     * 日夜总开关关闭时固定 0（日间），开启时跟随系统主题档位/太阳高度角。
     * 正常为 0..1 之间的渐变值，与桌面卡片/图标的夜间程度一致。
     */
    fun nativeNightFor(ctx: Context, basePath: String, nowMs: Long): Float {
        if (!SceneClock.followSystem(ctx)) return 0f
        val st = runCatching { SceneClock.state(ctx, nowMs) }.getOrNull() ?: return 0f
        return st.nightMix.coerceIn(0f, 1f)
    }

    /**
     * 可被车机端直接驱动的 car_time_of_day（0..1，对应当天 24 小时）目标值：
     * - 日夜总开关关闭：固定日间（12:00 = 0.5）；
     * - 主题强制 LIGHT：日间 0.5；强制 DARK：夜间 0.0；
     * - 主题 AUTO + 跟随系统：使用 SceneClock 的实时/手动时钟（分钟 / 1440），
     *   让场景按真实的清晨/黄昏时刻平滑变化。
     */
    fun nativeTimeFor(ctx: Context, basePath: String, nowMs: Long): Float {
        if (!SceneClock.followSystem(ctx)) return 0.5f
        val theme = SceneClock.themeMode(ctx)
        if (theme == SceneClock.THEME_LIGHT) return 0.5f
        if (theme == SceneClock.THEME_DARK) return 0.0f
        val st = runCatching { SceneClock.state(ctx, nowMs) }.getOrNull() ?: return 0.5f
        return st.minutes.coerceIn(0, 1439) / 1440f
    }

    /** 渲染/预览用调色参数：只有 LIGHTING 方案且开启跟随系统时才做太阳高度角调色 */
    fun gradeFor(ctx: Context, basePath: String, nowMs: Long): FloatArray {
        val identity = floatArrayOf(1f, 1f, 1f, 1f, 1f)
        if (!SceneClock.followSystem(ctx)) return identity
        val plan = planFor(ctx, basePath)
        if (plan.mode != Mode.LIGHTING) return identity
        return lightingGrade(ctx, nowMs)
    }

    /** 按已经解析出的当前壁纸计算调色：手动指定的日/夜及自带日夜壁纸保持原画，仅回退光照方案时调色 */
    fun gradeForActive(ctx: Context, active: ActiveScene?, nowMs: Long): FloatArray {
        val identity = floatArrayOf(1f, 1f, 1f, 1f, 1f)
        if (active == null || !SceneClock.followSystem(ctx)) return identity
        if (active.mode != Mode.LIGHTING) return identity
        return lightingGrade(ctx, nowMs)
    }

    private fun lightingGrade(ctx: Context, nowMs: Long): FloatArray {
        val el = runCatching {
            SceneClock.state(ctx, nowMs).solarElevation
        }.getOrDefault(30f)
        return MountainWallpaperService.gradeForElevation(el)
    }

    /** 正在使用的方案是否引用了某张壁纸（用于删除保护） */
    fun isUsedByActivePlan(ctx: Context, path: String): Boolean {
        if (!SceneStore.isEnabled(ctx)) return false
        val base = runCatching { SceneStore.currentKey(ctx) }.getOrNull() ?: return false
        val target = canonical(ctx, path)
        if (target.isEmpty()) return false
        if (WallpaperSlideshow.config(ctx).enabled && WallpaperSlideshow.containsPath(ctx, target)) return true
        if (canonical(ctx, base) == target) return true
        val plan = planFor(ctx, base)
        if (plan.mode != Mode.SCHEDULE) return false
        return Slot.entries.any { slot ->
            val v = plan.slotRaw(slot)
            v.isNotEmpty() && canonical(ctx, v) == target
        }
    }

    fun titleFor(ctx: Context, path: String): String {
        val key = canonical(ctx, path)
        if (key == LakeScene.PATH) return LakeScene.TITLE
        if (MtFujiScene.isMtFuji(key)) return MtFujiScene.TITLE
        val f = File(key)
        return if (f.isFile) SceneStore.localTitle(ctx, f) else key
    }

    /** 可选壁纸列表包含内置风景、已安装的富士山和本地场景。 */
    fun availableChoices(ctx: Context): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        out.add(LakeScene.TITLE to LakeScene.PATH)
        if (MtFujiScene.isInstalled(ctx)) {
            out.add(MtFujiScene.TITLE to MtFujiScene.PATH)
        }
        for (f in SceneStore.importedFiles(ctx) + StudioScenes.list(ctx)) {
            out.add(SceneStore.localTitle(ctx, f) to f.absolutePath)
        }
        return out
    }

    fun modeBadge(ctx: Context, path: String): String {
        if (!SceneClock.followSystem(ctx)) return "日夜已关闭"
        val key = canonical(ctx, path)
        val base = runCatching { SceneStore.currentKey(ctx) }.getOrNull()?.let { canonical(ctx, it) }
        if (base != null && base != key) {
            val basePlan = planFor(ctx, base)
            if (basePlan.mode == Mode.SCHEDULE) {
                val night = basePlan.slotRaw(Slot.NIGHT)
                if (night.isNotBlank() && canonical(ctx, night) == key) return "夜间壁纸"
                val dusk = basePlan.slotRaw(Slot.DUSK)
                if (dusk.isNotBlank() && canonical(ctx, dusk) == key) return "黄昏壁纸"
            }
        }
        val plan = planFor(ctx, path)
        return when (plan.mode) {
            Mode.NATIVE -> "自带日夜"
            Mode.LIGHTING -> "光照调色"
            Mode.SCHEDULE -> {
                val slot = resolveSlot(ctx, plan, System.currentTimeMillis())
                "日夜切换 · ${slot.shortLabel}"
            }
        }
    }

    }
