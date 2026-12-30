package com.example.carlauncher.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 车机蓝牙连接状态。
 *
 * 这台车机的蓝牙不是直接看 Android 的 BluetoothAdapter 开关：手机互联由车机
 * 「蓝牙」App（com.syu.bt）管理，它通过系统服务 com.syu.ms 的 ToolkitService
 * 读取模块 2（Bt）的 updateCode 9：
 *   0 未连接、1 连接中、2 已连接、3 拨号中、4 来电、5 通话中、6 配对中、7 载入中
 * （对应 com.syu.bt 里 App_Bt.mStrStates 的顺序）。
 *
 * 状态栏原先读的是 BluetoothAdapter.isEnabled —— 适配器开机后就一直是打开的，
 * 所以手机连没连都亮。这里直接订阅蓝牙 App 使用的那一路状态，连上/断开都能
 * 实时反映；拿不到服务时状态保持 -1，由上层退回标准蓝牙连接判断。
 */
object CarBt {

    private const val TAG = "CarBt"
    private const val DESCRIPTOR_TOOLKIT = "com.syu.ipc.IRemoteToolkit"
    private const val DESCRIPTOR_MODULE = "com.syu.ipc.IRemoteModule"
    private const val DESCRIPTOR_CALLBACK = "com.syu.ipc.IModuleCallback"
    private const val MODULE_BT = 2
    private const val CODE_PHONE_STATE = 9

    private val _state = MutableStateFlow(-1)

    /** 原始手机状态码，-1 表示车机蓝牙服务尚未连上 */
    val state: StateFlow<Int> = _state.asStateFlow()

    val available: Boolean get() = _state.value >= 0

    /** 2..5 = 已连接/拨号/来电/通话，7 = 已连接后同步数据 */
    fun isConnected(state: Int): Boolean =
        state == 2 || state == 3 || state == 4 || state == 5 || state == 7

    val connected: Boolean get() = isConnected(_state.value)

    private var started = false
    private var remoteModule: RemoteModule? = null

    private val callback = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            return when (code) {
                1 -> {
                    data.enforceInterface(DESCRIPTOR_CALLBACK)
                    val updateCode = data.readInt()
                    val ints = data.createIntArray()
                    data.createFloatArray()
                    data.createStringArray()
                    if (updateCode == CODE_PHONE_STATE && ints != null && ints.isNotEmpty()) {
                        publish(ints[0])
                    }
                    true
                }
                1598968902 -> {
                    reply?.writeString(DESCRIPTOR_CALLBACK)
                    true
                }
                else -> super.onTransact(code, data, reply, flags)
            }
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service == null) return
            runCatching {
                val toolkit = ToolkitProxy(service)
                val module = toolkit.getRemoteModule(MODULE_BT) ?: error("拿不到车机蓝牙模块")
                remoteModule = module
                // 先取一次当前值：注册回调是异步的，先取一次避免首帧空着
                module.getInt(CODE_PHONE_STATE)?.let { publish(it) }
                module.register(callback, CODE_PHONE_STATE, 1)
                android.util.Log.i(TAG, "已连接车机蓝牙服务，当前状态=${_state.value}")
            }.onFailure {
                android.util.Log.w(TAG, "连接车机蓝牙服务失败，退回标准蓝牙判断", it)
                remoteModule = null
                _state.value = -1
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            remoteModule = null
            _state.value = -1
        }

        override fun onBindingDied(name: ComponentName?) {
            remoteModule = null
            _state.value = -1
        }
    }

    /** 幂等：进程起来时调一次即可 */
    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        // 只在确实存在 SYU 车机蓝牙服务时才绑定私有 IPC；其他设备直接走标准蓝牙
        if (!com.example.carlauncher.util.DeviceProfile.hasSyuToolkit(app)) {
            android.util.Log.i(TAG, "未检测到 SYU ToolkitService，使用标准 Android 蓝牙")
            _state.value = -1
            return
        }
        val intent = Intent("com.syu.ms.toolkit").setClassName("com.syu.ms", "app.ToolkitService")
        runCatching { app.bindService(intent, connection, Context.BIND_AUTO_CREATE) }
            .onFailure {
                android.util.Log.w(TAG, "绑定车机蓝牙服务失败", it)
                _state.value = -1
            }
    }

    private fun publish(v: Int) {
        if (_state.value == v) return
        _state.value = v
        android.util.Log.i(TAG, "手机状态 $v -> ${if (isConnected(v)) "已连接" else "未连接"}")
    }

    /** com.syu.ipc.IRemoteToolkit 的最小代理 */
    private class ToolkitProxy(private val binder: IBinder) {
        fun getRemoteModule(moduleCode: Int): RemoteModule? {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeInterfaceToken(DESCRIPTOR_TOOLKIT)
                data.writeInt(moduleCode)
                binder.transact(1, data, reply, 0)
                reply.readException()
                reply.readStrongBinder()?.let { RemoteModule(it) }
            } catch (t: Throwable) {
                android.util.Log.w(TAG, "getRemoteModule 失败", t)
                null
            } finally {
                reply.recycle()
                data.recycle()
            }
        }
    }

    /** com.syu.ipc.IRemoteModule 的最小代理：只需要 get / register */
    private class RemoteModule(private val binder: IBinder) {
        fun getInt(code: Int): Int? {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeInterfaceToken(DESCRIPTOR_MODULE)
                data.writeInt(code)
                data.writeIntArray(null)
                data.writeFloatArray(null)
                data.writeStringArray(null)
                binder.transact(2, data, reply, 0)
                reply.readException()
                if (reply.readInt() != 0) reply.createIntArray()?.firstOrNull() else null
            } catch (t: Throwable) {
                android.util.Log.w(TAG, "读取蓝牙状态失败 code=$code", t)
                null
            } finally {
                reply.recycle()
                data.recycle()
            }
        }

        fun register(cb: IBinder, code: Int, update: Int) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(DESCRIPTOR_MODULE)
                data.writeStrongBinder(cb)
                data.writeInt(code)
                data.writeInt(update)
                binder.transact(3, data, reply, 1)
            } finally {
                reply.recycle()
                data.recycle()
            }
        }
    }
}