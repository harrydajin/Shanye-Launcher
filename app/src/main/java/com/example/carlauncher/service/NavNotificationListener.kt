package com.example.carlauncher.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.carlauncher.nav.NavApp
import com.example.carlauncher.nav.NavEngine
import com.example.carlauncher.nav.NavNotifBridge
import com.example.carlauncher.nav.NavState
import com.example.carlauncher.nav.NavStateRepo

/**
 * 导航状态采集器。
 *
 * 原理：高德车机版在整个导航过程中会保持一条常驻通知。这里把它翻成结构化状态。
 *
 * 为什么不用 SDK：高德服务协议禁止把 SDK 集成进车载设备，用通知读取不越界。
 *
 * 判定策略（2026-12 改）：
 * 之前要求文本里必须命中"公里/km"或"分钟/min"才算导航中，实车上高德车机版
 * 导航时不一定把里程写进 extras（自定义 RemoteViews 布局时正文可能是空的），
 * 结果导航全程都判成"没在导航"。现在改成多信号：
 *   1. category == CATEGORY_NAVIGATION
 *   2. 文本含导航/剩余/路线/公里/米/分钟
 *   3. 能解析出里程或分钟
 * 任一命中即视为导航中，里程/分钟解析不到就留空，卡片只说"导航中"，不编数字。
 */
class NavNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        NavNotifBridge.service = this
        Log.i(TAG, "导航通知监听已连接")
        // 通知监听权限正好是 MediaSessionManager.getActiveSessions 的钥匙，
        // 顺手把独占播放仲裁挂在这个常驻进程上，开机自启、被杀也会被系统拉回来。
        runCatching { com.example.carlauncher.music.AudioArbiter.start(this) }
            .onFailure { Log.w(TAG, "音频仲裁启动失败 $it") }
        runCatching {
            val list = activeNotifications
            Log.i(TAG, "连接时存活通知 ${list?.size ?: 0} 条")
            list?.forEach { handle(it, fromConnect = true) }
        }
    }

    override fun onDestroy() {
        if (NavNotifBridge.service === this) NavNotifBridge.service = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = handle(sbn, fromConnect = false)

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        // 默认导航为百度汽车版时，导航状态以 BaiduTrafficSource 的桥接事件为准；
        // 百度的常驻通知文案不适合作为路况来源，收到/移除都不参与导航态判定。
        if (NavEngine.current(this) == NavApp.BAIDU_AUTO) return
        if (isNavPackage(sbn.packageName)) {
            // 高德导航结束后往往不是 remove 而是改成别的文案，这里先只做兜底清理；
            // 真正可靠的收尾靠主页的存活校验（NavNotifBridge）。
            Log.i(TAG, "导航通知消失 pkg=${sbn.packageName} -> 回到占位态")
            NavStateRepo.clear()
        }
    }

    private fun handle(sbn: StatusBarNotification, fromConnect: Boolean) {
        val pkg = sbn.packageName
        if (!isNavPackage(pkg)) return
        // 百度地图汽车版默认导航走 UID 1000 桥接采集（红绿灯/路况/剩余信息），
        // 其通知文本不包含可靠的当前道路名，不能拿来覆盖桥接写入的 NavState。
        if (NavEngine.current(this) == NavApp.BAIDU_AUTO) return

        val n = sbn.notification ?: return
        val ex = n.extras

        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val big = ex.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val sub = ex.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val lines = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.joinToString(" ") { it.toString() }
            .orEmpty()
        val ticker = n.tickerText?.toString().orEmpty()

        // 全量 dump：高德车机版如果走自定义 RemoteViews，正文可能在别的 key 里，
        // 第一次实车导航靠这段日志确定真实字段。内容不变时不重复打印，避免刷屏。
        // 字段结构 dump：只记录字段名和长度，不把通知正文/地名写进 logcat。
        val dump = buildString {
            append("category=").append(n.category)
            append(" ch=").append(n.channelId)
            append(" flags=0x").append(Integer.toHexString(n.flags))
            append(" tickerLen=").append(ticker.length)
            append(" keys=").append(ex.keySet().joinToString(","))
            ex.keySet().forEach { k ->
                val v = ex.get(k)
                if (v is CharSequence || v is Number || v is Boolean) {
                    append(" ").append(k.substringAfterLast('.'))
                        .append("(len=").append(v.toString().length).append(')')
                }
            }
        }
        if (dump != lastDump) {
            lastDump = dump
            Log.i(TAG, "dump[$pkg] $dump")
        }

        val joined = listOf(title, text, big, sub, lines, ticker)
            .filter { it.isNotBlank() }
            .joinToString(" | ")

        val km = KM_REGEX.find(joined)?.groupValues?.getOrNull(1)
        val meters = METER_REGEX.find(joined)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val min = MIN_REGEX.find(joined)?.groupValues?.getOrNull(1)?.toIntOrNull()

        val categoryNav = n.category == Notification.CATEGORY_NAVIGATION
        val looksNav = categoryNav ||
            joined.contains("导航") || joined.contains("剩余") ||
            joined.contains("路线") || joined.contains("公里") ||
            km != null || meters != null || min != null

        if (!looksNav) {
            Log.i(TAG, "非导航通知，忽略")
            return
        }

        val prev = NavStateRepo.state.value
        // 里程：优先公里；只有"米"时换算成一位小数公里（<1km 时高德只报米）
        val dist = when {
            km != null -> km
            meters != null -> String.format("%.1f", meters / 1000f)
            else -> prev.distanceKm
        }

        // 高德导航通知的 title 有时是 App 名而不是目的地，别拿它当大字显示
        val dest = title.trim().takeIf {
            it.isNotBlank() && !it.contains("高德") && !it.contains("地图") &&
                !it.contains("导航") && !it.contains("amap", true)
        }

        Log.i(TAG, "导航状态更新${if (fromConnect) "(连接补扫)" else ""}: km=$dist min=$min hasDest=${dest != null} textLen=${joined.length}")

        NavStateRepo.update(
            NavState(
                active = true,
                minutes = min ?: prev.minutes,
                distanceKm = dist,
                destination = dest ?: prev.destination,
                road = text.ifBlank { prev.road },
                rawText = joined,
            )
        )
    }

    /**
     * 只认导航类来源。
     * 不再收 com.android.shell：调试用的假通知会在应用重启后被"连接补扫"读到，
     * 把卡片顶成"12.4 公里"，现在有高德广播那条线，不需要这个后门了。
     */
    private fun isNavPackage(pkg: String): Boolean {
        // 数据源跟随桌面当前默认导航应用：默认是高德/百度汽车版时，只认它自己的通知，
        // 不把另一家仍在后台运行的地图通知混进来（高德广播也在 AmapStatus 中做了同样门控）。
        val cur = com.example.carlauncher.nav.NavEngine.current(this)
        if (cur != null) return cur.pkgs.contains(pkg)
        return pkg.contains("amap", true) ||
            pkg.contains("autonavi", true) ||
            pkg.contains("baidu", true)
    }

    private var lastDump: String = ""

    companion object {
        private const val TAG = "NavListener"
        private val KM_REGEX = Regex("""(\d+(?:\.\d+)?)\s*(?:公里|km|千米)""", RegexOption.IGNORE_CASE)
        private val METER_REGEX = Regex("""(\d+)\s*米""", RegexOption.IGNORE_CASE)
        private val MIN_REGEX = Regex("""(\d+)\s*(?:分钟|min)""", RegexOption.IGNORE_CASE)
    }
}
