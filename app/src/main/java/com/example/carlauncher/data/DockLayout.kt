package com.example.carlauncher.data

import android.content.Context

/**
 * 底栏一格的身份。
 *
 * 底栏不再分成"常用应用 / 常驻页 / 工具"三块写死的代码，而是一条可以任意
 * 排序的格子表：每个格子要么是一个应用（[APP]，带包名），要么是某个常驻页，
 * 要么是一个直接动作（返回、关屏、日夜、音量、后台应用）。顺序、分区都存进
 * 本地，用户拖一次就换一次。
 */
enum class DockKind {
    APP, HOME, MUSIC, APPS, SETTINGS,
    /** 返回上一级 */
    BACK,
    /** 音量加 / 减 */
    VOLUP, VOLDN,
    /** 关屏 */
    SCREEN,
    /** 日夜切换 */
    NIGHT,
    /** 运行中的应用 */
    RUNNING,
}

/**
 * 格子所在的"段"。
 *
 * 段不是给用户看的分类，而是排版规则：三段从左到右挨着排，哪一段在左边就贴
 * 左、在最右就贴右、夹在中间就绕栏的水平中线居中。段的左右次序可以整体调换
 * （见 [DockLayout.swapZones]）。
 */
enum class DockZone { LEAD, CENTER, TRAIL }

data class DockSlot(
    val kind: DockKind,
    val pkg: String = "",
    val zone: DockZone = DockLayout.defaultZone(kind)
) {
    /** 稳定 id：拖拽、动画、去重都靠它 */
    val id: String
        get() = if (kind == DockKind.APP) "app:$pkg" else kind.name.lowercase()

    /**
     * 能不能被移出底栏。
     *
     * 所有格子都能删：常驻页删掉以后从「添加 Dock → 功能」里再拿回来，
     * 位置按它自己的默认段。
     */
    val removable: Boolean
        get() = true
}

/**
 * 底栏布局：一条 [DockSlot] 序列 + 三段的左右次序 + 读写。
 *
 * 存成一行字符串（`kind|pkg|zone;...`），不引 JSON：这玩意儿就十来个格子，
 * 用不着为它多一套序列化。解析失败就整条丢掉走默认，不会把桌面卡死。
 */
object DockLayout {

    /** 一段能摆多少格：1280 宽上再挤就顶到中间那组了 */
    const val MAX_SLOTS = 9

    private const val KEY = "dock_layout"

    /** 默认次序：应用在左、常驻键居中、工具在右 */
    val DEFAULT_ORDER: List<DockZone> = listOf(DockZone.LEAD, DockZone.CENTER, DockZone.TRAIL)

    fun defaultZone(kind: DockKind): DockZone = when (kind) {
        DockKind.APP -> DockZone.LEAD
        DockKind.HOME, DockKind.MUSIC, DockKind.APPS -> DockZone.CENTER
        DockKind.SETTINGS, DockKind.BACK, DockKind.VOLUP, DockKind.VOLDN,
        DockKind.SCREEN, DockKind.NIGHT, DockKind.RUNNING -> DockZone.TRAIL
    }

    fun slot(kind: DockKind, pkg: String = ""): DockSlot =
        DockSlot(kind, pkg, defaultZone(kind))

    // ---------------------------------------------------------------- 读写

    fun load(ctx: Context): List<DockSlot> {
        val raw = Prefs.dockLayoutRaw(ctx)
        if (raw.isNotBlank()) {
            val list = decode(raw)
            if (list.isNotEmpty()) {
                // 老版本存过已移除的 MIC 槽位：解析时忽略，顺手把清理后的布局写回去
                if (encode(list) != raw) save(ctx, list)
                return list
            }
        }
        val def = defaultOf(ctx)
        save(ctx, def)
        return def
    }

    fun save(ctx: Context, list: List<DockSlot>) {
        val clean = sanitize(list)
        Prefs.setDockLayoutRaw(ctx, encode(clean))
        // 老的"常用应用"键继续跟着写：备份、恢复、别的入口都还在读它
        Prefs.setDockFavorites(ctx, clean.filter { it.kind == DockKind.APP }.map { it.pkg })
    }

    /** 三段的左右次序；坏数据/缺段都补齐成默认 */
    fun loadOrder(ctx: Context): List<DockZone> {
        val raw = Prefs.dockZoneOrderRaw(ctx)
        if (raw.isBlank()) return DEFAULT_ORDER
        val parsed = raw.split(',').mapNotNull { z ->
            runCatching { DockZone.valueOf(z.trim()) }.getOrNull()
        }.distinct()
        if (parsed.size != DockZone.values().size) return DEFAULT_ORDER
        return parsed
    }

    fun saveOrder(ctx: Context, order: List<DockZone>) {
        val clean = if (order.distinct().size == DockZone.values().size) order else DEFAULT_ORDER
        Prefs.setDockZoneOrderRaw(ctx, clean.joinToString(",") { it.name })
    }

    /** 两段互换左右位置；同一段、非法值都原样返回 */
    fun swapZones(order: List<DockZone>, a: DockZone, b: DockZone): List<DockZone> {
        if (a == b) return order
        val ia = order.indexOf(a)
        val ib = order.indexOf(b)
        if (ia < 0 || ib < 0) return order
        return order.toMutableList().also {
            it[ia] = b
            it[ib] = a
        }
    }

    /**
     * 第一次开机 / 老版本升级上来：把原来那份「常用应用 + 三枚常驻键」拼成一条表，
     * 老用户的观感不变，之后想怎么拖都行。
     */
    fun defaultOf(ctx: Context): List<DockSlot> {
        val apps = Prefs.dockFavorites(ctx).ifEmpty {
            buildList {
                runCatching {
                    Prefs.containerApp(ctx)
                        ?: com.example.carlauncher.nav.NavEngine.current(ctx)?.installedPkg(ctx)
                        ?: AppRepository.findNavigator(ctx)
                }.getOrNull()?.let { if (AppRepository.isInstalled(ctx, it)) add(it) }
                val qq = listOf("com.tencent.qqmusiccar", "com.tencent.qqmusic")
                    .firstOrNull { AppRepository.isInstalled(ctx, it) }
                    ?: com.example.carlauncher.music.MusicEngine.current(ctx)?.pkg
                if (qq != null && AppRepository.isInstalled(ctx, qq)) add(qq)
            }
        }
        return buildList {
            // 主题能整套换掉底栏的装法（比亚迪：左"返回+主页"、中应用格、右"应用+设置"，
            // 没有音乐键也没有翻页），给了就照它摆
            val seed = com.example.carlauncher.theme.resolvedTheme(ctx).dockSeed
            if (!seed.isNullOrBlank()) {
                // 支持两种 APP 段：
                //   APP:CENTER               —— 把用户收藏栏里的应用都放进该段（旧主题写法）
                //   APP:<包名>:<段>           —— 主题指定应用位，没装时由 DefaultAppResolver
                //                               换成本机同功能应用，再放到指定段
                val addedApps = HashSet<String>()
                seed.split(",").forEach { seg ->
                    val p = seg.split(":")
                    if (p.isEmpty()) return@forEach
                    val kind = runCatching { DockKind.valueOf(p[0].trim()) }.getOrNull()
                        ?: return@forEach
                    if (kind == DockKind.APP) {
                        if (p.size == 3) {
                            val zone = runCatching { DockZone.valueOf(p[2].trim()) }.getOrNull()
                                ?: return@forEach
                            val resolved = DefaultAppResolver.resolve(ctx, p[1].trim())
                                ?: return@forEach
                            if (addedApps.add(resolved)) add(DockSlot(kind, resolved, zone))
                        } else if (p.size == 2) {
                            val zone = runCatching { DockZone.valueOf(p[1].trim()) }.getOrNull()
                                ?: return@forEach
                            apps.distinct().forEach {
                                if (addedApps.add(it)) add(DockSlot(kind, it, zone))
                            }
                        }
                    } else if (p.size == 2) {
                        val zone = runCatching { DockZone.valueOf(p[1].trim()) }.getOrNull()
                            ?: return@forEach
                        add(DockSlot(kind, "", zone))
                    }
                }
                return@buildList
            }
            apps.distinct().forEach { add(slot(DockKind.APP, it)) }
            add(slot(DockKind.HOME))
            add(slot(DockKind.MUSIC))
            add(slot(DockKind.APPS))
            add(slot(DockKind.SETTINGS))
        }.take(MAX_SLOTS)
    }

    // ---------------------------------------------------------------- 编辑

    /** 去重 + 去掉空应用 + 限长。每种非应用键最多一个，应用同一包名最多一个。 */
    fun sanitize(list: List<DockSlot>): List<DockSlot> {
        val seen = HashSet<String>()
        return list.filter { s ->
            when (s.kind) {
                DockKind.APP -> s.pkg.isNotBlank()
                else -> true
            }
        }.filter { seen.add(it.id) }.take(MAX_SLOTS)
    }

    /**
     * 把 [id] 挪到 [zone] 段的第 [index] 位。
     *
     * 整条表的顺序始终是「左段 → 中段 → 右段」，段内按用户排的顺序，
     * 这样渲染只要按段取子表就行，不用另存一份排序索引。
     */
    fun move(list: List<DockSlot>, id: String, zone: DockZone, index: Int): List<DockSlot> {
        val item = list.firstOrNull { it.id == id } ?: return list
        val rest = list.filter { it.id != id }
        val zones = DockZone.values().associateWith { z ->
            rest.filter { it.zone == z }.toMutableList()
        }
        val target = zones.getValue(zone)
        val at = index.coerceIn(0, target.size)
        target.add(at, item.copy(zone = zone))
        return DockZone.values().flatMap { zones.getValue(it) }
    }

    fun remove(list: List<DockSlot>, id: String): List<DockSlot> =
        list.filter { it.id != id || !it.removable }

    /**
     * 两格**互换位置**（不是"插到旁边"）。
     *
     * 拖着手感要的是"我把 A 丢到 B 头上，B 被挤到 A 原来那格"：结果就是两者
     * 的（段 + 段内次序）对调。跨段拖也一样 —— A 去 B 的段，B 来 A 的段。
     *
     * 和 [move] 的区别：move 是"抽出来插进去"，其余格子顺次前移，视觉上是
     * 整排挪一格；swap 只有这两格在动，看起来才是"让位"。
     */
    fun swap(list: List<DockSlot>, idA: String, idB: String): List<DockSlot> {
        if (idA == idB) return list
        val a = list.firstOrNull { it.id == idA } ?: return list
        val b = list.firstOrNull { it.id == idB } ?: return list
        val zones = DockZone.values().associateWith { z ->
            list.filter { it.zone == z }.toMutableList()
        }
        val za = zones.getValue(a.zone)
        val zb = zones.getValue(b.zone)
        val ia = za.indexOfFirst { it.id == a.id }
        val ib = zb.indexOfFirst { it.id == b.id }
        if (ia < 0 || ib < 0) return list
        if (a.zone == b.zone) {
            za[ia] = b
            za[ib] = a
        } else {
            za[ia] = b.copy(zone = a.zone)
            zb[ib] = a.copy(zone = b.zone)
        }
        return DockZone.values().flatMap { zones.getValue(it) }
    }

    /** 加一个应用：追加到指定段末尾（不传就放左段，也就是"常用那排的最后"），满了就不加 */
    fun addApp(
        list: List<DockSlot>,
        pkg: String,
        zone: DockZone = DockZone.LEAD
    ): List<DockSlot> = addSlot(list, slot(DockKind.APP, pkg), zone)

    /** 加一个功能键：追加到指定段末尾；不指定就放它自己默认那一段（首页/音乐/应用回中段，工具去右段） */
    fun addFunction(
        list: List<DockSlot>,
        kind: DockKind,
        zone: DockZone? = null
    ): List<DockSlot> = addSlot(list, slot(kind), zone ?: defaultZone(kind))

    private fun addSlot(list: List<DockSlot>, item: DockSlot, zone: DockZone): List<DockSlot> {
        if (list.any { it.id == item.id }) return list
        if (list.size >= MAX_SLOTS) return list
        val at = list.indexOfLast { it.zone == zone }
        return if (at < 0) list + item.copy(zone = zone)
        else list.toMutableList().also { it.add(at + 1, item.copy(zone = zone)) }
    }

    // ------------------------------------------------------------ 编解码

    private fun encode(list: List<DockSlot>): String =
        list.joinToString(";") { "${it.kind.name}|${it.pkg}|${it.zone.name}" }

    internal fun decode(raw: String): List<DockSlot> = raw.split(";").mapNotNull { row ->
        val p = row.split("|")
        if (p.size < 2) return@mapNotNull null
        val kind = runCatching { DockKind.valueOf(p[0]) }.getOrNull() ?: return@mapNotNull null
        val zone = p.getOrNull(2)?.let { z -> runCatching { DockZone.valueOf(z) }.getOrNull() }
            ?: defaultZone(kind)
        DockSlot(kind, p[1], zone)
    }.let { sanitize(it) }
}