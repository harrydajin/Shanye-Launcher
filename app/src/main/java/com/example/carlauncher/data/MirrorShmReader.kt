package com.example.carlauncher.data

import android.annotation.TargetApi
import android.graphics.Bitmap
import android.os.Build
import android.os.SharedMemory
import com.example.carshared.MirrorShmLayout
import java.io.Closeable
import java.nio.ByteBuffer

/**
 * 山野壁纸镜像帧的共享内存读取端（Android 8.1+ / API 27+，车机 Android 10 可用）。
 *
 * 像素槽位仍按旧布局从 0 开始排布；新版壁纸在尾部追加帧头（[MirrorShmLayout]），
 * 桌面通过 [readFrameWord] / [readConfigWord] 直接本地读取，稳态下不再走 Binder
 * 轮询。旧版壁纸共享内存没有帧头，[isHeaderActive] 返回 false，调用方自动回落
 * 到原来的 `mirror_meta` 路径。
 */
@TargetApi(Build.VERSION_CODES.O_MR1)
class MirrorShmReader(
    private val shm: SharedMemory,
    private val map: ByteBuffer,
    val generation: Int,
    val width: Int,
    val height: Int,
) : Closeable {
    private val frameBytes = width * height * 4
    private val headerOffset = if (frameBytes > 0) MirrorShmLayout.headerOffset(frameBytes) else 0
    private val hasHeaderRegion =
        map.capacity() >= headerOffset + MirrorShmLayout.HEADER_SIZE
    private var closed = false

    private val changeGate = MirrorChangeGate(width, height)

    /** true 表示可安全跳过；帧头变化、读取异常或配置切换均交回原来的复制路径。 */
    internal fun unchanged(slot: Int, expectedWord: Long, now: Long, force: Boolean): Boolean {
        if (closed || slot !in 0 until MirrorShmLayout.SLOTS || readFrameWord() != expectedWord) return false
        return runCatching {
            !changeGate.needsCopy(map, slot * frameBytes, now, force) && readFrameWord() == expectedWord
        }.getOrDefault(false)
    }

    internal fun markPublished(now: Long) = changeGate.commit(now)

    /** 当前映射是否带有有效的新版帧头（旧版壁纸或已退役共享内存返回 false） */
    fun isHeaderActive(): Boolean {
        if (closed || !hasHeaderRegion) return false
        return runCatching {
            map.getLong(headerOffset + MirrorShmLayout.OFF_MAGIC) == MirrorShmLayout.MAGIC_ACTIVE
        }.getOrDefault(false)
    }

    /** 共享内存是否已被壁纸端替换/释放；调用方应关闭旧映射并重新取一次 generation */
    fun isRetired(): Boolean {
        if (closed || !hasHeaderRegion) return false
        return runCatching {
            map.getLong(headerOffset + MirrorShmLayout.OFF_MAGIC) == MirrorShmLayout.MAGIC_RETIRED
        }.getOrDefault(false)
    }

    /** 读取单字帧描述（version/slot/blurred）；0 表示还没有发布过帧，null 表示帧头不可用 */
    fun readFrameWord(): Long? {
        if (!isHeaderActive()) return null
        return runCatching { map.getLong(headerOffset + MirrorShmLayout.OFF_FRAME) }.getOrNull()
    }

    /** 读取单字镜像配置（width/radius/fps/passes/valid） */
    fun readConfigWord(): Long? {
        if (!isHeaderActive()) return null
        return runCatching { map.getLong(headerOffset + MirrorShmLayout.OFF_CONFIG) }.getOrNull()
    }

    /**
     * 把共享内存里第 [slot] 帧拷进 [out]（尺寸必须匹配），只拷贝，不分配新 Bitmap。
     *
     * 三缓冲写入端可能在本端复制期间覆盖另一个槽位；复制前后都复核帧头版本和槽位，
     * 期间帧版本变化就丢弃这一帧，避免高负载时偶发破帧。
     * @param expectedWord 调用方读到的帧头字（含 version/slot/blurred），传了会要求前后一致
     */
    fun copySlot(slot: Int, out: Bitmap, expectedWord: Long? = null): Boolean {
        if (closed || out.isRecycled) return false
        if (out.width != width || out.height != height) return false
        if (slot !in 0 until MirrorShmLayout.SLOTS) return false
        val base = slot * frameBytes
        if (base < 0 || base + frameBytes > map.capacity()) return false
        return try {
            val beforeWord = if (hasHeaderRegion && isHeaderActive()) readFrameWord() else null
            if (expectedWord != null) {
                val w = beforeWord ?: return false
                if (MirrorShmLayout.frameVersion(w) != MirrorShmLayout.frameVersion(expectedWord) ||
                    MirrorShmLayout.frameSlot(w) != slot
                ) return false
            }
            val beforeVersion = beforeWord?.let { MirrorShmLayout.frameVersion(it) }
            val beforeSlot = beforeWord?.let { MirrorShmLayout.frameSlot(it) }
            val dup = map.duplicate()
            dup.position(base)
            dup.limit(base + frameBytes)
            out.copyPixelsFromBuffer(dup)
            if (beforeVersion != null) {
                val afterWord = if (isHeaderActive()) readFrameWord() else null
                val after = afterWord ?: return false
                if (MirrorShmLayout.frameVersion(after) != beforeVersion ||
                    MirrorShmLayout.frameSlot(after) != beforeSlot
                ) return false
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { SharedMemory.unmap(map) }
        runCatching { shm.close() }
    }
}