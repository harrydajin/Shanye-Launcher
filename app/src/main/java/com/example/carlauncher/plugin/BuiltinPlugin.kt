package com.example.carlauncher.plugin

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 内置示例插件「山野工具」：不需要另装 APK，桌面直接用自身的包名走完整 v3 协议。
 * 基础卡只保留真正有长期观察价值的两张：运行时长、运行内存；
 * 车况卡按外部 OBD/车机信号桥上报的字段动态增删，油车只展示油量/水温/电压/转速，
 * 电车才展示 SOC；读不到就不注册对应卡片，绝不显示编造的续航或电量。
 * 同时演示常驻位、设置表单、多卡轮播，给第三方插件当协议样板。
 */
/** 设置页展示的车况数据桥接入状态（由广播实时更新） */
data class VehicleBridgeStatus(
    val energy: String = "fuel",
    val activeKinds: List<VehicleDataBridge.Kind> = emptyList(),
    val lastBroadcastAtMs: Long = 0L
) {
    fun summary(nowMs: Long = SystemClock.elapsedRealtime()): String {
        if (lastBroadcastAtMs <= 0L) return "等待接入（安装「山野车况桥」或按协议广播）"
        val ageSec = ((nowMs - lastBroadcastAtMs) / 1000L).coerceAtLeast(0L)
        val age = if (ageSec < 60) "${ageSec} 秒前" else "${ageSec / 60} 分钟前"
        if (activeKinds.isEmpty()) return "已断开 · 最近上报 $age"
        return "已接入 · ${VehicleDataBridge.energyLabel(energy)} · ${activeKinds.size} 项 · 最近 $age"
    }
}

object BuiltinPlugin {
    private const val TAG = "BuiltinPlugin"
    private const val PKG = "com.example.carlauncher"
    private const val MANIFEST_VERSION = "1.4"

    private val handler = Handler(Looper.getMainLooper())
    private var started = false
    private var appCtx: Context? = null
    private var vehicle: VehicleDataBridge.Snapshot? = null
    internal val sceneObd = kotlinx.coroutines.flow.MutableStateFlow<VehicleDataBridge.Snapshot?>(null)
    private var vehicleKinds: List<VehicleDataBridge.Kind> = emptyList()

    /** 供设置页直接观察；放在主线程更新，读侧 Compose 自动重组 */
    var bridgeStatus by mutableStateOf(VehicleBridgeStatus())
        private set

    private val refreshRunnable = Runnable { push() }
    private val expiryRunnable = Runnable { expireVehicleIfStale() }

    private val vehicleReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == VehicleDataBridge.ACTION_VEHICLE_DATA) {
                onVehicleBroadcast(intent)
            }
        }
    }

    fun start(ctx: Context) {
        appCtx = ctx.applicationContext
        if (started) return
        started = true
        registerVehicleReceiver(appCtx ?: return)
        registerManifest(emptyList())
        push()
    }

    /** 给灵动岛状态推送/语音查询读取当前仍在有效期内的车况快照（无数据返回 null）。
     *  快照字段用 elapsedRealtime 计时，这里必须用同一时钟，不能用 System.currentTimeMillis。 */
    fun currentVehicle(): VehicleDataBridge.Snapshot? =
        vehicle?.fresh(SystemClock.elapsedRealtime())?.takeIf { it.hasAny }

    /** 路况卡打开导航，车况卡直达车况桥。 */
    fun onCardClick(ctx: Context, cardId: String, action: String? = null, uri: String? = null): Boolean =
        when (cardId) {
            "traffic" -> TrafficPlugin.openCard(ctx, cardId)
            "fuel", "soc", "coolant", "voltage", "rpm" -> runCatching {
                val launch = ctx.packageManager.getLaunchIntentForPackage("com.shanoye.obdbridge")
                    ?: return@runCatching false
                ctx.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrDefault(false)
            else -> false
        }

    private fun registerVehicleReceiver(ctx: Context) {
        runCatching {
            val filter = IntentFilter(VehicleDataBridge.ACTION_VEHICLE_DATA)
            com.example.carlauncher.util.EcosystemIpc.registerReceiver(ctx, vehicleReceiver, filter)
        }.onFailure { Log.w(TAG, "车况数据接收器注册失败", it) }
    }

    private fun registerManifest(kinds: List<VehicleDataBridge.Kind>) {
        runCatching {
            CardPlugins.registerInternal(PKG, buildManifest(kinds))
        }.onFailure { Log.w(TAG, "内置插件注册失败", it) }
    }

    private fun buildManifest(kinds: List<VehicleDataBridge.Kind>): String = JSONObject().apply {
        put("protocol", 3)
        put("name", "山野工具")
        put("version", MANIFEST_VERSION)
        put("cards", JSONArray().apply {
            put(JSONObject().apply {
                put("id", "uptime"); put("title", "运行时长"); put("hint", "车机本次开机后已运行时间")
                put("w", 3); put("h", 2); put("ttl", 600)
            })
            put(JSONObject().apply {
                put("id", "memory"); put("title", "运行内存"); put("hint", "当前系统内存占用与可用内存")
                put("w", 3); put("h", 2); put("ttl", 600)
            })
            kinds.forEach { kind -> put(vehicleCardSpec(kind)) }
        })
        put("settings", JSONArray().apply {
            put(JSONObject().apply {
                put("key", "refresh_sec"); put("label", "刷新间隔"); put("type", "choice")
                put("default", "30"); put("options", JSONArray(listOf("15", "30", "60")))
            })
        })
    }.toString()

    private fun vehicleCardSpec(kind: VehicleDataBridge.Kind): JSONObject = JSONObject().apply {
        put("id", VehicleDataBridge.idOf(kind))
        put("w", 3); put("h", 2); put("ttl", 60)
        when (kind) {
            VehicleDataBridge.Kind.FUEL -> {
                put("title", "剩余油量"); put("hint", "来自车况数据桥的油量百分比")
            }
            VehicleDataBridge.Kind.SOC -> {
                put("title", "剩余电量"); put("hint", "动力电池电量，来自车况数据桥")
            }
            VehicleDataBridge.Kind.COOLANT -> {
                put("title", "冷却液温度"); put("hint", "发动机水温，来自车况数据桥")
            }
            VehicleDataBridge.Kind.VOLTAGE -> {
                put("title", "控制模块电压"); put("hint", "车辆供电电压，来自车况数据桥")
            }
            VehicleDataBridge.Kind.RPM -> {
                put("title", "发动机转速"); put("hint", "实时转速，来自车况数据桥")
            }
        }
    }

    private var lastSourceWasObd = false
    private fun onVehicleBroadcast(intent: Intent) {
        val obd = intent.getStringExtra("source") == "obdbridge"
        if (obd && intent.getBooleanExtra("session_ended", false)) {
            if (lastSourceWasObd) {
                clearVehicle()
                handler.removeCallbacks(expiryRunnable)
                bridgeStatus = bridgeStatus.copy(activeKinds = emptyList())
                lastSourceWasObd = false
            }
            return
        }
        // 车况过期判断使用单调时钟，系统校时/时区变更不会导致字段提前过期或长期不清理
        val now = SystemClock.elapsedRealtime()
        val fresh = VehicleDataBridge.parse(intent, now) ?: return
        val prev = vehicle.takeIf { lastSourceWasObd == obd }
        lastSourceWasObd = obd
        // merge 内部处理能源类型切换、整体断更和单字段宽限期，油车/电车字段不会串台
        val merged = VehicleDataBridge.merge(prev, fresh, now).fresh(now)
        if (!merged.hasAny) {
            clearVehicle()
            bridgeStatus = VehicleBridgeStatus(merged.energy, emptyList(), now)
            return
        }
        vehicle = merged
        sceneObd.value = merged.takeIf { obd }
        val kinds = VehicleDataBridge.kindsOf(merged)
        if (kinds != vehicleKinds) {
            vehicleKinds = kinds
            registerManifest(kinds)
        }
        pushVehicle(merged, kinds)
        bridgeStatus = VehicleBridgeStatus(merged.energy, kinds, now)
        // 车况主动提醒在桌面侧统一做阈值/回差/冷却，再复用灵动岛气泡队列
        IslandAlerts.onVehicle(appCtx, IslandScenePolicy.from(merged.fresh(now)))
        scheduleVehicleExpiry()
    }

    private fun clearVehicle() {
        vehicle = null
        sceneObd.value = null
        if (vehicleKinds.isNotEmpty()) {
            vehicleKinds = emptyList()
            registerManifest(emptyList())
        }
    }

    private fun scheduleVehicleExpiry() {
        handler.removeCallbacks(expiryRunnable)
        val snap = vehicle ?: return
        val next = snap.nextExpiryMs() ?: return
        val remaining = (next - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        handler.postDelayed(expiryRunnable, remaining + 120L)
    }

    private fun expireVehicleIfStale() {
        val snap = vehicle ?: return
        val now = SystemClock.elapsedRealtime()
        val fresh = snap.fresh(now)
        if (!fresh.hasAny) {
            clearVehicle()
            bridgeStatus = bridgeStatus.copy(activeKinds = emptyList())
            return
        }
        if (fresh != snap) {
            vehicle = fresh
            val kinds = VehicleDataBridge.kindsOf(fresh)
            if (kinds != vehicleKinds) {
                vehicleKinds = kinds
                registerManifest(kinds)
            }
            pushVehicle(fresh, kinds)
            bridgeStatus = bridgeStatus.copy(energy = fresh.energy, activeKinds = kinds)
        }
        scheduleVehicleExpiry()
    }

    private fun pushVehicle(snap: VehicleDataBridge.Snapshot, kinds: List<VehicleDataBridge.Kind>) {
        kinds.forEach { kind ->
            val card = runCatching { vehicleCardData(snap, kind) }.getOrNull() ?: return@forEach
            CardPlugins.pushInternalData(PKG, card.toString())
        }
    }

    private fun vehicleCardData(snap: VehicleDataBridge.Snapshot, kind: VehicleDataBridge.Kind): JSONObject? {
        val o = JSONObject()
        when (kind) {
            VehicleDataBridge.Kind.FUEL -> {
                val pct = snap.fuelPct?.roundToInt() ?: return null
                o.put("id", "fuel")
                o.put("value", "$pct%")
                o.put("label", "剩余油量")
                o.put("subtitle", "车况数据桥实时读取")
                o.put("progress", (pct / 100f).toDouble())
                o.put("color", if (pct <= 15) "#EF4444" else "#F59E0B")
                if (pct <= 15) o.put("badge", "偏低")
                o.put("pinned", JSONObject().apply { put("title", "油量"); put("value", "$pct%") })
            }
            VehicleDataBridge.Kind.SOC -> {
                val pct = snap.socPct?.roundToInt() ?: return null
                o.put("id", "soc")
                o.put("value", "$pct%")
                o.put("label", "剩余电量")
                o.put("subtitle", "动力电池荷电状态")
                o.put("progress", (pct / 100f).toDouble())
                o.put("color", if (pct <= 20) "#EF4444" else "#22C55E")
                if (pct <= 20) o.put("badge", "偏低")
                o.put("pinned", JSONObject().apply { put("title", "电量"); put("value", "$pct%") })
            }
            VehicleDataBridge.Kind.COOLANT -> {
                val c = snap.coolantC ?: return null
                val hot = c >= 105
                o.put("id", "coolant")
                o.put("value", c.toString())
                o.put("unit", "°C")
                o.put("label", "冷却液温度")
                o.put("subtitle", if (hot) "水温偏高，请留意" else "发动机冷却液温度")
                o.put("progress", ((c - 40f) / 80f).coerceIn(0f, 1f).toDouble())
                o.put("color", if (hot) "#EF4444" else "#22C55E")
                if (hot) o.put("badge", "偏高")
                o.put("pinned", JSONObject().apply { put("title", "水温"); put("value", "${c}°C") })
            }
            VehicleDataBridge.Kind.VOLTAGE -> {
                val v = snap.voltageV ?: return null
                val low = v < 12.0f
                o.put("id", "voltage")
                o.put("value", String.format(Locale.US, "%.1f", v))
                o.put("unit", "V")
                o.put("label", "控制模块电压")
                o.put("subtitle", if (low) "控制模块电压偏低" else "车辆供电电压")
                o.put("progress", ((v - 10f) / 5f).coerceIn(0f, 1f).toDouble())
                o.put("color", if (low) "#EF4444" else "#38BDF8")
                if (low) o.put("badge", "偏低")
                o.put("pinned", JSONObject().apply { put("title", "电压"); put("value", String.format(Locale.US, "%.1fV", v)) })
            }
            VehicleDataBridge.Kind.RPM -> {
                val rpm = snap.rpm ?: return null
                o.put("id", "rpm")
                o.put("value", rpm.toString())
                o.put("unit", "转/分")
                o.put("label", "发动机转速")
                o.put("subtitle", "实时转速")
                o.put("progress", (rpm / 7000f).coerceIn(0f, 1f).toDouble())
                o.put("color", "#8B5CF6")
            }
        }
        return o
    }

    private fun push() {
        val ctx = appCtx ?: return
        val pack = CardPlugins.packs[PKG] ?: return
        if (!CardPlugins.isEnabled(PKG)) return

        val upMs = SystemClock.elapsedRealtime()
        val h = upMs / 3_600_000L
        val m = (upMs / 60_000L) % 60
        val upText = "${h}时${m}分"
        val upShort = if (h > 0) "${h}h${m}m" else "${m}m"
        CardPlugins.pushInternalData(PKG, JSONObject().apply {
            put("id", "uptime")
            put("value", upText)
            put("label", "已运行")
            put("subtitle", "自本次开机起持续计时")
            put("progress", ((upMs % 3_600_000L) / 3_600_000f).toDouble())
            put("color", "#35D0A5")
            put("pinned", JSONObject().apply {
                put("title", "已运行"); put("value", upShort)
            })
        }.toString())

        // 运行内存：ActivityManager 真实读数；读取失败则不下发“0%”之类的假数据
        val memInfo = runCatching {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            if (mi.totalMem > 0L) {
                val used = (mi.totalMem - mi.availMem).coerceAtLeast(0L)
                val frac = (used.toDouble() / mi.totalMem.toDouble()).coerceIn(0.0, 1.0)
                Triple(frac, used, mi.totalMem)
            } else null
        }.getOrNull()
        if (memInfo != null) {
            val usedPct = (memInfo.first * 100).toInt()
            val usedGb = memInfo.second / 1024.0 / 1024.0 / 1024.0
            val totalGb = memInfo.third / 1024.0 / 1024.0 / 1024.0
            CardPlugins.pushInternalData(PKG, JSONObject().apply {
                put("id", "memory")
                put("value", "$usedPct%")
                put("label", "内存占用")
                put("subtitle", String.format(Locale.US, "已用 %.1f / %.1f GB", usedGb, totalGb))
                put("progress", memInfo.first)
                put("color", if (memInfo.first > 0.85) "#EF4444" else "#38BDF8")
                put("pinned", JSONObject().apply {
                    put("title", "内存"); put("value", "$usedPct%")
                })
            }.toString())
        }

        // 车况卡片按广播即时刷新；这里只做一次兜底续推，保持数据在 TTL 内
        val snap = vehicle?.fresh(System.currentTimeMillis())
        if (snap != null && snap.hasAny) {
            pushVehicle(snap, vehicleKinds)
        }

        val refreshSpec = pack.settings.firstOrNull { it.key == "refresh_sec" }
        val sec = (refreshSpec?.let { CardPlugins.settingValue(ctx, PKG, it) }?.toLongOrNull() ?: 30L)
            .coerceIn(15L, 60L)
        handler.removeCallbacks(refreshRunnable)
        handler.postDelayed(refreshRunnable, sec * 1000L)
    }
}
