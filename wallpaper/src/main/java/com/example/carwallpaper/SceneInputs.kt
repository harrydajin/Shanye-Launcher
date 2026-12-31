package com.example.carwallpaper

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import android.view.WindowManager
import com.shanye.scene.SceneRenderer
import com.shanye.scene.SceneTrack
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/** Only self-rendered visible scenes may request input. No new permissions or persistent media data. */
internal class SceneInputs(private val app: Context) : SensorEventListener {
    private val handler = Handler(Looper.getMainLooper())
    private val sensors by lazy { app.getSystemService(SensorManager::class.java) }
    private val display by lazy { app.getSystemService(WindowManager::class.java)?.defaultDisplay }
    private val scheduled = AtomicBoolean()
    private val pending = AtomicBoolean()
    @Volatile private var closed = false
    @Volatile private var lastFrame = 0L
    @Volatile private var x = 0f
    @Volatile private var y = 0f
    @Volatile private var media: SceneTrack? = null
    @Volatile private var stamp = 0L
    @Volatile private var generation = 0
    private var nextPoll = 0L
    private var requested = false
    @Volatile private var unavailable = false
    private var centerX = 0f
    private var centerY = 0f
    private var orientation = -1

    private val expire = object : Runnable {
        override fun run() {
            if (!closed && SystemClock.uptimeMillis()-lastFrame < 650L) handler.postDelayed(this,650L)
            else {
                sensors?.unregisterListener(this@SceneInputs)
                orientation = -1
                x = 0f
                y = 0f
                scheduled.set(false)
            }
        }
    }

    fun update(scene: SceneRenderer) {
        if (closed) return
        val now = SystemClock.uptimeMillis()
        lastFrame = now
        if (scene.usesTilt && !unavailable && scheduled.compareAndSet(false,true)) handler.post {
            if (!closed) {
                val manager = sensors
                val sensor = manager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
                    ?: manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                if (sensor == null || manager.registerListener(this,sensor,SensorManager.SENSOR_DELAY_GAME,handler) != true)
                    unavailable = true
                else handler.postDelayed(expire,650L)
            }
        }
        if (scene.usesTilt) scene.gravity(x,y)
        if (!scene.wantsMedia) {
            if (requested) {
                requested = false
                generation++
                media = null
                scene.media(null)
                nextPoll = 0L
            }
            return
        }
        requested = true
        if (now >= nextPoll && pending.compareAndSet(false,true)) {
            val epoch = generation
            nextPoll = now+1000L
            worker.execute {
                try {
                    val result = if (closed || epoch != generation) null else runCatching { readTrack() }.getOrNull()
                    if (!closed && generation == epoch) {
                        media = result
                        stamp = SystemClock.uptimeMillis()
                    }
                } finally { pending.set(false) }
            }
        }
        scene.media(if (now-stamp <= 2500L) media else null)
    }

    private fun readTrack(): SceneTrack? {
        val provider = app.packageManager.resolveContentProvider(AUTHORITY,0) ?: return null
        if (provider.packageName != "com.example.carlauncher" ||
            app.packageManager.checkSignatures(app.packageName,provider.packageName) != PackageManager.SIGNATURE_MATCH) return null
        val data = app.contentResolver.call(Uri.parse("content://"+AUTHORITY),"wallpaper_media_v1",null,null) ?: return null
        val title = data.getString("title")?.take(128)?.takeIf { it.isNotBlank() } ?: return null
        return SceneTrack(title,data.getString("artist").orEmpty().take(128),data.getLong("position"),data.getLong("duration"))
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (closed || event.values.size < 2) return
        val a = event.values[0]
        val b = event.values[1]
        if (!a.isFinite() || !b.isFinite()) return
        val rotation = display?.rotation ?: Surface.ROTATION_0
        val dx = when (rotation) { Surface.ROTATION_90 -> -b; Surface.ROTATION_180 -> -a; Surface.ROTATION_270 -> b; else -> a }
        val dy = when (rotation) { Surface.ROTATION_90 -> a; Surface.ROTATION_180 -> -b; Surface.ROTATION_270 -> -a; else -> b }
        if (rotation != orientation) {
            orientation = rotation
            centerX = dx
            centerY = dy
            x = 0f
            y = 0f
        }
        fun smooth(last: Float, delta: Float): Float {
            val target = if (abs(delta) < .16f) 0f else (delta/4.9f).coerceIn(-1f,1f)
            return last + .12f*(target-last)
        }
        x = smooth(x,dx-centerX)
        y = smooth(y,dy-centerY)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    fun close() {
        closed = true
        generation++
        media = null
        if (scheduled.get() && !unavailable) handler.post {
            handler.removeCallbacks(expire)
            expire.run()
        }
    }

    companion object {
        private const val AUTHORITY = "com.example.carlauncher.serverconfig"
        private val worker = Executors.newSingleThreadExecutor { Thread(it,"WallpaperMedia") }
    }
}
