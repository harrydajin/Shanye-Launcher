package com.example.carwallpaper

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 壁纸幻灯片播放。
 *
 * 四组播放列表：
 * - SHARED：只放「自带日夜」壁纸（Mt.Fuji、原生日夜场景、已适配 car_night/car_time_of_day 的包），
 *   无需区分日/夜，日间与夜间都会参与轮播。
 * - DAY：普通壁纸的日间播放列表。
 * - DUSK：普通壁纸的黄昏播放列表；留空时黄昏沿用日间列表（并按黄昏光照调色）。
 * - NIGHT：普通壁纸的夜间播放列表；留空时夜间沿用日间列表（并按光照调色）。
 *
 * 同一张壁纸可以同时出现在多个列表里（例如日间、黄昏都排它），
 * 只要求单个列表内部不重复。
 *
 * 顺序播放按列表顺序循环；随机播放由「锚点时间 + 间隔 + 种子」确定性地算出当前项，
 * 因此管理页、渲染线程、进程重启后看到的是同一张壁纸，且不会连续重复同一张。
 */
object WallpaperSlideshow {
    enum class Order(val key: String, val label: String) {
        SEQUENTIAL("sequential", "顺序"),
        RANDOM("random", "随机");

        companion object {
            fun fromKey(key: String?): Order = entries.firstOrNull { it.key == key } ?: SEQUENTIAL
        }
    }

    enum class Lane(val key: String, val label: String, val hint: String) {
        SHARED("shared", "日夜通用", "自带日夜 · 全天参与"),
        DAY("day", "日间列表", "普通壁纸 · 日间轮播"),
        DUSK("dusk", "黄昏列表", "留空沿用日间列表"),
        NIGHT("night", "夜间列表", "留空沿用日间列表");

        companion object {
            fun fromKey(key: String?): Lane? = entries.firstOrNull { it.key == key }
        }
    }

    enum class AddResult { ADDED, DUPLICATE, FULL, WRONG_LANE, UNAVAILABLE }

    data class Config(
        val enabled: Boolean = false,
        val order: Order = Order.SEQUENTIAL,
        val intervalSec: Int = 30,
        val shared: List<String> = emptyList(),
        val day: List<String> = emptyList(),
        val dusk: List<String> = emptyList(),
        val night: List<String> = emptyList(),
        val anchorMs: Long = 0L,
        val seed: Long = 0L,
    ) {
        fun lanes(lane: Lane): List<String> = when (lane) {
            Lane.SHARED -> shared
            Lane.DAY -> day
            Lane.DUSK -> dusk
            Lane.NIGHT -> night
        }
    }

    data class Choice(
        val path: String,
        val title: String,
        val lane: Lane,
        val native: Boolean,
        val index: Int,
        val total: Int,
    )

    data class Resolved(
        val choice: Choice,
        val slot: DayNight.Slot,
        val order: Order,
        val intervalSec: Int,
        val fallbackToDay: Boolean,
        val followSystem: Boolean,
        val anchorMs: Long,
        val nextChangeMs: Long,
    )

    private data class Candidate(val path: String, val lane: Lane, val native: Boolean)

    private const val PREFS = "wallpaper_slideshow"
    private const val KEY_CONFIG = "config_json"
    private const val KEY_CONFIG_PREV = "config_json_prev"
    // 记录当前时间片实际展示的壁纸：日夜时段切换时，只要它仍在新时段候选池里
    // （日夜通用，或同一张同时放进日/夜列表），就继续保留，不因主题切换被换掉。
    private const val KEY_PLAY_TICK = "play_tick"
    private const val KEY_PLAY_SLOT = "play_slot"
    private const val KEY_PLAY_PATH = "play_path"
    private const val KEY_PLAY_LANE = "play_lane"
    private const val KEY_MANUAL_START = "play_manual_start"
    private const val KEY_HISTORY = "play_history"
    internal const val CONFIG_SCHEMA = 1
    private const val MAX_PER_LANE = 24
    const val MIN_INTERVAL_SEC = 10
    const val MAX_INTERVAL_SEC = 86400
    val INTERVAL_CHOICES = intArrayOf(
        10, 30, 60, 300, 600,
        1800, 3600, 10800, 21600, 43200, 86400
    )

    @Volatile
    private var cacheRaw: String? = null

    @Volatile
    private var cacheConfig: Config? = null

    internal data class PlayState(
        val tick: Long,
        val slotKey: String,
        val path: String,
        val laneKey: String,
        val manualStart: Long = 0L,
        val history: List<String> = emptyList(),
    )

    private var stateLoaded = false
    private var cachedState: PlayState? = null

    private fun loadState(ctx: Context): PlayState? {
        if (!stateLoaded) {
            val sp = prefs(ctx)
            val tick = sp.getLong(KEY_PLAY_TICK, -1L)
            val slot = sp.getString(KEY_PLAY_SLOT, null).orEmpty()
            val path = sp.getString(KEY_PLAY_PATH, null).orEmpty()
            cachedState = if (tick >= 0L && slot.isNotEmpty() && path.isNotEmpty()) {
                val history = runCatching {
                    val a = JSONArray(sp.getString(KEY_HISTORY, "[]") ?: "[]")
                    List(a.length().coerceAtMost(12)) { a.optString(it) }
                }.getOrDefault(emptyList())
                PlayState(tick, slot, path, sp.getString(KEY_PLAY_LANE, null).orEmpty(),
                    sp.getLong(KEY_MANUAL_START, 0L), history)
            } else {
                null
            }
            stateLoaded = true
        }
        return cachedState
    }

    private fun storeState(ctx: Context, state: PlayState) {
        if (cachedState == state) return
        cachedState = state
        stateLoaded = true
        prefs(ctx).edit()
            .putLong(KEY_PLAY_TICK, state.tick)
            .putString(KEY_PLAY_SLOT, state.slotKey)
            .putString(KEY_PLAY_PATH, state.path)
            .putString(KEY_PLAY_LANE, state.laneKey)
            .putLong(KEY_MANUAL_START, state.manualStart)
            .putString(KEY_HISTORY, JSONArray(state.history).toString())
            .apply()
    }

    /** 配置被修改（列表/排序/间隔/开关）后清掉当前展示记录，让新配置从新一轮开始 */
    private fun clearState(ctx: Context) {
        cachedState = null
        stateLoaded = true
        prefs(ctx).edit()
            .remove(KEY_PLAY_TICK)
            .remove(KEY_PLAY_SLOT)
            .remove(KEY_PLAY_PATH)
            .remove(KEY_PLAY_LANE)
            .remove(KEY_MANUAL_START)
            .remove(KEY_HISTORY)
            .apply()
    }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun config(ctx: Context): Config {
        val sp = prefs(ctx)
        val raw = sp.getString(KEY_CONFIG, null) ?: ""
        val cached = cacheConfig
        if (cached != null && cacheRaw == raw) return cached
        synchronized(this) {
            val raw2 = sp.getString(KEY_CONFIG, null) ?: ""
            val again = cacheConfig
            if (again != null && cacheRaw == raw2) return again
            val parsed = parseConfig(raw2)
            if (parsed == null) {
                // 损坏或来自更新版本：原文留档，能回退到上一份有效配置就回退，否则回默认
                val cfg = sanitize(ctx, recoverCorrupt(ctx, raw2))
                save(ctx, cfg)
                return cfg
            }
            val sanitized = sanitize(ctx, parsed.config)
            if (sanitized != parsed.config || parsed.schema < CONFIG_SCHEMA) {
                // 顺手把旧 schema（没有 schema 字段）的配置重写成当前格式
                save(ctx, sanitized)
                return sanitized
            }
            cacheRaw = raw2
            cacheConfig = sanitized
            return sanitized
        }
    }

    private fun recoverCorrupt(ctx: Context, raw: String): Config {
        runCatching {
            java.io.File(ctx.filesDir, "slideshow_config.corrupt.json").writeText(raw)
        }
        val prevRaw = prefs(ctx).getString(KEY_CONFIG_PREV, null).orEmpty()
        return parseConfig(prevRaw)?.config ?: Config()
    }

    /**
     * 同一张壁纸可以出现在多个播放列表（例如日间和黄昏都用同一张），
     * 但单个列表内部不允许重复；旧配置若同一列表里有重复，保留首次出现。
     */
    private fun sanitize(ctx: Context, cfg: Config): Config {
        fun clean(list: List<String>): List<String> {
            val seen = HashSet<String>()
            val out = ArrayList<String>(list.size)
            for (raw in list) {
                val canon = DayNight.canonical(ctx, raw)
                if (canon.isNotEmpty() && seen.add(canon)) out.add(raw)
            }
            return out
        }
        val shared = clean(cfg.shared)
        val day = clean(cfg.day)
        val dusk = clean(cfg.dusk)
        val night = clean(cfg.night)
        return if (shared.size == cfg.shared.size && day.size == cfg.day.size &&
            dusk.size == cfg.dusk.size && night.size == cfg.night.size
        ) {
            cfg
        } else {
            cfg.copy(shared = shared, day = day, dusk = dusk, night = night)
        }
    }

    internal data class ParsedConfig(val schema: Int, val config: Config)

    /**
     * 纯解析：损坏的 JSON 或来自更新 schema 的配置返回 null，由 [config] 走
     * 留档 + 回退上一份/默认；空白配置按默认处理。
     */
    internal fun parseConfig(raw: String): ParsedConfig? {
        if (raw.isBlank()) return ParsedConfig(CONFIG_SCHEMA, Config())
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val schema = o.optInt("schema", 0)
        if (schema > CONFIG_SCHEMA) return null
        val cfg = runCatching {
            fun readList(name: String): List<String> {
                val arr = o.optJSONArray(name) ?: return emptyList()
                val out = ArrayList<String>()
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty() && v !in out) out.add(v)
                }
                return out
            }
            Config(
                enabled = o.optBoolean("enabled", false),
                order = Order.fromKey(o.optString("order")),
                intervalSec = o.optInt("interval_sec", 30)
                    .coerceIn(MIN_INTERVAL_SEC, MAX_INTERVAL_SEC),
                shared = readList("shared"),
                day = readList("day"),
                dusk = readList("dusk"),
                night = readList("night"),
                anchorMs = o.optLong("anchor_ms", 0L),
                seed = o.optLong("seed", 0L),
            )
        }.getOrNull() ?: return null
        return ParsedConfig(schema, cfg)
    }

    internal fun encodeConfig(cfg: Config): String = JSONObject().apply {
        put("schema", CONFIG_SCHEMA)
        put("enabled", cfg.enabled)
        put("order", cfg.order.key)
        put("interval_sec", cfg.intervalSec)
        put("shared", JSONArray(cfg.shared))
        put("day", JSONArray(cfg.day))
        put("dusk", JSONArray(cfg.dusk))
        put("night", JSONArray(cfg.night))
        put("anchor_ms", cfg.anchorMs)
        put("seed", cfg.seed)
    }.toString()

    @Synchronized
    private fun save(ctx: Context, cfg: Config) {
        val sp = prefs(ctx)
        val raw = encodeConfig(cfg)
        val old = sp.getString(KEY_CONFIG, null).orEmpty()
        val editor = sp.edit().putString(KEY_CONFIG, raw)
        // 只把"能解析的上一份"留作回退，损坏的原文已经有单独的 corrupt 文件
        if (old.isNotBlank() && old != raw && parseConfig(old) != null) {
            editor.putString(KEY_CONFIG_PREV, old)
        }
        editor.apply()
        cacheRaw = raw
        cacheConfig = cfg
        clearState(ctx)
    }

    /** 配置变化后重置计时锚点，让新列表从第一项（顺序）或新一轮随机开始 */
    private fun touch(cfg: Config): Config {
        val now = System.currentTimeMillis()
        val seed = if (cfg.seed == 0L) now * 2654435761L + 17L else cfg.seed
        return cfg.copy(anchorMs = now, seed = seed)
    }

    fun setEnabled(ctx: Context, enabled: Boolean) {
        val cfg = config(ctx)
        if (cfg.enabled == enabled) return
        save(ctx, touch(cfg.copy(enabled = enabled)))
    }

    fun setOrder(ctx: Context, order: Order) {
        val cfg = config(ctx)
        if (cfg.order == order) return
        val now = System.currentTimeMillis()
        val seed = if (order == Order.RANDOM) now * 1103515245L + 12345L else cfg.seed
        save(ctx, cfg.copy(order = order, anchorMs = now, seed = seed))
    }

    fun setInterval(ctx: Context, seconds: Int) {
        val cfg = config(ctx)
        val sec = seconds.coerceIn(MIN_INTERVAL_SEC, MAX_INTERVAL_SEC)
        if (cfg.intervalSec == sec) return
        save(ctx, touch(cfg.copy(intervalSec = sec)))
    }

    fun add(ctx: Context, lane: Lane, path: String): AddResult {
        val canon = DayNight.canonical(ctx, path)
        if (canon.isEmpty() || !DayNight.isAvailable(ctx, canon)) return AddResult.UNAVAILABLE
        val native = DayNight.supportsNative(ctx, canon)
        if (native && lane != Lane.SHARED) return AddResult.WRONG_LANE
        if (!native && lane == Lane.SHARED) return AddResult.WRONG_LANE
        val cfg = config(ctx)
        val old = cfg.lanes(lane)
        if (old.any { DayNight.canonical(ctx, it) == canon }) return AddResult.DUPLICATE
        if (old.size >= MAX_PER_LANE) return AddResult.FULL
        val updated = old + canon
        val next = cfg.copyLane(lane, updated)
        save(ctx, touch(next))
        return AddResult.ADDED
    }

    fun remove(ctx: Context, lane: Lane, path: String) {
        val canon = DayNight.canonical(ctx, path)
        val cfg = config(ctx)
        val old = cfg.lanes(lane)
        val updated = old.filter { DayNight.canonical(ctx, it) != canon }
        if (updated.size == old.size) return
        val next = cfg.copyLane(lane, updated)
        save(ctx, touch(next))
    }

    fun move(ctx: Context, lane: Lane, path: String, delta: Int) {
        val canon = DayNight.canonical(ctx, path)
        val cfg = config(ctx)
        val old = cfg.lanes(lane).toMutableList()
        val idx = old.indexOfFirst { DayNight.canonical(ctx, it) == canon }
        if (idx < 0) return
        val to = idx + delta
        if (to !in old.indices || to == idx) return
        val tmp = old[idx]
        old[idx] = old[to]
        old[to] = tmp
        val next = cfg.copyLane(lane, old)
        save(ctx, touch(next))
    }

    /** 把一张壁纸移动到列表的指定插入位置（插入位置按移动前的列表计算，0..size）。 */
    fun moveTo(ctx: Context, lane: Lane, path: String, insertIndex: Int): Boolean {
        val canon = DayNight.canonical(ctx, path)
        val cfg = config(ctx)
        val old = cfg.lanes(lane).toMutableList()
        val from = old.indexOfFirst { DayNight.canonical(ctx, it) == canon }
        if (from < 0) return false
        val rawTo = insertIndex.coerceIn(0, old.size)
        val item = old.removeAt(from)
        val to = (if (rawTo > from) rawTo - 1 else rawTo).coerceIn(0, old.size)
        old.add(to, item)
        val updated = cfg.lanes(lane)
        if (old == updated) return false
        val next = cfg.copyLane(lane, old)
        save(ctx, touch(next))
        return true
    }

    /**
     * 把壁纸从一个播放列表移动到另一个播放列表的指定位置。
     * 日间/黄昏/夜间之间可以互拖；日夜通用只接受自带日夜壁纸。
     * 跨列拖动是「转移」：原列表移除、目标列表插入；若目标列表已有同一张，
     * 则只把原列表里的那份去掉（相当于合并）。同一张壁纸仍可通过「加入列表」
     * 同时存在于多个列表。
     */
    fun moveBetween(
        ctx: Context,
        from: Lane,
        to: Lane,
        path: String,
        insertIndex: Int,
    ): Boolean {
        if (from == to) return moveTo(ctx, to, path, insertIndex)
        val canon = DayNight.canonical(ctx, path)
        if (canon.isEmpty()) return false
        val native = DayNight.supportsNative(ctx, canon)
        if (to == Lane.SHARED && !native) return false
        if (to != Lane.SHARED && native) return false
        val cfg = config(ctx)
        val fromOld = cfg.lanes(from)
        val fromIdx = fromOld.indexOfFirst { DayNight.canonical(ctx, it) == canon }
        if (fromIdx < 0) return false
        val targetOld = cfg.lanes(to)
        val targetIdx = targetOld.indexOfFirst { DayNight.canonical(ctx, it) == canon }
        if (targetIdx >= 0) {
            val fromList = fromOld.toMutableList().also { it.removeAt(fromIdx) }
            val next = cfg.copyLane(from, fromList)
            save(ctx, touch(next))
            return true
        }
        if (targetOld.size >= MAX_PER_LANE) return false
        val fromList = fromOld.toMutableList().also { it.removeAt(fromIdx) }
        val targetList = targetOld.toMutableList()
        val at = insertIndex.coerceIn(0, targetList.size)
        targetList.add(at, canon)
        val next = cfg.copyLane(from, fromList).copyLane(to, targetList)
        save(ctx, touch(next))
        return true
    }

    private fun Config.copyLane(lane: Lane, list: List<String>): Config = when (lane) {
        Lane.SHARED -> copy(shared = list)
        Lane.DAY -> copy(day = list)
        Lane.DUSK -> copy(dusk = list)
        Lane.NIGHT -> copy(night = list)
    }

    @Synchronized
    fun removeReferences(ctx: Context, path: String) {
        val canon = DayNight.canonical(ctx, path)
        if (canon.isEmpty()) return
        val cfg = config(ctx)
        val shared = cfg.shared.filter { DayNight.canonical(ctx, it) != canon }
        val day = cfg.day.filter { DayNight.canonical(ctx, it) != canon }
        val dusk = cfg.dusk.filter { DayNight.canonical(ctx, it) != canon }
        val night = cfg.night.filter { DayNight.canonical(ctx, it) != canon }
        if (shared.size == cfg.shared.size && day.size == cfg.day.size &&
            dusk.size == cfg.dusk.size && night.size == cfg.night.size
        ) return
        save(ctx, touch(cfg.copy(shared = shared, day = day, dusk = dusk, night = night)))
    }

    fun containsPath(ctx: Context, path: String): Boolean {
        val canon = DayNight.canonical(ctx, path)
        if (canon.isEmpty()) return false
        val cfg = config(ctx)
        return (cfg.shared + cfg.day + cfg.dusk + cfg.night).any { DayNight.canonical(ctx, it) == canon }
    }

    /**
     * 计算此刻幻灯片应显示的壁纸。未开启或没有任何可用候选时返回 null，
     * 由调用方回退到「生效区」的单张/日夜方案。
     */
    @Synchronized
    fun resolve(ctx: Context, nowMs: Long): Resolved? = resolveLocked(ctx, nowMs, 0)

    enum class StepResult { CHANGED, DISABLED, EMPTY, SINGLE }

    @Synchronized
    fun step(ctx: Context, previous: Boolean): StepResult {
        if (!config(ctx).enabled) return StepResult.DISABLED
        val result = resolveLocked(ctx, System.currentTimeMillis(), if (previous) -1 else 1)
            ?: return StepResult.EMPTY
        return if (result.choice.total < 2) StepResult.SINGLE else StepResult.CHANGED
    }

    private fun resolveLocked(ctx: Context, nowMs: Long, step: Int): Resolved? {
        val cfg = config(ctx)
        if (!cfg.enabled) return null
        val follow = SceneClock.followSystem(ctx)
        // followSystem 关闭时 DayNight.resolveSlot 固定返回 DAY
        val slot = DayNight.resolveSlot(ctx, DayNight.Plan(DayNight.Mode.LIGHTING), nowMs, allowDusk = true)

        val shared = cfg.shared.mapNotNull { raw ->
            val canon = DayNight.canonical(ctx, raw)
            if (canon.isNotEmpty() && DayNight.isAvailable(ctx, canon) &&
                DayNight.supportsNative(ctx, canon)
            ) Candidate(canon, Lane.SHARED, true) else null
        }.distinctBy { it.path }

        val day = cfg.day.mapNotNull { raw ->
            val canon = DayNight.canonical(ctx, raw)
            if (canon.isNotEmpty() && DayNight.isAvailable(ctx, canon) &&
                !DayNight.supportsNative(ctx, canon)
            ) Candidate(canon, Lane.DAY, false) else null
        }.distinctBy { it.path }

        val dusk = cfg.dusk.mapNotNull { raw ->
            val canon = DayNight.canonical(ctx, raw)
            if (canon.isNotEmpty() && DayNight.isAvailable(ctx, canon) &&
                !DayNight.supportsNative(ctx, canon)
            ) Candidate(canon, Lane.DUSK, false) else null
        }.distinctBy { it.path }

        val night = cfg.night.mapNotNull { raw ->
            val canon = DayNight.canonical(ctx, raw)
            if (canon.isNotEmpty() && DayNight.isAvailable(ctx, canon) &&
                !DayNight.supportsNative(ctx, canon)
            ) Candidate(canon, Lane.NIGHT, false) else null
        }.distinctBy { it.path }

        val primary = when (slot) {
            DayNight.Slot.NIGHT -> night
            DayNight.Slot.DUSK -> dusk
            else -> day
        }
        var fallbackToDay = false
        val pool = when {
            primary.isNotEmpty() -> primary + shared
            (slot == DayNight.Slot.NIGHT || slot == DayNight.Slot.DUSK) && day.isNotEmpty() -> {
                fallbackToDay = true
                day + shared
            }
            else -> shared
        }
        if (pool.isEmpty()) return null

        val intervalMs = cfg.intervalSec.coerceIn(MIN_INTERVAL_SEC, MAX_INTERVAL_SEC) * 1000L
        val state = select(cfg, pool.map { it.path }, slot.key, loadState(ctx), nowMs, intervalMs, step)
        val idx = pool.indexOfFirst { it.path == state.path }
        val c = pool[idx]
        if (step == 0 || pool.size > 1) storeState(ctx, state.copy(laneKey = c.lane.key))
        val anchor = state.manualStart.takeIf { it > 0L } ?: cfg.anchorMs.coerceAtLeast(0L)
        return Resolved(
            choice = Choice(
                path = c.path,
                title = DayNight.titleFor(ctx, c.path),
                lane = c.lane,
                native = c.native,
                index = idx,
                total = pool.size,
            ),
            slot = slot,
            order = cfg.order,
            intervalSec = cfg.intervalSec,
            fallbackToDay = fallbackToDay,
            followSystem = follow,
            anchorMs = anchor,
            nextChangeMs = anchor + (state.tick + 1) * intervalMs,
        )
    }

    // 手动切换只移动播放位置，不改列表、日夜策略或间隔。渲染线程和管理页共用此游标。
    internal fun select(
        cfg: Config, pool: List<String>, slot: String, prev: PlayState?,
        nowMs: Long, intervalMs: Long, step: Int
    ): PlayState {
        val start = prev?.manualStart ?: 0L
        val anchor = if (start > 0L) start else cfg.anchorMs.coerceAtLeast(0L)
        val tick = (nowMs - anchor).coerceAtLeast(0L) / intervalMs
        val current = prev?.let { pool.indexOf(it.path) } ?: -1
        val manual = step != 0 && pool.size > 1
        // 跨过自动切换边界时，仍以用户实际看到的画面为起点，避免一次跳两张。
        val base = when {
            current >= 0 && (manual || prev?.tick == tick) -> current
            current >= 0 && start > 0L && cfg.order == Order.SEQUENTIAL && prev != null && tick > prev.tick ->
                (current + ((tick - prev.tick) % pool.size).toInt()) % pool.size
            else -> pickIndexSticky(cfg.order, cfg.seed xor start, tick, slot, pool, prev?.tick, prev?.path)
        }
        if (!manual && prev != null && prev.tick == tick && prev.slotKey == slot && current == base) return prev
        var history = prev?.history.orEmpty()
        val index = when {
            !manual -> base
            cfg.order == Order.SEQUENTIAL -> (base + step + pool.size) % pool.size
            step < 0 -> {
                val last = history.indexOfLast { it in pool && it != pool[base] }
                if (last < 0) (base + pool.size - 1) % pool.size else {
                    val back = pool.indexOf(history[last])
                    history = history.take(last)
                    back
                }
            }
            else -> {
                val random = randomIdx(cfg.seed xor nowMs, tick, slot, pool.size - 1)
                if (random >= base) random + 1 else random
            }
        }
        if (cfg.order == Order.RANDOM && step >= 0) {
            val from = if (manual) pool[base] else prev?.path
            if (from != null && from != pool[index]) history = (history + from).takeLast(12)
        }
        return PlayState(if (manual) 0L else tick, slot, pool[index], "", if (manual) nowMs else start, history)
    }

    fun hasPlayable(ctx: Context): Boolean =
        runCatching { resolve(ctx, System.currentTimeMillis()) != null }.getOrDefault(false)

    private class PickCursor(
        val seed: Long,
        val salt: String,
        val size: Int,
        var tick: Long,
        var value: Int,
    )

    private var pickCursor: PickCursor? = null

    /**
     * 顺序/随机的选片规则（纯逻辑，供 resolve 与单测共用）。
     *
     * 随机模式用上一时间片真正返回的结果来避开连播：之前只和原始随机值比，
     * 上一片自己顺延过时仍可能和这一片撞上（单测抓到的）。时间片每次只 +1，
     * 用游标记住上一次结果即可 O(1) 推进；跳变时才从头重放。
     */
    @Synchronized
    internal fun pickIndex(order: Order, seed: Long, tick: Long, slotKey: String, size: Int): Int {
        if (size <= 1) return 0
        if (order == Order.SEQUENTIAL) return (((tick % size) + size) % size).toInt()
        val t = tick.coerceAtLeast(0L)
        val c = pickCursor
        if (c != null && c.seed == seed && c.salt == slotKey && c.size == size && c.tick <= t) {
            var at = c.tick
            var prev = c.value
            while (at < t) {
                at++
                val raw = randomIdx(seed, at, slotKey, size)
                prev = if (raw == prev) (raw + 1) % size else raw
            }
            pickCursor = PickCursor(seed, slotKey, size, at, prev)
            return prev
        }
        // 从头重放；正常情况下 tick 很小（刚改配置/进程刚起），不会成为热点
        var prev = randomIdx(seed, 0L, slotKey, size)
        var at = 0L
        while (at < t) {
            at++
            val raw = randomIdx(seed, at, slotKey, size)
            prev = if (raw == prev) (raw + 1) % size else raw
        }
        pickCursor = PickCursor(seed, slotKey, size, at, prev)
        return prev
    }

    /**
     * 带“当前展示保留”的选片：
     * - 同一时间片内日夜时段变化（例如手动切浅色/深色主题）时，若当前壁纸仍在新的
     *   候选池里（日夜通用、或同时放进多个列表），继续保留它，不重新随机；
     * - 跨到下一时间片才按顺序/随机正常轮播，并避免和上一时间片连续同一张。
     */
    internal fun pickIndexSticky(
        order: Order,
        seed: Long,
        tick: Long,
        slotKey: String,
        pool: List<String>,
        prevTick: Long?,
        prevPath: String?,
    ): Int {
        if (pool.isEmpty()) return -1
        if (prevTick != null && prevTick == tick && !prevPath.isNullOrEmpty()) {
            val keep = pool.indexOf(prevPath)
            if (keep >= 0) return keep
        }
        var idx = pickIndex(order, seed, tick, slotKey, pool.size)
        if (!prevPath.isNullOrEmpty() && pool.size > 1 && pool[idx] == prevPath) {
            idx = (idx + 1) % pool.size
        }
        return idx
    }

    /** 与当前时间片绑定的确定性伪随机，避免渲染线程和界面各自算出不同结果 */
    private fun randomIdx(seed: Long, tick: Long, salt: String, size: Int): Int {
        var s = seed xor
            (tick * -7046029254386353131L) xor
            (salt.hashCode().toLong() * 31L) xor
            size.toLong()
        s = (s xor (s ushr 30)) * -4658895280553007687L
        s = (s xor (s ushr 27)) * -7723592293110705685L
        s = s xor (s ushr 31)
        return (((s ushr 1) % size.toLong()).toInt())
    }
}