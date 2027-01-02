package com.example.carwallpaper

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.util.Log
import android.view.Surface
import com.example.carshared.DesktopWallpaperContract as Protocol

/** 仅在桌面绑定期间存活。壁纸进程直接绘入桌面的纹理，不更改系统壁纸。 */
class DesktopWallpaperService : Service() {
    private val receiver = Messenger(Handler(Looper.getMainLooper()) { message ->
        receive(message)
        true
    })
    private var bound = false
    private var session: ScenePlayback.Session? = null
    private var output: Surface? = null
    private var activeId = 0L
    private var launcherUid = -1

    override fun onBind(intent: Intent): IBinder? {
        val pm = packageManager
        if (pm.checkSignatures(packageName, Protocol.LAUNCHER) != PackageManager.SIGNATURE_MATCH) return null
        launcherUid = runCatching { pm.getPackageUid(Protocol.LAUNCHER, 0) }.getOrNull() ?: return null
        bound = true
        return receiver.binder
    }

    @Suppress("DEPRECATION")
    private fun receive(message: Message) {
        if (message.sendingUid != launcherUid) return
        val id = message.data.getLong("id")
        val w = message.arg1
        val h = message.arg2
        if (message.what == Protocol.ATTACH) {
            val next = message.data.getParcelable<Surface>("surface") ?: return
            if (!bound || !next.isValid || !acceptSurface(id, w, h)) {
                next.release()
                return
            }
            release()
            output = next
            activeId = id
            session = ScenePlayback.open(applicationContext, preview = false)
            session?.attach(next, w, h)
            Log.i(TAG, "attached ${w}x$h")
            return
        }
        if (!bound || !ownsSurface(activeId, id)) return
        when (message.what) {
            Protocol.RESIZE -> if (acceptSurface(id, w, h)) session?.resize(w, h)
            Protocol.VISIBILITY -> session?.visibility(message.arg1 == 1)
            Protocol.DETACH -> release()
        }
    }

    private fun release() {
        activeId = 0L
        session?.close()
        session = null
        output?.release()
        output = null
    }

    override fun onUnbind(intent: Intent): Boolean {
        bound = false
        release()
        return false
    }

    override fun onDestroy() {
        bound = false
        release()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "DesktopWallpaper"
        internal fun ownsSurface(active: Long, incoming: Long) = active != 0L && active == incoming

        internal fun acceptSurface(id: Long, w: Int, h: Int) =
            id != 0L && w in 1..8192 && h in 1..8192 && w.toLong() * h <= 33_177_600L
    }
}
