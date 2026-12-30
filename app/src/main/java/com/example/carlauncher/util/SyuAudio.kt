package com.example.carlauncher.util

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.util.Log
import kotlin.math.ceil

/**
 * 车机主机音量通道。
 *
 * 这台车机的 Android 媒体流音量被系统服务固定回最大值，真正控制功放的是
 * com.syu.ms 的音频模块（主音量 0..36）。这里直接绑定它的 ToolkitService，
 * 通过 IRemoteModule 的 cmd(0, [volume]) 调主音量，效果与方向盘/面板音量键一致。
 *
 * 绑定失败时调用方回退到 AudioManager，不影响其它设备。
 */
object SyuAudio {
    private const val TAG = "SyuAudio"
    private const val MODULE_SOUND = 4
    private const val CMD_SET_VOLUME = 0
    private const val UPDATE_VOLUME = 2
    private const val PREFS = "syu_audio"
    private const val KEY_CURRENT = "current_volume"
    private val main = Handler(Looper.getMainLooper())

    // current 也可能是缓存或刚发出的目标值。只有回调样本能证明主机实际音量。
    data class Reading(val index: Int, val max: Int)
    @Volatile var confirmed: Reading? = null
        private set
    @Volatile var current: Int = -1
        private set
    @Volatile var maxVolume: Int = 36
        private set

    private var appContext: Context? = null
    private var prefs: android.content.SharedPreferences? = null
    private var toolkit: IBinder? = null
    private var module: IBinder? = null
    private var connecting = false
    private var pending: Int = -1
    private var pendingDelta: Int = 0

    private val callback = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == 1) {
                data.enforceInterface("com.syu.ipc.IModuleCallback")
                val updateCode = data.readInt()
                val ints = data.createIntArray()
                data.createFloatArray()
                data.createStringArray()
                if (ints != null && ints.isNotEmpty()) {
                    when (updateCode) {
                        UPDATE_VOLUME -> {
                            val v = ints[0].coerceIn(0, maxVolume)
                            confirmed = Reading(v, maxVolume)
                            current = v
                            prefs?.edit()?.putInt(KEY_CURRENT, v)?.apply()
                            Log.i(TAG, "volume callback -> $current")
                            val delta = pendingDelta
                            if (delta != 0) {
                                pendingDelta = 0
                                main.post {
                                    if (module != null) applyVolume(current + delta)
                                    else pendingDelta += delta
                                }
                            }
                        }
                        1 -> {
                            // 2 号音量码表的最大档位；部分车型会返回不同的上限
                            val h = ints[0]
                            if (h in 10..60) maxVolume = h
                        }
                    }
                }
                reply?.writeNoException()
                return true
            }
            return super.onTransact(code, data, reply, flags)
        }
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            connecting = false
            if (service == null) {
                Log.w(TAG, "toolkit service binder is null")
                return
            }
            runCatching {
                toolkit = service
                module = getRemoteModule(service, MODULE_SOUND)
                Log.i(TAG, "sound module bound -> $module")
                if (module != null) {
                    registerVolume()
                    val target = pending
                    pending = -1
                    if (target >= 0) applyVolume(target)
                }
            }.onFailure { Log.w(TAG, "bind sound module failed", it) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            Log.w(TAG, "toolkit service disconnected")
            confirmed = null
            module = null
            toolkit = null
            connecting = false
        }

        override fun onBindingDied(name: ComponentName?) {
            confirmed = null
            module = null
            toolkit = null
            connecting = false
        }
    }

    fun ensure(ctx: Context) {
        val app = ctx.applicationContext
        appContext = app
        if (prefs == null) {
            val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs = p
            if (current < 0) {
                val saved = p.getInt(KEY_CURRENT, -1)
                if (saved in 0..maxVolume) current = saved
            }
        }
        if (module != null || connecting) return
        connecting = true
        runCatching {
            val intent = android.content.Intent("com.syu.ms.toolkit").setPackage("com.syu.ms")
            val ok = app.bindService(intent, conn, Context.BIND_AUTO_CREATE)
            Log.i(TAG, "bind toolkit -> $ok")
            if (!ok) {
                connecting = false
                // 兜底：直接按组件绑定
                val cn = ComponentName("com.syu.ms", "app.ToolkitService")
                val ok2 = app.bindService(android.content.Intent().setComponent(cn), conn, Context.BIND_AUTO_CREATE)
                Log.i(TAG, "bind toolkit component -> $ok2")
                connecting = ok2
            }
        }.onFailure {
            connecting = false
            Log.w(TAG, "bind toolkit failed", it)
        }
    }

    /** 设置主音量，0..1。返回 true 表示已交给车机音频模块。 */
    fun setFraction(ctx: Context, fraction: Float): Boolean {
        return setIndex(ctx, (fraction.coerceIn(0f, 1f) * maxVolume).toInt())
    }

    /** 当前主音量是否已知，且车机音频模块已连接。 */
    fun hasBackend(): Boolean = module != null || connecting
    fun isReady(): Boolean = module != null && current in 0..maxVolume

    /** 直接设置主音量绝对档位，0..maxVolume。 */
    fun setIndex(ctx: Context, index: Int): Boolean {
        ensure(ctx)
        val target = index.coerceIn(0, maxVolume)
        pendingDelta = 0
        if (module == null) {
            if (!connecting) {
                pending = -1
                return false
            }
            pending = target
            // bindService 已经异步接起时，这个目标已排队，调用方不该再改 Android 子音量抵消它。
            return true
        }
        pending = -1
        return applyVolume(target)
    }

    /** 按当前主机音量做明显但平滑的相对调整；设备尚未回报音量时先排队。 */
    fun adjustByPercent(ctx: Context, percent: Int): Boolean {
        if (percent == 0) return true
        ensure(ctx)
        val step = ceil(maxVolume * (kotlin.math.abs(percent).coerceAtMost(100) / 100f))
            .toInt().coerceAtLeast(1)
        val delta = if (percent > 0) step else -step
        val base = when {
            current >= 0 -> current
            pending >= 0 -> pending
            else -> -1
        }
        if (base < 0) {
            if (module == null && !connecting) return false
            pendingDelta = (pendingDelta + delta).coerceIn(-maxVolume, maxVolume)
            return true
        }
        val appliedOrQueued = setIndex(ctx, base + delta)
        return appliedOrQueued || connecting
    }

    /** 当前主音量比例；未拿到车机模块数据时返回 null，由调用方走 Android 流音量兜底 */
    fun fractionOrNull(): Float? {
        val cur = current
        if (cur < 0) return null
        return (cur.toFloat() / maxVolume.coerceAtLeast(1)).coerceIn(0f, 1f)
    }

    private fun getRemoteModule(toolkit: IBinder, moduleCode: Int): IBinder? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken("com.syu.ipc.IRemoteToolkit")
            data.writeInt(moduleCode)
            toolkit.transact(1, data, reply, 0)
            reply.readException()
            reply.readStrongBinder()
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun registerVolume() {
        val m = module ?: return
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken("com.syu.ipc.IRemoteModule")
            data.writeStrongBinder(callback)
            data.writeInt(UPDATE_VOLUME)
            data.writeInt(1)
            m.transact(3, data, reply, 0)
            reply.readException()
        } catch (e: Throwable) {
            Log.w(TAG, "register volume failed", e)
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun applyVolume(target: Int): Boolean {
        val m = module ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken("com.syu.ipc.IRemoteModule")
            data.writeInt(CMD_SET_VOLUME)
            data.writeIntArray(intArrayOf(target.coerceIn(0, maxVolume)))
            data.writeFloatArray(null)
            data.writeStringArray(null)
            m.transact(1, data, reply, 0)
            reply.readException()
            current = target.coerceIn(0, maxVolume)
            prefs?.edit()?.putInt(KEY_CURRENT, current)?.apply()
            Log.i(TAG, "set volume -> $target")
            true
        } catch (e: Throwable) {
            Log.w(TAG, "set volume failed", e)
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }
}
