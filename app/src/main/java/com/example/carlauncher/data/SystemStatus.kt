package com.example.carlauncher.data

import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.telephony.TelephonyManager

/**
 * 状态栏那几个图标背后的真状态。
 *
 * 之前它们永远是同一个样子 —— 纯装饰。车机上 WiFi 断没断、蓝牙开没开是
 * 一眼要看到的信息，不能画个图标糊弄。
 */
object SystemStatus {

    /**
     * WiFi 是否真的连着热点/路由器。
     *
     * 原先最后还兜了一层 `WifiManager.isWifiEnabled`：只要 WiFi 开关开着、
     * 哪怕根本没连上热点也返回 true，导致状态栏连接前后都亮着不变。
     * 只看 WiFi 开关不行，必须确认当前确实有一个处于连接状态的 WIFI 网络。
     *
     * 仍扫全部网络而不是只看 activeNetwork：车机上 WiFi 常是"连着但不出外网"
     * 的热点，这时默认网络可能是流量卡，但 WiFi 确实连着，要算连上。
     */
    fun isWifiConnected(ctx: Context): Boolean = runCatching {
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java)
        if (wm?.isWifiEnabled != true) return false
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val nets = cm.allNetworks
        for (n in nets) {
            val caps = cm.getNetworkCapabilities(n) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            // 有 WIFI transport 的网络还要确认它确实处于 CONNECTED，
            // 避免极端情况下枚举到正在断开的残留 NetworkAgent。
            val info = cm.getNetworkInfo(n)
            if (info == null || info.isConnected) return true
        }
        false
    }.getOrDefault(false)

    /**
     * 标准蓝牙连接状态（兜底）。车机蓝牙 App 的状态走 [CarBt]；
     * 只有拿不到车机 IPC 时才看系统蓝牙是否真的连着设备，不能再拿
     * adapter.isEnabled 冒充——适配器开机后一直开着，手机没连也亮。
     */
    fun isBluetoothConnected(ctx: Context): Boolean = runCatching {
        if (CarBt.available) return CarBt.connected
        // Android 12+ 读取蓝牙适配器和连接状态需要运行时权限
        if (android.os.Build.VERSION.SDK_INT >= 31 &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                ctx, android.Manifest.permission.BLUETOOTH_CONNECT
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return false
        val bm = ctx.getSystemService(BluetoothManager::class.java) ?: return false
        val adapter = bm.adapter ?: return false
        if (!adapter.isEnabled) return false
        val profiles = intArrayOf(
            BluetoothProfile.A2DP,
            BluetoothProfile.HEADSET
        )
        profiles.any { adapter.getProfileConnectionState(it) == android.bluetooth.BluetoothAdapter.STATE_CONNECTED }
    }.getOrDefault(false)

    /**
     * 移动网络信号格数 0..4，-1 表示没卡/没服务。
     *
     * 读的是 `TelephonyManager.signalStrength.level`，需要 READ_PHONE_STATE；
     * 没授权就返回 -1，顶栏画一排暗格，不会谎报有信号。
     */
    fun cellularLevel(ctx: Context): Int = runCatching {
        val tm = ctx.getSystemService(TelephonyManager::class.java) ?: return -1
        if (tm.simState != TelephonyManager.SIM_STATE_READY) return -1
        if (android.os.Build.VERSION.SDK_INT < 28) return -1
        val ss = tm.signalStrength ?: return 0
        ss.level.coerceIn(0, 4)
    }.getOrDefault(-1)

    /** 真插了张能用的 SIM 卡（车机那张流量卡） */
    fun isSimReady(ctx: Context): Boolean = runCatching {
        val tm = ctx.getSystemService(TelephonyManager::class.java) ?: return false
        tm.simState == TelephonyManager.SIM_STATE_READY
    }.getOrDefault(false)

    /** 0–100，拿不到返回 -1 */
    fun batteryPercent(ctx: Context): Int = runCatching {
        val bm = ctx.getSystemService(BatteryManager::class.java)
        bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
    }.getOrDefault(-1)

    /** 是否正在充电：车机上这条一直为 true，可以用来区分"通着电"还是"熄火" */
    fun isCharging(ctx: Context): Boolean = runCatching {
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val status = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS) ?: -1
        status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }.getOrDefault(false)
}
