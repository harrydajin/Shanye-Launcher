@file:Suppress("MissingPermission", "DEPRECATION")

package com.shanoye.obdbridge

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.*
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.*
import android.provider.Settings
import android.util.TypedValue
import android.view.View
import android.widget.*

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("obdbridge", MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private val bt get() = BluetoothAdapter.getDefaultAdapter()
    private var ble = true
    private var selectedMac = ""
    private var scanning: ScanCallback? = null
    private val found = linkedMapOf<String, String>()
    private val fields = mutableMapOf<String, TextView>()
    private val trends = mutableMapOf<String, MetricTrend>()
    private lateinit var state: TextView
    private lateinit var detail: TextView
    private lateinit var selected: TextView
    private lateinit var hint: TextView
    private lateinit var choices: RadioGroup
    private lateinit var mode: RadioGroup
    private lateinit var scan: Button
    private lateinit var connect: Button
    private lateinit var setup: View
    private lateinit var overview: LinearLayout
    private lateinit var previewButton: Button
    private var previousLayout: VehicleOverview.Layout? = null
    private var preview = false
    private var expanded = false
    private val demo = mapOf<String, Number>(
        "fuel_pct" to 62f, "coolant_c" to 88, "voltage_v" to 13.9f, "rpm" to 820,
        "speed_kph" to 0, "load_pct" to 19f, "throttle_pct" to 12.3f, "intake_c" to 29, "adapter_v" to 13.8f, "monitor" to 0
    )
    private val demoTrends by lazy {
        mapOf(
            "coolant_c" to listOf(81f,81f,82f,83f,83f,84f,84f,85f,86f,86f,87f,88f,88f),
            "voltage_v" to listOf(13.8f,13.93f,13.97f,13.83f,13.79f,13.91f,13.9f,14.02f,13.87f,13.85f,13.97f,13.94f,13.9f)
        ).mapValues { (_, samples) -> samples.mapIndexed { i, v -> TrendSample(i * 5000L, v) } }
    }
    private var pendingAction = ""
    private val stopScan = Runnable { finishScan() }
    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 600)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedMac = prefs.getString("device_mac", "").orEmpty()
        ble = prefs.getBoolean("ble", selectedMac.isBlank())
        val wide = resources.configuration.screenWidthDp >= 740
        val bg = Color.parseColor("#101923")
        window.statusBarColor = bg
        window.navigationBarColor = bg
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(if (wide) 22 else 15)
            setPadding(p, dp(if (wide) 24 else 14), p, dp(22))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(bg)
            isFillViewport = true
            addView(root)
        })
        state = label("", 16f, accent)
        detail = label("", 14f)
        selected = label("", 15f, Color.WHITE)
        hint = label("", 14f)
        choices = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        scan = action("") {
            if (scanning != null) finishScan() else request("scan")
        }
        connect = action("开始读取", true) {
            if (preview) {
                preview = false
                refresh()
            } else if (BridgeRuntime.owner != null) {
                stopService(Intent(this, ObdBridgeService::class.java))
            } else if (selectedMac.isNotBlank()) request("connect")
            else request("scan")
        }
        val title = LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(label("山野车况桥", 24f, Color.WHITE).apply { setTypeface(typeface, Typeface.BOLD) },
                LinearLayout.LayoutParams(0, -2, 1f))
            addView(connect, LinearLayout.LayoutParams(dp(if (wide) 170 else 124), -2))
        }
        title.minimumHeight = dp(50)
        root.addView(title)
        root.addView(state)
        root.addView(detail)
        root.addView(space(if (wide) 22 else 12))
        val left = card().apply {
            addView(sectionTitle("连接适配器"))
            addView(label("先选择连接方式，再选择你的 OBD 设备。", 15f))
            addView(space(12))
            mode = RadioGroup(this@MainActivity).apply {
                orientation = RadioGroup.HORIZONTAL
                for ((i, name) in listOf("蓝牙 LE", "经典蓝牙").withIndex()) {
                    addView(radio(name).apply { isChecked = (i == 0) == ble },
                        RadioGroup.LayoutParams(0, -2, 1f))
                }
                setOnCheckedChangeListener { group, id ->
                    if (id == -1) return@setOnCheckedChangeListener
                    val newBle = group.getChildAt(0).id == id
                    if (newBle != ble) {
                        finishScan()
                        ble = newBle
                        selectedMac = prefs.getString(if (ble) "last_ble" else "last_classic", "").orEmpty()
                        saveDevice(selectedMac, prefs.getString("name_$selectedMac", "").orEmpty())
                        showMode()
                    }
                }
            }
            addView(mode)
            addView(selected)
            addView(space(10))
            addView(pair(true, scan, action("蓝牙设置") {
                runCatching { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                    .onFailure { toast("请从系统设置打开蓝牙") }
            }))
            addView(space(6))
            addView(hint)
            addView(choices)
            addView(CheckBox(this@MainActivity).apply {
                text = "开机自动连接已选设备"
                minHeight = dp(46)
                setTextColor(Color.WHITE)
                buttonTintList = ColorStateList.valueOf(accent)
                isChecked = prefs.getBoolean("auto_start", false)
                setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("auto_start", checked).apply() }
            })
        }
        val right = card().apply {
            addView(sectionTitle("车况概览"))
            addView(label("油量与近期趋势", 15f))
            addView(space(15))
            listOf("fuel_pct", "coolant_c", "voltage_v").forEach {
                addView(metricHeader(it))
                addView(space(10))
            }
            addView(label("连接后只展示车辆支持的项目，常用读数会同步到灵动岛概览。", 14f))
            addView(space(12))
            previewButton = action("预览车况") {
                if (BridgeRuntime.owner == null) {
                    finishScan()
                    preview = true
                    refresh()
                }
            }
            addView(previewButton)
        }
        setup = pair(wide, left, right)
        root.addView(setup)
        overview = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(overview)
        if (selectedMac.isNotBlank()) saveDevice(selectedMac, prefs.getString("device_name", "").orEmpty())
        showMode()
        refresh()
    }

    private fun radio(name: String) = RadioButton(this).apply {
        id = View.generateViewId()
        text = name
        minHeight = dp(46)
        textSize = 15f
        setTextColor(Color.WHITE)
        buttonTintList = ColorStateList.valueOf(accent)
    }

    private fun saveDevice(address: String, name: String) {
        selectedMac = address
        val edit = prefs.edit().putBoolean("ble", ble).putString("device_mac", address)
            .putString("device_name", name).putString(if (ble) "last_ble" else "last_classic", address)
        if (address.isNotBlank()) edit.putString("name_$address", name)
        edit.apply()
        refresh()
    }

    private fun showMode() {
        found.clear()
        choices.removeAllViews()
        choices.clearCheck()
        scan.text = if (ble) "扫描设备" else "已配对设备"
        hint.text = if (ble) "在这里选择 BLE 适配器，无需先在系统中配对。"
            else "请先完成系统配对，再查看已配对设备。"
    }

    private fun request(action: String) {
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) {
            permissions += Manifest.permission.BLUETOOTH_CONNECT
            if (ble && action == "scan") permissions += Manifest.permission.BLUETOOTH_SCAN
        } else if (ble && action == "scan") permissions += Manifest.permission.ACCESS_FINE_LOCATION
        val missing = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            pendingAction = action
            requestPermissions(missing.toTypedArray(), REQ_PERM)
            return
        }
        if (action == "scan") discover() else startReading()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERM) return
        val action = pendingAction
        pendingAction = ""
        if (action.isBlank()) return
        if (grantResults.isEmpty() || grantResults.any { it != PackageManager.PERMISSION_GRANTED }) {
            hint.text = if (Build.VERSION.SDK_INT >= 31) "需要允许附近设备权限才能使用蓝牙。"
                else "Android 11 及以下扫描蓝牙需要位置权限。"
        } else request(action)
    }
    private fun discover() {
        if (BridgeRuntime.owner != null) return
        finishScan()
        showMode()
        val adapter = bt
        if (adapter == null || !runCatching { adapter.isEnabled }.getOrDefault(false)) {
            hint.text = "系统蓝牙不可用，请先打开蓝牙。"
            return
        }
        if (!ble) {
            val paired = runCatching { adapter.bondedDevices.toList() }.getOrDefault(emptyList())
            for (dev in paired) addDevice(dev.address, runCatching { dev.name }.getOrNull())
            hint.text = if (paired.isEmpty()) "没有已配对设备，请打开蓝牙设置。" else "请选择已配对的 OBD 设备。"
            return
        }
        if (Build.VERSION.SDK_INT < 31 && Settings.Secure.getInt(contentResolver,
                Settings.Secure.LOCATION_MODE, 0) == 0) {
            hint.text = "扫描 BLE 需要打开系统定位开关。"
            return
        }
        val scanner = runCatching { adapter.bluetoothLeScanner }.getOrNull()
        if (scanner == null) {
            hint.text = "系统没有提供 BLE 扫描服务。"
            return
        }
        val callback = object : ScanCallback() {
            override fun onScanResult(type: Int, result: ScanResult) {
                if (scanning !== this) return
                val address = result.device.address
                val name = result.scanRecord?.deviceName ?: runCatching { result.device.name }.getOrNull()
                addDevice(address, name)
            }
            override fun onScanFailed(errorCode: Int) {
                if (scanning !== this) return
                finishScan()
                hint.text = "扫描失败 ($errorCode)，请稍后重试或检查系统蓝牙。"
            }
        }
        scanning = callback
        hint.text = "正在扫描附近设备，OBD 和 ELM 设备优先显示…"
        scan.text = "停止扫描"
        runCatching {
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
            handler.postDelayed(stopScan, 12000)
        }.onFailure {
            finishScan()
            hint.text = "无法启动 BLE 扫描，请检查系统权限。"
        }
    }

    private val obdName = Regex("obd|elm|vlink|vgate|veepeak|carista|icar|viecar", RegexOption.IGNORE_CASE)
    private fun addDevice(mac: String, name: String?) {
        val named = name?.trim()?.take(48).orEmpty()
        val old = found[mac]
        if (old != null && (old.isNotBlank() || named.isBlank())) return
        val preferred = obdName.containsMatchIn(named)
        if (old == null && found.size >= 40 && !preferred && mac != selectedMac) return
        found[mac] = named
        val title = named.ifBlank { "未命名设备" } + "  ·  " + mac.replace(":", "").takeLast(4)
        if (old != null) choices.findViewWithTag<RadioButton>(mac)?.let { choices.removeView(it) }
        val button = radio(title).apply {
            tag = mac
            isChecked = mac == selectedMac
            if (preferred) setTextColor(accent)
            setOnClickListener {
                if (BridgeRuntime.owner != null) return@setOnClickListener
                finishScan()
                saveDevice(mac, named)
                this@MainActivity.hint.text = "已选中，点击上方「开始读取」连接。"
            }
        }
        if (preferred || mac == selectedMac) choices.addView(button, 0) else choices.addView(button)
    }

    private fun finishScan() {
        val callback = scanning ?: return
        scanning = null
        handler.removeCallbacks(stopScan)
        runCatching { bt?.bluetoothLeScanner?.stopScan(callback) }
        scan.text = "扫描设备"
        hint.text = if (found.isEmpty()) "未发现设备。请检查适配器供电并断开其他手机的连接。"
            else "扫描结束，共发现 ${found.size} 台设备。"
    }

    private fun startReading() {
        if (selectedMac.isBlank() || BridgeRuntime.owner != null) return
        finishScan()
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("asked_notification", false) &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean("asked_notification", true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_PERM + 1)
        }
        runCatching { startForegroundService(Intent(this, ObdBridgeService::class.java)
            .setAction(ObdBridgeService.ACTION_START)) }.onFailure { toast("请检查蓝牙和前台服务权限") }
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    override fun onPause() {
        finishScan()
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    private fun TextView.update(value: String) { if (text.toString() != value) text = value }

    private fun refresh() {
        val running = BridgeRuntime.owner != null
        scan.isEnabled = !running
        if (running) preview = false
        previewButton.isEnabled = !running
        for (i in 0 until mode.childCount) mode.getChildAt(i).isEnabled = !running
        choices.visibility = if (running) View.GONE else View.VISIBLE
        connect.visibility = if (running || preview || selectedMac.isNotBlank()) View.VISIBLE else View.GONE
        connect.update(when {
            preview -> "退出预览"
            running -> "停止读取"
            selectedMac.isBlank() -> if (ble) "扫描设备" else "选择设备"
            else -> "开始读取"
        })
        state.setTextColor(if (preview) Color.parseColor("#FFD393") else accent)
        state.update(when {
            preview -> "示例数据  ·  未连接车辆，预览不会同步至桌面或灵动岛"
            !running && BridgeRuntime.status == "未启动" -> "未连接车辆  ·  请先断开手机与适配器的连接"
            else -> BridgeRuntime.status
        })
        selected.update(if (selectedMac.isBlank()) "尚未选择设备" else
            prefs.getString("device_name", "").orEmpty().ifBlank { "已保存设备" } + " · " +
                selectedMac.replace(":", "").takeLast(4))
        val now = SystemClock.elapsedRealtime()
        val values = if (preview) demo else BridgeRuntime.readings
            .filterValues { running && now - it.second in 0L until 12000L }
            .mapValues { it.value.first }
        val showing = values.isNotEmpty()
        setup.visibility = if (showing) View.GONE else View.VISIBLE
        overview.visibility = if (showing) View.VISIBLE else View.GONE
        if (!showing) {
            previousLayout = null
            expanded = false
        }
        val info = when {
            preview -> ""
            running && expanded -> listOfNotNull(BridgeRuntime.protocol.takeIf { it.isNotBlank() },
                BridgeRuntime.lastBroadcastAt.takeIf { it > 0 }?.let {
                    "上次发送到桌面 ${((System.currentTimeMillis() - it) / 1000).coerceAtLeast(0)} 秒前"
                }).joinToString("  ·  ")
            running && !showing -> BridgeRuntime.adapterVolts?.let {
                "适配器供电 " + ElmMetrics.display("adapter_v", it) + "  ·  等待车辆回传数据"
            }.orEmpty()
            else -> ""
        }
        detail.visibility = if (info.isEmpty()) View.GONE else View.VISIBLE
        detail.update(info)
        if (!showing) return
        val readings = if (preview) demo else BridgeRuntime.adapterVolts?.let { values + ("adapter_v" to it) } ?: values
        val layout = VehicleOverview.arrange(readings.keys)
        if (layout != previousLayout) {
            previousLayout = layout
            render(layout)
        }
        val history = if (preview) demoTrends else BridgeRuntime.trends
        fields.forEach { (key, field) ->
            val v = readings.getValue(key)
            field.update(ElmMetrics.display(key, v))
            if (key == "monitor") {
                field.setTextColor(if (v.toInt() != 0) Color.parseColor("#FFD393") else muted)
            }
            trends[key]?.show(v, history[key].orEmpty())
        }
    }

    override fun onBackPressed() {
        if (preview) {
            preview = false
            refresh()
        } else super.onBackPressed()
    }

    private fun metricInk(key: String) = when (key) {
            "fuel_pct" -> accent
            "coolant_c" -> Color.parseColor("#75DDD8")
            "voltage_v" -> Color.parseColor("#C1AFFF")
            else -> accent
        }

    private fun metricHeader(key: String) = LinearLayout(this).apply {
        gravity = android.view.Gravity.CENTER_VERTICAL
        addView(DashboardSymbol(this@MainActivity, key, metricInk(key)), dp(25), dp(25))
        addView(label(VehicleOverview.label(key), 16f, Color.WHITE),
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
    }

    private fun render(layout: VehicleOverview.Layout) {
        fields.clear()
        trends.clear()
        overview.removeAllViews()
        val columns = if (resources.configuration.screenWidthDp >= 670) 3 else
            if (resources.configuration.screenWidthDp >= 464) 2 else 1
        fun row(keys: List<String>, primary: Boolean) {
            val fit = if (!primary && resources.configuration.screenWidthDp >= 920) 4 else columns
            for (group in keys.chunked(fit)) {
                val cells = LinearLayout(this)
                group.forEachIndexed { index, key ->
                    val cell = card().apply {
                        if (primary) addView(metricHeader(key))
                        else addView(label(VehicleOverview.label(key), 14f))
                        addView(space(if (primary) 14 else 4))
                        addView(label("", if (primary) 36f else 22f, if (primary) Color.WHITE else accent).apply {
                            setTypeface(typeface, Typeface.BOLD)
                            setSingleLine()
                            setAutoSizeTextTypeUniformWithConfiguration(16, if (primary) 36 else 22, 1, TypedValue.COMPLEX_UNIT_SP)
                            fields[key] = this
                        }, LinearLayout.LayoutParams(-1, dp(if (primary) 52 else 34)))
                        if (primary && key in setOf("fuel_pct", "coolant_c", "voltage_v")) {
                            addView(space(12))
                            val trend = MetricTrend(this@MainActivity, key, metricInk(key))
                            trends[key] = trend
                            addView(trend, LinearLayout.LayoutParams(-1, dp(60)))
                        }
                    }
                    cells.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply {
                        if (index > 0) marginStart = dp(12)
                    })
                }
                overview.addView(cells)
                overview.addView(space(12))
            }
        }
        row(layout.primary, true)
        if (layout.monitor) {
            val lamp = label("", 16f).apply {
                background = surface("#182637", 14)
                setPadding(dp(20), dp(14), dp(20), dp(14))
            }
            fields["monitor"] = lamp
            overview.addView(lamp)
            overview.addView(space(12))
        }
        row(layout.secondary, false)
        if (layout.details.isNotEmpty() || !preview) {
            overview.addView(action(if (expanded) "收起详情  ↑" else "更多车辆详情  ↓") {
                expanded = !expanded
                previousLayout = null
                refresh()
            })
            if (expanded) {
                overview.addView(space(12))
                row(layout.details, false)
                if ("adapter_v" in layout.details) {
                    overview.addView(label("适配器供电由 ELM327 测得，控制模块电压由车辆上报。", 14f))
                }
            }
        }
    }

    private val accent = Color.parseColor("#87C8FF")
    private val muted = Color.parseColor("#B8C7DB")

    private fun label(value: String, size: Float = 15f, ink: Int = muted) = TextView(this).apply {
        text = value
        setTextColor(ink)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setLineSpacing(dp(3).toFloat(), 1f)
    }

    private fun sectionTitle(text: String) = label(text, 18f, Color.WHITE).apply {
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, 0, 0, dp(10))
    }

    private fun surface(fill: String, radius: Int = 18) = GradientDrawable().apply {
        setColor(Color.parseColor(fill))
        cornerRadius = dp(radius).toFloat()
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = surface("#1A293A")
        setPadding(dp(20), dp(18), dp(20), dp(18))
    }

    private fun action(title: String, primary: Boolean = false, onTap: (Button) -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        textSize = 15f
        setTextColor(if (primary) Color.parseColor("#102132") else accent)
        setTypeface(typeface, Typeface.BOLD)
        backgroundTintList = null
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
            surface(if (primary) "#87C8FF" else "#253D54", 13), null)
        minHeight = dp(50)
        setPadding(dp(8), dp(10), dp(8), dp(10))
        setOnClickListener { onTap(this) }
    }

    private fun pair(wide: Boolean, left: View, right: View) = LinearLayout(this).apply {
        orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        listOf(left, right).forEachIndexed { index, view ->
            val params = if (wide) LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            else LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            if (index == 1) {
                if (wide) params.marginStart = dp(14) else params.topMargin = dp(12)
            }
            addView(view, params)
        }
    }

    private fun space(height: Int) = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(height))
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQ_PERM = 4102
    }
}