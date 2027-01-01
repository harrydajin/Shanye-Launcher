package com.example.carlauncher.nav

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 导航状态。
 *
 * 默认是"未导航"的占位值。注意 minutes / distanceKm 的默认值必须是**空**，
 * 不能写 18 / "12.4" —— 之前就是拿这俩假数字当兜底，一旦 active 被置起来
 * 但通知里没解析出数字，卡片就会显示"12.4 公里 · 剩余 18 分钟"这种编出来的数。
 */
/** 高德 13012 广播的单条车道：number 从左到右，icon 为 0..23 车道方向编码 */
data class NavLane(
    val number: Int = 0,
    val icon: Int = 0,
    /** 高德推荐/引导车道 */
    val advised: Boolean = false
)

data class NavState(
    val active: Boolean = false,
    /** 高德 10001 无转向/剩余里程时进入巡航态：只展示当前道路、车速、车道、红绿灯/电子眼等广播信息 */
    val cruising: Boolean = false,
    /** 演示注入器写入的模拟数据：绕过真实高德来源判断，停用后自行清空 */
    val demo: Boolean = false,
    val minutes: Int = 0,
    val distanceKm: String = "",
    val distanceMeters: Int = -1,
    /** 高德 ICON 编码：下一个动作（3=右转，实测） */
    val turnIcon: Int = 0,
    /** 到下一个路口的距离（米），高德 SEG_REMAIN_DIS */
    val turnDistanceM: Int = -1,
    /** 转向进入的那条路，高德 NEXT_ROAD_NAME */
    val turnRoad: String = "",
    /** 次级引导：下下条道路 / 下下个动作（高德 NEXT_NEXT_ROAD_NAME、NEXT_NEXT_TURN_ICON） */
    val nextNextRoad: String = "",
    val nextNextTurnIcon: Int = 0,
    /** 环岛出口序号（高德 ROUNG_ABOUT_NUM，缺失为 -1） */
    val roundaboutNum: Int = -1,
    /** 高德 10001 全程/剩余路程与时间（时间单位秒） */
    val routeRemainMeters: Int = -1,
    val routeRemainSeconds: Int = -1,
    val routeAllMeters: Int = -1,
    val routeAllSeconds: Int = -1,
    val destination: String = "",
    val road: String = "",
    /** 当前道路限速（km/h），<=0 表示本帧没有限速数据 */
    val limitedSpeed: Int = -1,
    /** 高德 10001 CUR_SPEED 当前车速，-1 表示本帧没有 */
    val curSpeed: Int = -1,
    /** 高德 10001 CAMERA_DIST 前方电子眼距离，-1 表示前方没有 */
    val cameraDist: Int = -1,
    /** 高德 10001 CAMERA_SPEED 电子眼限速，<20 视为无效 */
    val cameraSpeed: Int = -1,
    /** 高德 10001 CAMERA_TYPE：1015=测速，1017=监控，其余按普通电子眼显示 */
    val cameraType: Int = -1,
    /** 高德 13012 多车道引导信息；未收到/已过期时为空 */
    val lanes: List<NavLane> = emptyList(),
    val lanesAt: Long = 0L,
    /** 13012 到达时对应的 NEXT_ROAD_NAME：同引导段内保留，换段立即清空 */
    val lanesRoad: String = "",
    /** 最近一次 10001/60021 帧的接收时间（不随 10019 状态更新刷新） */
    val lastFrameAt: Long = 0L,
    /** 高德 10019 最近的基础状态，缺失为 -1。15 仅辅助断流宽限，40 不证明退出。 */
    val amapState: Int = -1,
    val amapStateAt: Long = 0L,
    val rawText: String = "",
    val updatedAt: Long = 0L,
    /** 最近包含车速、限速、电子眼的 10001 帧；60021 巡航路名不能刷新这些读数。 */
    val measurementAt: Long = 0L,
)

/**
 * 全局唯一导航状态源。
 * 由 NavNotificationListener 写入，由主页 Composable 订阅。
 */
object NavStateRepo {

    val state = MutableStateFlow(NavState())

    fun update(nav: NavState) {
        state.value = nav.copy(updatedAt = System.currentTimeMillis())
    }

    /** 导航退出 / 通知消失时回到占位态 */
    fun clear() {
        state.value = NavState(active = false)
    }
}

/**
 * 导航文案：集中一处，避免四张卡各写一遍拼接逻辑。
 *
 * 关键约定：没有里程/分钟就只说"导航中"，绝不填数字。
 * 用户能看见"导航中"说明链路通了；数字等通知里真的带出来再显示。
 */
object NavText {

    fun title(nav: NavState): String =
        nav.destination.ifBlank { "导航中" }

    fun remaining(nav: NavState): String {
        val d = nav.distanceKm.trim()
        val m = nav.minutes
        // 不到 1 公里时高德只报米，显示"280 米"比"0.3 公里"更像导航
        val dist = if (nav.distanceMeters in 1..999) "${nav.distanceMeters} 米" else if (d.isNotEmpty()) "$d 公里" else ""
        return when {
            dist.isNotEmpty() && m > 0 -> "$dist · 剩余 $m 分钟"
            dist.isNotEmpty() -> dist
            m > 0 -> "剩余 $m 分钟"
            else -> "导航中，等待路况"
        }
    }

    /** 卡底那行补充信息：全程里程 + 耗时 + 当前道路，缺哪个就不写哪个 */
    fun detail(nav: NavState): String {
        val d = nav.distanceKm.trim()
        val dist = if (nav.distanceMeters in 1..999) "${nav.distanceMeters} 米"
        else if (d.isNotEmpty()) "$d 公里" else ""
        val parts = ArrayList<String>(3)
        if (dist.isNotEmpty()) parts += "全程 $dist"
        if (nav.minutes > 0) parts += "约 ${nav.minutes} 分钟"
        if (nav.road.isNotBlank()) parts += nav.road
        return if (parts.isEmpty()) "正在获取路况" else parts.joinToString(" · ")
    }
}

/**
 * 判断系统里现在还有没有导航类通知。
 *
 * 光靠 onNotificationPosted / Removed 不够：高德导航结束后那条通知经常不是
 * "remove"而是原地改成别的文案，甚至直接消失但回调丢了。主页每 10 秒问一次，
 * 拿不到就当导航结束，避免卡片一直卡在"导航中"。
 */
object NavNotifBridge {

    @Volatile
    var service: Any? = null

    fun hasNavNotification(): Boolean {
        val s = service as? android.service.notification.NotificationListenerService ?: return false
        return runCatching {
            val list = s.activeNotifications ?: return false
            val cur = NavEngine.current(s)
            val allowed = cur?.pkgs.orEmpty()
            list.any { n ->
                val p = n.packageName
                if (cur != null) allowed.contains(p)
                else p.contains("amap", true) || p.contains("autonavi", true) || p.contains("baidu", true)
            }
        }.getOrDefault(false)
    }
}
