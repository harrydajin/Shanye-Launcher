package com.example.carlauncher.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.carlauncher.data.roundCorners
import java.io.File

/**
 * 主题包自带的图标。
 *
 * 约定极简：`icons/<包名>.png`（png / webp / jpg 都认），包名就是
 * `PackageManager` 里的那个字符串。不搞 appfilter.xml 那套 —— 图标包生态
 * 是为"给几百个应用换图"设计的，我们只要"这套主题里那十几个常用应用长什么样"，
 * 一个包名一个文件最不容易出错，作者拿手机截图就能照着做。
 *
 * 找不到对应文件的包**静默回落系统图标**：主题包少画一个图标不该让桌面缺一块，
 * BYD 的规范里也是这样（未覆盖的应用用系统图标）。
 *
 * 解码走 `inSampleSize`，按 144px 出图（桌面卡片图标最大 72dp，1.25 倍字号下
 * 也就 90 左右，144 够用且不糊）；结果进 LRU，换主题时 `key` 里带了目录，
 * 不用手动清也能自然分流。
 */
object ThemeIcons {

    private const val CACHE_MAX = 96

    /** 桌面图标的解码边长 */
    private const val TARGET_PX = 144

    private val cache = object : LinkedHashMap<String, Bitmap>(CACHE_MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>) = size > CACHE_MAX
    }

    /** 当前这套主题的图标目录；没有就是 null（内置主题都没带图标） */
    fun dirOf(ctx: Context): String? = runCatching { resolvedTheme(ctx).icons }.getOrNull()

    fun bitmap(dir: String?, pkg: String, px: Int = TARGET_PX): Bitmap? {
        if (dir == null || pkg.isBlank()) return null
        val key = "$dir|$pkg|$px"
        synchronized(cache) { cache[key] }?.let { return it }

        val file = ICON_EXT.asSequence()
            .map { File(dir, "$pkg.$it") }
            .firstOrNull { it.isFile } ?: return null

        val bmp = runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= px) sample *= 2
            BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
        }.getOrNull() ?: return null

        val rounded = bmp.roundCorners()
        synchronized(cache) { cache[key] = rounded }
        return rounded
    }

    /** 主题包换了（重装 / 卸载）之后清一次，避免旧图还挂在新主题上 */
    fun clear() = synchronized(cache) { cache.clear() }

    private val ICON_EXT = listOf("png", "webp", "jpg", "jpeg")
}