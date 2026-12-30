package com.example.carshared

/**
 * 壁纸进程 → 桌面进程 镜像帧共享内存的布局与位打包约定。
 *
 * 旧布局只有 3 个像素槽位：`slot * frameBytes`，桌面每 50ms 通过 Binder
 * `mirror_meta` 轮询 version/slot。新布局把一块 64 字节的帧头追加在像素槽位
 * **后面**，这样旧版桌面仍按原偏移读前 3 个槽位，不受影响；新版桌面打开映射后
 * 直接读帧头，稳态下不再轮询 Binder。
 *
 * 单字帧描述（[packFrame]）把 version/slot/blurred 打进一个 8 字节对齐的 long，
 * 单次 64 位读写不会出现字段撕裂；配置字（[packConfig]）同理。像素槽位仍为 3 个
 * 轮转，写端先写完像素再写帧描述字。
 *
 * 旧版壁纸的共享内存容量小于 [HEADER_SIZE]，且尾部没有 [MAGIC_ACTIVE]，新版桌面
 * 看到后回落到旧的 `mirror_meta` 轮询路径。
 */
object MirrorShmLayout {
    const val SLOTS = 3
    const val HEADER_SIZE = 64
    const val MAGIC_ACTIVE = 0x4341524D49523031L // "CARMIR01"
    const val MAGIC_RETIRED = 0x4341524D49524554L // "CARMIRET"

    const val OFF_MAGIC = 0
    const val OFF_FRAME = 8
    const val OFF_CONFIG = 16

    private const val CONFIG_VALID_BIT = 1L shl 40
    private const val VERSION_MASK = 0x00FFFFFFFFFFFFFFL

    /** 帧头在共享内存中的起点（像素槽位之后，按 8 字节对齐）。 */
    fun headerOffset(frameBytes: Int): Int {
        val raw = frameBytes.toLong() * SLOTS
        return (((raw + 7L) / 8L) * 8L).toInt()
    }

    /** 含帧头的共享内存总字节数。 */
    fun totalBytes(frameBytes: Int): Int = headerOffset(frameBytes) + HEADER_SIZE

    /** 打包一帧的描述字：高 56 位 version，接着 6 位 slot，最低位 preblurred。 */
    fun packFrame(version: Long, slot: Int, blurred: Boolean): Long {
        val v = version and VERSION_MASK
        val s = (slot.toLong() and 0x3FL) shl 1
        return (v shl 8) or s or (if (blurred) 1L else 0L)
    }

    fun frameVersion(word: Long): Long = word ushr 8
    fun frameSlot(word: Long): Int = ((word ushr 1) and 0x3FL).toInt()
    fun frameBlurred(word: Long): Boolean = (word and 1L) != 0L

    /** 打包镜像配置：width 16 位、radius 8 位、fps 8 位、passes 8 位、有效标志 1 位。 */
    fun packConfig(width: Int, radius: Int, fps: Int, passes: Int): Long {
        val w = (width.coerceAtLeast(0) and 0xFFFF).toLong()
        val r = (radius.coerceAtLeast(0) and 0xFF).toLong()
        val f = (fps.coerceAtLeast(0) and 0xFF).toLong()
        val p = (passes.coerceAtLeast(0) and 0xFF).toLong()
        return CONFIG_VALID_BIT or w or (r shl 16) or (f shl 24) or (p shl 32)
    }

    fun configValid(word: Long): Boolean = (word and CONFIG_VALID_BIT) != 0L
    fun configWidth(word: Long): Int = (word and 0xFFFFL).toInt()
    fun configRadius(word: Long): Int = ((word ushr 16) and 0xFFL).toInt()
    fun configFps(word: Long): Int = ((word ushr 24) and 0xFFL).toInt()
    fun configPasses(word: Long): Int = ((word ushr 32) and 0xFFL).toInt()
}