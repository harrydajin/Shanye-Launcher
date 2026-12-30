package com.shanoye.obdbridge

import android.app.*
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock

internal object BridgeRuntime {
    @Volatile var owner: Thread? = null
    @Volatile var status = "未启动"
    @Volatile var protocol = ""
    @Volatile var adapterVolts: Float? = null
    @Volatile var trends: Map<String, List<TrendSample>> = emptyMap()
    @Volatile var lastBroadcastAt = 0L
    @Volatile var readings: Map<String, Pair<Number, Long>> = emptyMap()

    fun clear() {
        readings = emptyMap()
        lastBroadcastAt = 0L
        trends = emptyMap()
        protocol = ""
        adapterVolts = null
    }
}

class ObdBridgeService : Service() {
    companion object {
        const val ACTION_START = "com.shanoye.obdbridge.action.START"
        const val ACTION_STOP = "com.shanoye.obdbridge.action.STOP"
        private const val CHANNEL_ID = "obdbridge"
        private const val NOTIF_ID = 4211
    }

    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var link: ElmLink? = null
    private var worker: Thread? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopBridge()
            stopSelf()
            return START_NOT_STICKY
        }
        if (worker != null) return START_STICKY
        if (!hasBtPermission() || getSharedPreferences("obdbridge", MODE_PRIVATE)
                .getString("device_mac", "").isNullOrBlank()) {
            BridgeRuntime.status = "请先授权蓝牙并选择适配器"
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForegroundCompat()
        } catch (_: RuntimeException) {
            BridgeRuntime.status = "启动受限，请检查附近设备权限后从应用内启动"
            stopSelf()
            return START_NOT_STICKY
        }
        BridgeRuntime.clear()
        BridgeRuntime.status = "准备连接…"
        val thread = Thread({ runLoop() }, "obd-bridge")
        worker = thread
        BridgeRuntime.owner = thread
        thread.start()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopBridge()
        super.onDestroy()
    }

    private fun stopBridge() {
        val thread = worker ?: return
        worker = null
        synchronized(BridgeRuntime) {
            if (BridgeRuntime.owner === thread) {
                BridgeRuntime.owner = null
                endSession()
                BridgeRuntime.status = "已停止"
            }
        }
        thread.interrupt()
        runCatching { link?.close() }
        link = null
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CHANNEL_ID, "车况桥", NotificationManager.IMPORTANCE_LOW).apply {
            description = "连接 ELM327 并上报车况读数"
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun startForegroundCompat() {
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif: Notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bridge)
            .setContentTitle("山野车况桥")
            .setContentText("正在连接或读取 OBD 数据，点按查看状态")
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun hasBtPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= 31) {
            checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    private fun active() = Thread.currentThread() === BridgeRuntime.owner &&
        !Thread.currentThread().isInterrupted

    private fun runLoop() {
        val prefs = getSharedPreferences("obdbridge", MODE_PRIVATE)
        val ble = prefs.getBoolean("ble", false)
        val mac = prefs.getString("device_mac", "").orEmpty()
        var failures = 0
        while (active()) {
            var channel: ElmLink? = null
            try {
                if (!hasBtPermission()) throw SecurityException()
                val bt = BluetoothAdapter.getDefaultAdapter() ?: error("系统未提供蓝牙服务")
                if (!bt.isEnabled) error("请打开蓝牙")
                val device = bt.getRemoteDevice(mac)
                synchronized(BridgeRuntime) {
                    if (!active()) return
                    BridgeRuntime.status = if (ble) "正在连接 BLE 串口…" else "正在连接经典蓝牙…"
                }
                channel = if (ble) BleElm(applicationContext, device) else ClassicElm(device)
                link = channel
                if (!active()) break
                val deadline = Runnable { if (link === channel) runCatching { channel.close() } }
                // 经典蓝牙 connect() 没有超时参数，停止和超时都由关闭 socket 唤醒。
                if (!ble) handler.postDelayed(deadline, 15000)
                try { channel.connect() } finally { handler.removeCallbacks(deadline) }
                if (!active()) break
                val session = ElmSession(channel)
                session.initialize {
                    synchronized(BridgeRuntime) {
                        if (!active()) throw InterruptedException()
                        BridgeRuntime.status = it
                        BridgeRuntime.adapterVolts = session.adapterVolts
                    }
                }
                if (!active()) break
                synchronized(BridgeRuntime) {
                    if (!active()) return
                    BridgeRuntime.protocol = session.protocol
                    BridgeRuntime.status = "ELM327 已连接，正在读取车辆数据…"
                }
                val samples = mutableMapOf<String, Pair<Number, Long>>()
                val history = ReadingHistory()
                var lastUpdate = 0L
                while (active()) {
                    val desktop = mutableMapOf<String, Number>()
                    val gotData = session.poll { item, value ->
                        if (!active()) throw InterruptedException()
                        val stamp = SystemClock.elapsedRealtime()
                        samples[item.key] = value to stamp
                        history.record(item.key, stamp, value)
                        lastUpdate = stamp
                        if (item.key in desktopFields) desktop[item.key] = value
                    }
                    if (!active()) break
                    synchronized(BridgeRuntime) {
                        if (!active()) return
                        val now = SystemClock.elapsedRealtime()
                        BridgeRuntime.adapterVolts = session.adapterVolts
                        BridgeRuntime.readings = samples.toMap()
                        if (gotData) {
                            failures = 0
                            BridgeRuntime.trends = history.snapshot()
                            BridgeRuntime.status = "已连接车辆 · 正在读取实时数据"
                        } else if (lastUpdate == 0L || now - lastUpdate >= 12000L) {
                            BridgeRuntime.status = "适配器已响应，车辆暂无数据，请检查点火状态"
                        }
                        // 慢响应时也不把上一轮或过期的读数当作新数据。
                        desktop.keys.removeAll { now - samples.getValue(it).second >= 12000L }
                        if (desktop.isNotEmpty()) {
                            broadcast(desktop, samples)
                            BridgeRuntime.lastBroadcastAt = System.currentTimeMillis()
                        }
                    }
                    Thread.sleep(550)
                }
            } catch (_: InterruptedException) {
                break
            } catch (e: Exception) {
                if (!active()) break
                val reason = if (e is SecurityException) "请授予附近设备权限"
                    else e.message?.take(65) ?: "连接中断"
                val seconds = listOf(3, 6, 12, 20)[failures.coerceAtMost(3)]
                failures++
                synchronized(BridgeRuntime) {
                    if (!active()) return
                    endSession()
                    BridgeRuntime.status = "$reason · ${seconds} 秒后重试"
                }
                runCatching { channel?.close() }
                try { Thread.sleep(seconds * 1000L) } catch (_: InterruptedException) { break }
            } finally {
                runCatching { channel?.close() }
                if (link === channel) link = null
            }
        }
    }

    private val desktopFields = setOf("rpm", "speed_kph", "coolant_c", "fuel_pct", "voltage_v")

    private fun endSession() {
        if (BridgeRuntime.lastBroadcastAt != 0L) {
            runCatching {
                sendBroadcast(Intent("com.example.carlauncher.VEHICLE_DATA").setPackage("com.example.carlauncher")
                    .putExtra("source", "obdbridge").putExtra("session_ended", true))
            }
        }
        BridgeRuntime.clear()
    }

    private fun broadcast(values: Map<String, Number>, samples: Map<String, Pair<Number, Long>>) {
        val i = Intent("com.example.carlauncher.VEHICLE_DATA").setPackage("com.example.carlauncher")
        i.putExtra("energy", "fuel")
        i.putExtra("source", "obdbridge")
        values.forEach { (k, v) ->
            if (v is Int) i.putExtra(k, v) else i.putExtra(k, v.toFloat())
            i.putExtra("${k}_sample_ms", samples.getValue(k).second)
        }
        sendBroadcast(i)
    }
}
