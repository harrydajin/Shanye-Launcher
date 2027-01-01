package com.example.carwallpaper

import android.graphics.Bitmap
import android.os.Bundle
import android.os.SharedMemory
import android.util.Log
import com.example.carshared.MirrorShmLayout
import java.nio.ByteBuffer

/**
 * 壁纸进程 → 桌面进程 的镜像帧共享内存通道。
 *
 * 布局：前 3 个像素槽位保持旧偏移（`slot * frameBytes`），末尾追加 64 字节帧头
 * （见 [MirrorShmLayout]）。新版桌面直接读帧头里的 version/slot/blurred 与配置，
 * 稳态下不再每 50ms 调一次 `mirror_meta`；旧版桌面仍按原偏移读像素、走 Binder
 * `mirror_meta`，保持兼容。
 *
 * 旧版桌面仍走原来的 Bitmap Bundle 协议时，SceneStateProvider.get_frame 会按需
 * 从共享内存快照出一张 Bitmap。
 */
// Android 8.0 uses FrameHub. Keep API 27 types out of the public method signatures.
object MirrorShm {
    private val supported get() = android.os.Build.VERSION.SDK_INT >= 27
    val available get() = supported && SharedFrames.available
    val width get() = if (supported) SharedFrames.width else 0
    val height get() = if (supported) SharedFrames.height else 0
    val generation get() = if (supported) SharedFrames.generation else 0
    fun ensure(w:Int,h:Int,blurRadius:Int,fps:Int,passes:Int) =
        supported && SharedFrames.ensure(w,h,blurRadius,fps,passes)
    fun updateConfig(blurRadius:Int,fps:Int,passes:Int) {
        if (supported) SharedFrames.updateConfig(blurRadius,fps,passes)
    }
    fun publish(src:ByteBuffer, preblurred:Boolean) = supported && SharedFrames.publish(src,preblurred)
    fun meta() = if (supported) SharedFrames.meta() else null
    fun sharedMemory(): android.os.Parcelable? = if (supported) SharedFrames.sharedMemory() else null
    fun snapshotBitmap() = if (supported) SharedFrames.snapshotBitmap() else null
    fun release() { if (supported) SharedFrames.release() }
}

@android.annotation.TargetApi(27)
private object SharedFrames {
    private const val TAG = "CarWallpaper"
    private const val SLOTS = MirrorShmLayout.SLOTS
    private const val PROT_READ_WRITE = 1 or 2

    @Volatile var available = false
        private set
    @Volatile var width = 0
        private set
    @Volatile var height = 0
        private set
    @Volatile var generation = 0
        private set
    @Volatile var version = 0L
        private set
    @Volatile var slot = 0
        private set
    @Volatile var blurred = false
        private set

    private var frameBytes = 0
    private var headerOffset = 0
    private var configWord = 0L
    private var shm: SharedMemory? = null
    private var map: ByteBuffer? = null

    @Synchronized
    fun ensure(
        w: Int,
        h: Int,
        blurRadius: Int = 1,
        fps: Int = 20,
        passes: Int = 2
    ): Boolean {
        if (w <= 0 || h <= 0) return false
        if (available && width == w && height == h && shm != null) {
            updateConfigLocked(blurRadius, fps, passes)
            return true
        }
        val bytes = w * h * 4
        val header = MirrorShmLayout.headerOffset(bytes)
        val total = MirrorShmLayout.totalBytes(bytes)
        if (total <= 0) return false
        releaseLocked()
        return try {
            val s = SharedMemory.create("cwm_${System.nanoTime()}", total)
            runCatching { s.setProtect(PROT_READ_WRITE) }
            val m = s.mapReadWrite()
            val cfg = MirrorShmLayout.packConfig(w, blurRadius, fps, passes)
            // 先写齐帧头，最后置 magic；读者只有看到 magic 才认为帧头有效。
            m.putLong(header + MirrorShmLayout.OFF_FRAME, 0L)
            m.putLong(header + MirrorShmLayout.OFF_CONFIG, cfg)
            m.putLong(header + MirrorShmLayout.OFF_MAGIC, MirrorShmLayout.MAGIC_ACTIVE)
            shm = s
            map = m
            frameBytes = bytes
            headerOffset = header
            configWord = cfg
            width = w
            height = h
            generation = ((System.currentTimeMillis() and 0x3FFFFFFF).toInt()) xor
                (System.nanoTime().toInt() and 0xFFFF)
            version = 0L
            slot = 0
            blurred = false
            available = true
            Log.i(TAG, "mirror shm ready ${w}x$h gen=$generation slots=$SLOTS header=$header total=$total")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "mirror shm unavailable: $t")
            releaseLocked()
            false
        }
    }

    /** 同步镜像配置到共享内存帧头；桌面下一轮本地读取即可生效，无需 Binder。 */
    @Synchronized
    fun updateConfig(blurRadius: Int, fps: Int, passes: Int) {
        if (!available) return
        updateConfigLocked(blurRadius, fps, passes)
    }

    private fun updateConfigLocked(blurRadius: Int, fps: Int, passes: Int) {
        val m = map ?: return
        if (headerOffset <= 0) return
        val cfg = MirrorShmLayout.packConfig(width, blurRadius, fps, passes)
        if (cfg == configWord) return
        m.putLong(headerOffset + MirrorShmLayout.OFF_CONFIG, cfg)
        configWord = cfg
    }

    /** 把一帧像素（ARGB8888，行序已经顶行优先）写进下一个槽位并递增版本 */
    @Synchronized
    fun publish(src: ByteBuffer, preblurred: Boolean): Boolean {
        if (!available) return false
        val m = map ?: return false
        val bytes = frameBytes
        if (bytes <= 0 || src.limit() < bytes) return false
        return try {
            val next = if (version == 0L) 0 else (slot + 1) % SLOTS
            val base = next * bytes
            src.rewind()
            src.limit(bytes)
            m.position(base)
            m.put(src)
            // 像素写完后再写单字帧描述；桌面读者读到 version 变化才拷贝该槽位。
            val newVersion = version + 1
            m.putLong(
                headerOffset + MirrorShmLayout.OFF_FRAME,
                MirrorShmLayout.packFrame(newVersion, next, preblurred)
            )
            slot = next
            blurred = preblurred
            version = newVersion
            true
        } catch (t: Throwable) {
            Log.w(TAG, "mirror shm publish failed: $t")
            false
        }
    }

    @Synchronized
    fun meta(): Bundle? {
        if (!available || version == 0L) return null
        return Bundle().apply {
            putLong("version", version)
            putInt("slot", slot)
            putInt("generation", generation)
            putInt("width", width)
            putInt("height", height)
            putBoolean("blurred", blurred)
        }
    }

    @Synchronized
    fun sharedMemory(): android.os.Parcelable? = if (available) shm else null

    @Synchronized
    fun snapshotBitmap(): Bitmap? {
        if (!available || version == 0L) return null
        val m = map ?: return null
        val bytes = frameBytes
        if (width <= 0 || height <= 0 || bytes <= 0) return null
        return try {
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val dup = m.duplicate()
            val base = slot * bytes
            dup.position(base)
            dup.limit(base + bytes)
            bmp.copyPixelsFromBuffer(dup)
            bmp
        } catch (t: Throwable) {
            Log.w(TAG, "mirror shm snapshot failed: $t")
            null
        }
    }

    @Synchronized
    fun release() {
        releaseLocked()
    }

    private fun releaseLocked() {
        val m = map
        if (m != null && headerOffset > 0) {
            // 通知已打开旧映射的桌面读者：这块共享内存已退役，需要重新取一次 generation。
            runCatching {
                m.putLong(headerOffset + MirrorShmLayout.OFF_FRAME, 0L)
                m.putLong(headerOffset + MirrorShmLayout.OFF_MAGIC, MirrorShmLayout.MAGIC_RETIRED)
            }
        }
        available = false
        version = 0L
        slot = 0
        blurred = false
        width = 0
        height = 0
        frameBytes = 0
        headerOffset = 0
        configWord = 0L
        map = null
        val s = shm
        shm = null
        if (s != null) {
            runCatching { s.close() }
        }
    }
}