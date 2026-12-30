package com.shanoye.island

import android.graphics.Bitmap
import android.graphics.BitmapFactory

/**
 * 带字节数与像素尺寸上限的图片解码。先只解头信息（inJustDecodeBounds）检查宽高，
 * 通过后再分配像素内存，避免畸形/超大图片在后台线程里也把内存顶爆。
 */
object IslandImageDecoder {
    fun decodeBounded(
        bytes: ByteArray,
        maxBytes: Int,
        maxSide: Int,
        maxPixels: Int
    ): Bitmap? {
        if (bytes.isEmpty() || bytes.size > maxBytes) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (!IslandImageLimitPolicy.validDimensions(bounds.outWidth, bounds.outHeight, maxSide, maxPixels)) {
                return null
            }
            val options = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }.getOrNull()
    }
}