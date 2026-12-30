package com.example.carlauncher.ui.components

import com.example.carlauncher.data.DockKind

/**
 * 底栏能摆的所有格子。
 *
 * 分两类，但都走同一条「添加 / 删除」的路：
 *   - 页面键：首页 / 音乐 / 应用 / 设置，桌面骨架，删了能从面板里原样加回来；
 *   - 动作键：返回、音量、关屏、日夜、后台应用，点一下做件事。
 * 动作键由 [MainActivity] 的 runDockAction 统一执行，页面键直接切页。
 *
 * 图标一律走 `res/drawable/ic_*.xml`（Lucide 线性图标，24×24、1.8 描边）：
 * 界面上的小图标不用 Material 那套实心/圆角混合的观感，统一成同一支笔画的细线，
 * 底栏才像"一套图标"而不是东拼西凑。颜色在绘制时用 tint 刷，资源本身是白描边。
 */
data class DockFunction(
    val kind: DockKind,
    val label: String,
    val desc: String,
    val glyph: GlyphKind,
)

object DockFunctions {

    /** 面板里的顺序：页面键在前，动作键按常用程度排 */
    val all: List<DockFunction> = listOf(
        DockFunction(DockKind.HOME, "首页", "回到桌面首页", GlyphKind.HOUSE),
        DockFunction(DockKind.MUSIC, "音乐", "打开音乐页", GlyphKind.MUSIC),
        DockFunction(DockKind.APPS, "应用", "打开应用列表", GlyphKind.GRID),
        DockFunction(DockKind.SETTINGS, "设置", "打开设置", GlyphKind.SETTINGS),
        DockFunction(DockKind.BACK, "返回", "返回上一级", GlyphKind.BACK),
        DockFunction(DockKind.RUNNING, "后台应用", "打开正在运行的应用", GlyphKind.LAYERS),
        DockFunction(DockKind.NIGHT, "日夜切换", "白天 / 夜间配色对调", GlyphKind.NIGHT),
        DockFunction(DockKind.VOLUP, "音量 +", "调大媒体音量", GlyphKind.VOL_UP),
        DockFunction(DockKind.VOLDN, "音量 −", "调小媒体音量", GlyphKind.VOL_DOWN),
        DockFunction(DockKind.SCREEN, "关屏", "关掉屏幕背光", GlyphKind.SCREEN),
    )

    fun of(kind: DockKind): DockFunction? = all.firstOrNull { it.kind == kind }
}

/** 任何 DockKind 的图标资源（含应用占位） */
fun dockIcon(kind: DockKind): GlyphKind = when (kind) {
    DockKind.APP -> GlyphKind.GRID
    else -> DockFunctions.of(kind)?.glyph ?: GlyphKind.SETTINGS
}