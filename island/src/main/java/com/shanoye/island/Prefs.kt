package com.shanoye.island

import android.content.Context

/** 灵动岛插件自己的偏好，不占桌面配置 */
object Prefs {
    private const val SP = "island_prefs"
    private const val K_ENABLED = "enabled"
    private const val K_BOOT_START = "boot_start"
    private const val K_LYRICS = "lyrics"
    private const val K_LYRICS_TRANS = "lyrics_translation"
    private const val K_PLUGIN_EVENTS = "plugin_events"
    private const val K_BUBBLE_SOUND = "bubble_sound"
    private const val K_PINNED_SLOT = "pinned_slot_on"
    private const val K_PINNED = "pinned"
    private const val K_GLASS_FROST = "glass_frost"
    private const val K_GLASS_MODE = "glass_mode"
    private const val K_GLASS_REFRESH = "glass_refresh"
    private const val K_EXPANDED_BG_OPACITY = "expanded_bg_opacity"
    private const val K_AMBIENT_MODE = "ambient_mode"
    private const val K_CRUISE = "cruise_panel_enabled"
    private const val K_QUIET_NAV = "quiet_nav"
    private const val K_AUTO_EDGE = "fullscreen_edge"
    private const val K_AUTO_EDGE_DELAY = "fullscreen_edge_delay"
    private const val K_THEME_MODE = "theme_mode"
    private const val K_HOST_ACCENT = "host_theme_accent"
    private const val K_HOST_ON_ACCENT = "host_theme_on_accent"
    private const val K_LAST_TAB = "last_tab"
    private const val K_LAST_TAB_KEY = "last_tab_key"
    private const val K_TAB_ORDER = "tab_order"
    private const val K_HIDDEN_TABS = "hidden_tabs"
    private const val K_QUICK_ACTIONS = "quick_actions"
    internal const val K_CUSTOM_QUICK_APPS = "custom_quick_apps"
    private const val K_PET_SIDE = "pet_side"
    private const val K_SCALE = "island_scale"
    private const val K_EDGE_FLOW = "edge_flow"
    private const val K_EDGE_HEIGHT = "edge_height_dp"
    private const val K_OUTSIDE_TAP = "outside_tap_mode"
    private const val K_EDGE_TAP_ACTION = "edge_tap_action"
    private const val K_MUTED_PLUGINS = "muted_plugins"
    private const val K_NAV_COLLAPSED = "nav_collapsed"
    private const val K_NAV_DETAIL = "nav_detail"
    private const val K_ACTIVITY_SEC = "activity_sec"
    private const val K_COLLAPSE_SEC = "collapse_sec"
    private const val K_COLLAPSE_POLICY = "collapse_policy"
    private const val K_BURN_IN = "burn_in_protect"

    val DEFAULT_TABS = listOf("overview", "media", "plugins", "control")
    const val DEFAULT_SCALE = 1.15f
    const val PET_LEFT = "left"
    const val PET_RIGHT = "right"

    const val GLASS_GLASS = "glass"
    const val GLASS_FROST = "frost"

    /** 展开态半透明玻璃背景不透明度：相对原最大浓度缩放，越低越通透 */
    const val MIN_EXPANDED_BG_OPACITY = 0.50f
    const val DEFAULT_EXPANDED_BG_OPACITY = 0.90f

    const val REFRESH_SMOOTH = "smooth"
    const val REFRESH_PERFORMANCE = "performance"

    const val AMBIENT_SMOOTH = "smooth"
    const val AMBIENT_POWER = "power"

    const val EDGE_FLOW_SMOOTH = "smooth"
    const val EDGE_FLOW_POWER = "power"
    const val EDGE_FLOW_OFF = "off"

    const val EDGE_TAP_CAPSULE = "capsule"
    const val EDGE_TAP_EXPAND = "expand"

    const val OUTSIDE_CONSUME = "consume"
    const val OUTSIDE_PASS = "pass"

    /** 自动收起页面策略：全部按时收起 / 媒体页常驻 / 媒体与组件页常驻；导航候选始终按时收起 */
    const val COLLAPSE_ALL = "all"
    const val COLLAPSE_MEDIA = "media"
    const val COLLAPSE_CONTENT = "content"
    const val DEFAULT_EDGE_HEIGHT_DP = 10
    const val MIN_EDGE_HEIGHT_DP = 6
    const val MAX_EDGE_HEIGHT_DP = 16

    /** 导航中收起态显示策略：both=导航+迷你媒体 / nav=仅导航 / turn=仅转向提示 */
    const val NAV_COLLAPSED_BOTH = "both"
    const val NAV_COLLAPSED_NAV = "nav"
    const val NAV_COLLAPSED_TURN = "turn"

    /** 隐藏导航台显示模式：full=详细（车速/限速/电子眼/路况条），simple=简洁（保留原布局） */
    const val NAV_DETAIL_FULL = "full"
    const val NAV_DETAIL_SIMPLE = "simple"

    private fun sp(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)

    /** 设置页改动后立即通知常驻悬浮窗，替代 350ms 轮询 */
    fun addChangeListener(ctx: Context, listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {
        sp(ctx).registerOnSharedPreferenceChangeListener(listener)
    }

    fun removeChangeListener(ctx: Context, listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {
        sp(ctx).unregisterOnSharedPreferenceChangeListener(listener)
    }

    /** 长期静态显示防烧屏：收起态小野/常驻位/极细边每 3 分钟做约 1px 微位移 */
    fun burnIn(ctx: Context): Boolean = sp(ctx).getBoolean(K_BURN_IN, true)

    fun setBurnIn(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(K_BURN_IN, on).apply()
    }

    fun enabled(ctx: Context): Boolean = sp(ctx).getBoolean(K_ENABLED, true)

    fun setEnabled(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(K_ENABLED, on).apply()
    }

    /** 开机自启：由桌面插件管理页与插件内开关双向同步 */
    fun bootStart(ctx: Context): Boolean = sp(ctx).getBoolean(K_BOOT_START, true)

    fun setBootStart(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(K_BOOT_START, on).apply()
    }

    fun lyrics(ctx: Context): Boolean = sp(ctx).getBoolean(K_LYRICS, true)
    internal val lyricsEditedAt = androidx.compose.runtime.mutableLongStateOf(0L)

    fun setLyrics(ctx: Context, on: Boolean) {
        lyricsEditedAt.longValue = android.os.SystemClock.elapsedRealtimeNanos()
        sp(ctx).edit().putBoolean(K_LYRICS, on).apply()
    }

    /** 外文歌词当前句下方是否显示翻译 */
    fun lyricsTranslation(ctx: Context): Boolean = sp(ctx).getBoolean(K_LYRICS_TRANS, true)

    fun setLyricsTranslation(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(K_LYRICS_TRANS, on).apply()
    }

    fun pluginEvents(ctx: Context): Boolean = sp(ctx).getBoolean(K_PLUGIN_EVENTS, true)

    fun setPluginEvents(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(K_PLUGIN_EVENTS, on).apply()
    }

    /** 气泡弹出时是否播放短提示音 */
    fun bubbleSound(ctx: Context): Boolean = sp(ctx).getBoolean(K_BUBBLE_SOUND, true)

    fun setBubbleSound(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(K_BUBBLE_SOUND, on).apply()
    }

    /** 插件 v3 常驻位：待机/媒体收起态显示插件常驻胶囊，多插件自动轮播 */
    fun pinnedSlot(ctx: Context): Boolean = sp(ctx).getBoolean(K_PINNED_SLOT, true)

    fun setPinnedSlot(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(K_PINNED_SLOT, on).apply()
    }

    /** 展开后保持展开，不自动收起 */
    fun pinned(ctx: Context): Boolean = sp(ctx).getBoolean(K_PINNED, false)

    fun setPinned(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(K_PINNED, on).apply()
    }

    /** 玻璃挡位：glass=半透明玻璃 / frost=壁纸磨砂（旧版 screen 画面模糊已取消，自动回落壁纸磨砂） */
    fun glassMode(ctx: Context): String {
        val raw = sp(ctx).getString(K_GLASS_MODE, null)
        if (!raw.isNullOrBlank()) {
            return when (raw) {
                GLASS_GLASS -> GLASS_GLASS
                else -> GLASS_FROST
            }
        }
        // 兼容旧版已保存的磨砂开关；没有设置过时默认使用半透明玻璃。
        return if (sp(ctx).getBoolean(K_GLASS_FROST, false)) GLASS_FROST else GLASS_GLASS
    }

    fun setGlassMode(ctx: Context, mode: String) {
        val v = if (mode == GLASS_GLASS) GLASS_GLASS else GLASS_FROST
        sp(ctx).edit()
            .putString(K_GLASS_MODE, v)
            .putBoolean(K_GLASS_FROST, v == GLASS_FROST)
            .apply()
    }

    /** 兼容旧设置项：只区分是否走桌面推来的壁纸磨砂底图 */
    fun glassFrost(ctx: Context): Boolean = glassMode(ctx) == GLASS_FROST

    fun setGlassFrost(ctx: Context, on: Boolean) {
        setGlassMode(ctx, if (on) GLASS_FROST else GLASS_GLASS)
    }

    /** 壁纸磨砂刷新频率：smooth=流畅 / performance=性能优先 */
    fun glassRefresh(ctx: Context): String =
        sp(ctx).getString(K_GLASS_REFRESH, REFRESH_SMOOTH) ?: REFRESH_SMOOTH

    fun setGlassRefresh(ctx: Context, value: String) {
        val v = if (value == REFRESH_PERFORMANCE) REFRESH_PERFORMANCE else REFRESH_SMOOTH
        sp(ctx).edit().putString(K_GLASS_REFRESH, v).apply()
    }

    /** 展开态半透明玻璃背景不透明度：默认 90%，范围 50%–100%，收起态不受影响 */
    fun expandedBgOpacity(ctx: Context): Float =
        sp(ctx).getFloat(K_EXPANDED_BG_OPACITY, DEFAULT_EXPANDED_BG_OPACITY)
            .coerceIn(MIN_EXPANDED_BG_OPACITY, 1f)

    fun setExpandedBgOpacity(ctx: Context, value: Float) {
        sp(ctx).edit()
            .putFloat(K_EXPANDED_BG_OPACITY, value.coerceIn(MIN_EXPANDED_BG_OPACITY, 1f))
            .apply()
    }

    /** 桌面壁纸磨砂推送间隔（毫秒） */
    fun backdropRefreshMs(ctx: Context): Int =
        if (glassRefresh(ctx) == REFRESH_PERFORMANCE) 240 else 80

    /** 液态呼吸 / 水波：smooth=流畅 / power=省电（静态液态轮廓） */
    fun ambientMode(ctx: Context): String =
        sp(ctx).getString(K_AMBIENT_MODE, AMBIENT_SMOOTH) ?: AMBIENT_SMOOTH

    fun setAmbientMode(ctx: Context, value: String) {
        val v = if (value == AMBIENT_POWER) AMBIENT_POWER else AMBIENT_SMOOTH
        sp(ctx).edit().putString(K_AMBIENT_MODE, v).apply()
    }

    /** 导航期间安静模式：不自动展开灵动岛 */
    fun cruise(ctx: Context) = sp(ctx).getBoolean(K_CRUISE, false)

    fun setCruise(ctx: Context, enabled: Boolean) {
        sp(ctx).edit().putBoolean(K_CRUISE, enabled).apply()
    }

    fun quietNav(ctx: Context): Boolean = sp(ctx).getBoolean(K_QUIET_NAV, false)

    fun setQuietNav(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(K_QUIET_NAV, on).apply()
    }

    /** 进入全屏应用后，常规收起态停留几秒自动进入极细边 */
    fun autoEdge(ctx: Context): Boolean = sp(ctx).getBoolean(K_AUTO_EDGE, true)

    fun setAutoEdge(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(K_AUTO_EDGE, on).apply()
    }

    fun autoEdgeDelaySec(ctx: Context): Int =
        sp(ctx).getInt(K_AUTO_EDGE_DELAY, 3).coerceIn(2, 15)

    fun setAutoEdgeDelaySec(ctx: Context, sec: Int) {
        sp(ctx).edit().putInt(K_AUTO_EDGE_DELAY, sec.coerceIn(2, 15)).apply()
    }

    /** 主题配色：desktop=跟随桌面强调色与日夜 / light / dark / rouge / sky */
    fun themeMode(ctx: Context): String = sp(ctx).getString(K_THEME_MODE, "desktop") ?: "desktop"

    /** 桌面当前颜色主题的强调色 / 强调色上图标色；灵动岛设置页的高亮按钮跟它保持一致 */
    fun hostThemeAccent(ctx: Context): Long? =
        sp(ctx).let { if (it.contains(K_HOST_ACCENT)) it.getLong(K_HOST_ACCENT, 0L) else null }

    fun hostThemeOnAccent(ctx: Context): Long? =
        sp(ctx).let { if (it.contains(K_HOST_ON_ACCENT)) it.getLong(K_HOST_ON_ACCENT, 0L) else null }

    fun setHostThemeColors(ctx: Context, accent: Long, onAccent: Long) {
        val p = sp(ctx)
        if (p.getLong(K_HOST_ACCENT, -1L) == accent && p.getLong(K_HOST_ON_ACCENT, -1L) == onAccent) return
        p.edit()
            .putLong(K_HOST_ACCENT, accent)
            .putLong(K_HOST_ON_ACCENT, onAccent)
            .apply()
    }

    fun setThemeMode(ctx: Context, mode: String) {
        sp(ctx).edit().putString(K_THEME_MODE, mode).apply()
    }

    /** 上次展开停留的标签页 key */
    fun lastTabKey(ctx: Context): String {
        val key = sp(ctx).getString(K_LAST_TAB_KEY, null)
        if (!key.isNullOrBlank()) return key
        return when (sp(ctx).getInt(K_LAST_TAB, 0)) {
            1 -> "media"
            2 -> "plugins"
            else -> "overview"
        }
    }

    fun setLastTabKey(ctx: Context, key: String) {
        sp(ctx).edit()
            .putString(K_LAST_TAB_KEY, key)
            .putInt(K_LAST_TAB, DEFAULT_TABS.indexOf(key).coerceAtLeast(0))
            .apply()
    }

    /** 兼容旧方法 */
    fun lastTab(ctx: Context): Int = DEFAULT_TABS.indexOf(lastTabKey(ctx)).coerceAtLeast(0)

    fun setLastTab(ctx: Context, index: Int) {
        val key = DEFAULT_TABS.getOrElse(index) { "overview" }
        setLastTabKey(ctx, key)
    }

    /** 展开面板全部标签页顺序（含隐藏项）；旧版只保存可见项，缺失的补到末尾 */
    fun tabOrder(ctx: Context): List<String> {
        val raw = sp(ctx).getString(K_TAB_ORDER, null)
        val parsed = if (raw.isNullOrBlank()) emptyList() else raw.split(',').map { it.trim() }
            .filter { it in DEFAULT_TABS }
            .distinct()
        return (parsed + DEFAULT_TABS.filter { it !in parsed })
    }

    fun setTabOrder(ctx: Context, tabs: List<String>) {
        val cleaned = tabs.map { it.trim() }.filter { it in DEFAULT_TABS }.distinct()
        val safe = (cleaned + DEFAULT_TABS.filter { it !in cleaned })
        sp(ctx).edit().putString(K_TAB_ORDER, safe.joinToString(",")).apply()
    }

    /** 被隐藏的标签页 key；顺序仍保留在 tabOrder 中 */
    fun hiddenTabs(ctx: Context): Set<String> {
        val raw = sp(ctx).getString(K_HIDDEN_TABS, "") ?: ""
        return raw.split(',').map { it.trim() }.filter { it in DEFAULT_TABS }.toSet()
    }

    fun setHiddenTabs(ctx: Context, tabs: Set<String>) {
        val cleaned = tabs.filter { it in DEFAULT_TABS }.toSet()
        sp(ctx).edit().putString(K_HIDDEN_TABS, cleaned.joinToString(",")).apply()
    }

    /** 实际显示在展开面板里的标签页（按顺序且未隐藏，至少保留一个） */
    fun visibleTabs(ctx: Context): List<String> {
        val hidden = hiddenTabs(ctx)
        val vis = tabOrder(ctx).filter { it !in hidden }
        return vis.ifEmpty { listOf(tabOrder(ctx).first()) }
    }

    /** 只控制概览右下角的性能数据。 */
    fun showPerformance(ctx: Context) = sp(ctx).getBoolean("overview_performance", false)
    fun setShowPerformance(ctx: Context, show: Boolean) {
        sp(ctx).edit().putBoolean("overview_performance", show).apply()
    }

    /** 启动条里的自定义应用包名 */
    fun customQuickApps(ctx: Context): List<String> =
        OverviewApps.fromSaved(sp(ctx).getString(K_CUSTOM_QUICK_APPS, null))

    fun setCustomQuickApps(ctx: Context, pkgs: List<String>) {
        sp(ctx).edit().putString(K_CUSTOM_QUICK_APPS, OverviewApps.encode(pkgs)).apply()
    }

    /** 收起态小野位置：默认左侧 */
    fun petSide(ctx: Context): String {
        val v = sp(ctx).getString(K_PET_SIDE, PET_LEFT) ?: PET_LEFT
        return if (v == PET_RIGHT) PET_RIGHT else PET_LEFT
    }

    fun setPetSide(ctx: Context, side: String) {
        val v = if (side == PET_RIGHT) PET_RIGHT else PET_LEFT
        sp(ctx).edit().putString(K_PET_SIDE, v).apply()
    }

    /** 整体缩放：100% / 115% / 130% / 140% / 150%，文本、图标和胶囊一起放大 */
    fun scale(ctx: Context): Float =
        sp(ctx).getFloat(K_SCALE, DEFAULT_SCALE).coerceIn(0.85f, 1.55f)

    fun setScale(ctx: Context, value: Float) {
        sp(ctx).edit().putFloat(K_SCALE, value.coerceIn(0.85f, 1.55f)).apply()
    }

    /** 展开态点面板外：consume=只收起并消费本次触摸（默认） / pass=收起并透传给下层 */
    fun outsideTapMode(ctx: Context): String {
        val raw = sp(ctx).getString(K_OUTSIDE_TAP, OUTSIDE_CONSUME) ?: OUTSIDE_CONSUME
        return if (raw == OUTSIDE_PASS) OUTSIDE_PASS else OUTSIDE_CONSUME
    }

    fun setOutsideTapMode(ctx: Context, value: String) {
        val v = if (value == OUTSIDE_PASS) OUTSIDE_PASS else OUTSIDE_CONSUME
        sp(ctx).edit().putString(K_OUTSIDE_TAP, v).apply()
    }

    /** 极细边视觉高度（dp），默认 10dp，可调 6~16dp；触摸热区仍保持 128×30dp 不变 */
    fun edgeHeightDp(ctx: Context): Int =
        sp(ctx).getInt(K_EDGE_HEIGHT, DEFAULT_EDGE_HEIGHT_DP)
            .coerceIn(MIN_EDGE_HEIGHT_DP, MAX_EDGE_HEIGHT_DP)

    fun setEdgeHeightDp(ctx: Context, value: Int) {
        sp(ctx).edit().putInt(
            K_EDGE_HEIGHT,
            value.coerceIn(MIN_EDGE_HEIGHT_DP, MAX_EDGE_HEIGHT_DP)
        ).apply()
    }

    /** 极细边流光：smooth=标准 / power=慢速 / off=关闭 */
    fun edgeFlow(ctx: Context): String {
        val raw = sp(ctx).getString(K_EDGE_FLOW, EDGE_FLOW_SMOOTH) ?: EDGE_FLOW_SMOOTH
        return when (raw) {
            EDGE_FLOW_POWER, EDGE_FLOW_OFF -> raw
            else -> EDGE_FLOW_SMOOTH
        }
    }

    fun setEdgeFlow(ctx: Context, value: String) {
        val v = when (value) {
            EDGE_FLOW_POWER, EDGE_FLOW_OFF -> value
            else -> EDGE_FLOW_SMOOTH
        }
        sp(ctx).edit().putString(K_EDGE_FLOW, v).apply()
    }

    /** 点按极细边的动作：capsule=先回到常规收起胶囊 / expand=直接展开面板 */
    fun edgeTapAction(ctx: Context): String {
        val raw = sp(ctx).getString(K_EDGE_TAP_ACTION, EDGE_TAP_CAPSULE) ?: EDGE_TAP_CAPSULE
        return if (raw == EDGE_TAP_EXPAND) EDGE_TAP_EXPAND else EDGE_TAP_CAPSULE
    }

    fun setEdgeTapAction(ctx: Context, value: String) {
        val v = if (value == EDGE_TAP_EXPAND) EDGE_TAP_EXPAND else EDGE_TAP_CAPSULE
        sp(ctx).edit().putString(K_EDGE_TAP_ACTION, v).apply()
    }

    /** 单独静音临时活动的插件包名；语音状态不受此限制 */
    fun mutedPlugins(ctx: Context): Set<String> {
        val raw = sp(ctx).getString(K_MUTED_PLUGINS, "") ?: ""
        return raw.split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet()
    }

    fun setMutedPlugins(ctx: Context, pkgs: Set<String>) {
        val cleaned = pkgs.map { it.trim() }.filter { it.isNotBlank() }.toSet()
        sp(ctx).edit().putString(K_MUTED_PLUGINS, cleaned.joinToString(",")).apply()
    }

    /** 导航中收起态策略，默认「导航 + 迷你媒体」，兼顾听歌场景 */
    fun navCollapsed(ctx: Context): String {
        val raw = sp(ctx).getString(K_NAV_COLLAPSED, NAV_COLLAPSED_BOTH) ?: NAV_COLLAPSED_BOTH
        return when (raw) {
            NAV_COLLAPSED_NAV, NAV_COLLAPSED_TURN -> raw
            else -> NAV_COLLAPSED_BOTH
        }
    }

    fun setNavCollapsed(ctx: Context, value: String) {
        val v = when (value) {
            NAV_COLLAPSED_NAV, NAV_COLLAPSED_TURN -> value
            else -> NAV_COLLAPSED_BOTH
        }
        sp(ctx).edit().putString(K_NAV_COLLAPSED, v).apply()
    }

    /** 导航台显示模式，默认详细；只有明确选简洁才返回 simple */
    fun navDetail(ctx: Context): String {
        val raw = sp(ctx).getString(K_NAV_DETAIL, NAV_DETAIL_FULL) ?: NAV_DETAIL_FULL
        return if (raw == NAV_DETAIL_SIMPLE) NAV_DETAIL_SIMPLE else NAV_DETAIL_FULL
    }

    fun setNavDetail(ctx: Context, value: String) {
        val v = if (value == NAV_DETAIL_SIMPLE) NAV_DETAIL_SIMPLE else NAV_DETAIL_FULL
        sp(ctx).edit().putString(K_NAV_DETAIL, v).apply()
    }

    /** 临时活动（插件动态、HUD 等）默认停留秒数，3~8 秒 */
    fun activitySec(ctx: Context): Int =
        sp(ctx).getInt(K_ACTIVITY_SEC, 4).coerceIn(3, 8)

    fun setActivitySec(ctx: Context, sec: Int) {
        sp(ctx).edit().putInt(K_ACTIVITY_SEC, sec.coerceIn(3, 8)).apply()
    }

    /** 展开面板无操作自动收起秒数，4~15 秒，0.5 秒精度 */
    fun collapseSec(ctx: Context): Float =
        sp(ctx).getFloat(K_COLLAPSE_SEC, 6.5f).coerceIn(4f, 15f)

    fun setCollapseSec(ctx: Context, sec: Float) {
        sp(ctx).edit().putFloat(K_COLLAPSE_SEC, sec.coerceIn(4f, 15f)).apply()
    }

    /** 展开态自动收起页面策略；默认 all 保持既有行为 */
    fun collapsePolicy(ctx: Context): String {
        val raw = sp(ctx).getString(K_COLLAPSE_POLICY, COLLAPSE_ALL) ?: COLLAPSE_ALL
        return when (raw) {
            COLLAPSE_MEDIA, COLLAPSE_CONTENT -> raw
            else -> COLLAPSE_ALL
        }
    }

    fun setCollapsePolicy(ctx: Context, policy: String) {
        val v = when (policy) {
            COLLAPSE_MEDIA, COLLAPSE_CONTENT -> policy
            else -> COLLAPSE_ALL
        }
        sp(ctx).edit().putString(K_COLLAPSE_POLICY, v).apply()
    }

    /** 恢复默认外观设置（保留启用状态） */
    fun resetAppearance(ctx: Context) {
        sp(ctx).edit()
            .putFloat(K_SCALE, DEFAULT_SCALE)
            .putString(K_PET_SIDE, PET_LEFT)
            .putBoolean(K_LYRICS_TRANS, true)
            .putBoolean(K_LYRICS, true)
            .putString(K_THEME_MODE, "desktop")
            .remove(K_GLASS_MODE)
            .remove(K_GLASS_FROST)
            .putString(K_GLASS_REFRESH, REFRESH_SMOOTH)
            .putFloat(K_EXPANDED_BG_OPACITY, DEFAULT_EXPANDED_BG_OPACITY)
            .putString(K_AMBIENT_MODE, AMBIENT_SMOOTH)
            .putString(K_EDGE_FLOW, EDGE_FLOW_SMOOTH)
            .putInt(K_EDGE_HEIGHT, DEFAULT_EDGE_HEIGHT_DP)
            .putString(K_OUTSIDE_TAP, OUTSIDE_CONSUME)
                .putString(K_COLLAPSE_POLICY, COLLAPSE_ALL)
                .putBoolean(K_PINNED_SLOT, true)
            .putString(K_NAV_COLLAPSED, NAV_COLLAPSED_BOTH)
            .putInt(K_ACTIVITY_SEC, 4)
            .putFloat(K_COLLAPSE_SEC, 6.5f)
            .putBoolean(K_BURN_IN, true)
            .putBoolean(K_QUIET_NAV, false)
            .putBoolean(K_AUTO_EDGE, true)
            .putInt(K_AUTO_EDGE_DELAY, 3)
            .putBoolean(K_PINNED, false)
            .putInt(K_LAST_TAB, 0)
            .putString(K_LAST_TAB_KEY, "overview")
            .putString(K_TAB_ORDER, DEFAULT_TABS.joinToString(","))
            .putString(K_HIDDEN_TABS, "")
            .remove("overview_performance")
            .remove(K_QUICK_ACTIONS)
            .putString(K_CUSTOM_QUICK_APPS, "")
            .apply()
    }
}
