package com.shanoye.island

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import android.util.Log

/**
 * 灵动岛气泡提示音：短促柔和的玻璃风铃，跟随系统通知音量，不申请音频焦点，避免打断音乐。
 * SoundPool 首次播放时可能还在解码，先记一笔 pending，加载完成后再补播一次。
 */
object BubbleSoundPlayer {

    private const val TAG = "BubbleSound"
    private const val VOLUME = 0.55f

    private var pool: SoundPool? = null
    private var soundId = 0
    private var loaded = false
    private var pending = false
    private var lastTriggerAt = 0L

    /** 服务启动时预加载，避免首条气泡出现后再等 SoundPool 解码造成提示音滞后 */
    @Synchronized
    fun preload(ctx: Context) {
        ensure(ctx.applicationContext)
    }

    @Synchronized
    fun play(ctx: Context) {
        val now = SystemClock.uptimeMillis()
        if (now - lastTriggerAt < 200L) return
        lastTriggerAt = now
        val p = ensure(ctx.applicationContext) ?: return
        if (loaded && soundId != 0) {
            p.play(soundId, VOLUME, VOLUME, 1, 0, 1f)
            Log.i(TAG, "播放气泡提示音 id=$soundId")
        } else {
            pending = true
        }
    }

    @Synchronized
    private fun ensure(app: Context): SoundPool? {
        pool?.let { return it }
        return runCatching {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val sp = SoundPool.Builder()
                .setMaxStreams(2)
                .setAudioAttributes(attrs)
                .build()
            sp.setOnLoadCompleteListener { s, id, status ->
                synchronized(this) {
                    if (status == 0 && id == soundId) {
                        loaded = true
                        if (pending) {
                            pending = false
                            s.play(id, VOLUME, VOLUME, 1, 0, 1f)
                            Log.i(TAG, "播放气泡提示音(就绪) id=$id")
                        }
                    } else if (status != 0) {
                        Log.w(TAG, "提示音加载失败 status=$status")
                    }
                }
            }
            soundId = sp.load(app, R.raw.bubble_chime, 1)
            pool = sp
            sp
        }.onFailure { Log.w(TAG, "初始化提示音失败", it) }.getOrNull()
    }
}