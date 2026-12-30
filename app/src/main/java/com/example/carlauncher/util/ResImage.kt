package com.example.carlauncher.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * 资源大图的后台解码 + 内存缓存。
 *
 * Compose 的 `painterResource()` 是**同步**解码：第一次组合到它时，主线程直接
 * 进 `ImageDecoder` 解整张图。720p 的壁纸在车机上要 300ms 上下，冷启动第一帧
 * 就卡在这儿（gfxinfo 上表现为一帧 280~850ms）。
 *
 * 所以壁纸这类大图不走 painterResource，改成：IO 线程按屏幕尺寸采样解码、
 * 转成 ImageBitmap 放进 LruCache，Compose 只负责把已经解好的位图画出来。
 * 解码期间界面画的是渐变兜底，不会掉帧。
 *
 * 背景图不需要透明度，统一用 RGB_565，内存比 ARGB_8888 少一半 —— 4GB 的
 * 车机上这半张图的内存是实打实的。
 */
object ResImage {

    /** 同时最多留 6 张大图：昼夜各一张 + 用户壁纸昼夜，够用又不占内存 */
    private val cache = LruCache<Int, ImageBitmap>(6)

    fun cached(@DrawableRes id: Int): ImageBitmap? = if (id == 0) null else cache.get(id)

    /**
     * 取图。命中缓存直接返回；否则采样解码后入缓存。
     * 必须在线程池/IO 协程里调用，这个函数会读文件、解码。
     */
    fun load(
        ctx: Context,
        @DrawableRes id: Int,
        reqW: Int = 1280,
        reqH: Int = 720
    ): ImageBitmap? {
        if (id == 0) return null
        cache.get(id)?.let { return it }
        return runCatching {
            val res = ctx.resources
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            res.openRawResource(id).use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while (bounds.outWidth / (sample * 2) >= reqW && bounds.outHeight / (sample * 2) >= reqH) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bmp = res.openRawResource(id).use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return null
            val img = bmp.asImageBitmap()
            cache.put(id, img)
            img
        }.getOrNull()
    }
}
