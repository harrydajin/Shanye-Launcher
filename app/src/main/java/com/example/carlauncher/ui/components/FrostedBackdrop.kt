package com.example.carlauncher.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.example.carlauncher.theme.LocalTheme
import com.example.carlauncher.theme.Tokens
import kotlin.math.roundToInt

/**
 * 卡片磨砂用的一帧背景。
 *
 * 当前先由 [WallpaperLayer] 用静态壁纸生成：日/夜各一张低分辨率模糊图，卡片按自己的
 * 屏幕位置从里面裁一块出来，再叠上主题的深色玻璃色。
 *
 * 后面接视频壁纸时，视频渲染器只要按同样格式（可以是低帧率）调用
 * [FrostedBackdrop.publish] 就行，卡片侧不用改。所以这里把"哪张图、叠什么全局色调、
 * 屏幕多大"都放进帧里，而不是让卡片知道壁纸是什么。
 */
data class FrostedBackdropFrame(
    /** 当前底图。用户只选了夜间壁纸时，这一张就是夜间图 */
    val base: ImageBitmap?,
    /** 叠在底图上面的夜间图，按 [FrostedBackdrop.dark] 交叉淡入 */
    val night: ImageBitmap?,
    /** 壁纸层在原图上叠的全局色调；卡片内部也要叠一份，模糊色才和背景一致 */
    val overlay: FrostedOverlay,
    /** 发布这一帧时屏幕的像素尺寸 */
    val screenW: Int,
    val screenH: Int,
)

enum class FrostedOverlay {
    /** 用户自己选的照片：黑蒙层 0.18 + 0.18×night */
    USER,

    /** 主题自带的实景壁纸：白天白 .10 / 夜里深色 .16 的 veil */
    THEME,

    /** 内置的抽象昼夜壁纸：冷暖两层压暗 */
    BUILTIN,

    /** 视频壁纸后续自己完成合成，不再额外叠色调 */
    NONE,
}

/**
 * 共享的磨砂背景源。
 *
 * 卡片在 `drawBehind` 里读取 [frame] 和 [dark]，所以将来视频以 15~30fps 更新帧时，
 * 只触发卡片重绘，不会让整棵卡片树重组。
 */
object FrostedBackdrop {
    val frame = mutableStateOf<FrostedBackdropFrame?>(null)

    /** 和 WallpaperLayer 保持同一个昼夜进度，负责夜图叠图和 veil 的透明度 */
    val dark = mutableFloatStateOf(0f)

    fun publish(value: FrostedBackdropFrame?) {
        val prev = frame.value
        if (prev === value) return
        if (prev != null && value != null &&
            prev.base === value.base &&
            prev.night === value.night &&
            prev.overlay == value.overlay &&
            prev.screenW == value.screenW &&
            prev.screenH == value.screenH
        ) return
        frame.value = value
    }

    fun setDark(value: Float) {
        val v = value.coerceIn(0f, 1f)
        if (dark.value != v) dark.value = v
    }

    fun clear() {
        frame.value = null
    }
}

/**
 * 所有的比亚迪玻璃卡共用这一层卡面。
 *
 * 它只负责"圆角 + 模糊壁纸 + 深色玻璃"；卡内内容由调用方决定。卡面颜色和深浅
 * 跟着 [FrostedBackdrop.dark]（壁纸自己的昼夜进度）走，而不是跟主题白天的文字
 * 色板走 —— 这样玻璃卡在白天也一直是深底白字，卡片变"重"和变"轻"会跟着壁纸
 * 的昼夜过渡一起发生。
 *
 * [glassAlpha] 可覆盖深色玻璃色调的 alpha（例如底栏用自己的不透明度滑条）；
 * 传 null 时沿用卡片默认的浓度。
 */
@Composable
fun Modifier.frostedGlassSurface(shape: Shape, glassAlpha: Float? = null): Modifier {
    val theme = LocalTheme.current
    var cardPos by remember { mutableStateOf(Offset.Zero) }
    if (!theme.shapes.glassCard) return this
    return this
        .onGloballyPositioned { cardPos = it.positionInRoot() }
        .clip(shape)
        .drawBehind {
            val frame = FrostedBackdrop.frame.value
            val dark = FrostedBackdrop.dark.value
            if (frame != null) {
                drawFrostedBackdrop(frame, cardPos, dark)
            }
            val alpha = glassAlpha?.coerceIn(0f, 1f)
                ?: frostedAlpha(frame != null, dark)
            drawRect(frostedTone(dark).copy(alpha = alpha))
        }
}

/** 白天偏蓝灰、夜里近黑；跟着壁纸昼夜进度插值 */
internal fun frostedTone(dark: Float): Color =
    lerp(Color(0xFF101B27), Color(0xFF04080E), dark.coerceIn(0f, 1f))

/** 有模糊帧时玻璃薄一点，让底图透出来；没有帧时回到原来的深色浓度 */
internal fun frostedAlpha(hasFrame: Boolean, dark: Float): Float =
    if (hasFrame) 0.64f + 0.035f * dark.coerceIn(0f, 1f)
    else 0.60f + 0.14f * dark.coerceIn(0f, 1f)

/**
 * 深色磨砂卡里的内容色板。
 *
 * 主题的夜间色板是给整页深色背景用的，卡里要更亮一档：比亚迪自己的那几张
 * 卡（音乐/天气/快捷）写死了 #F2F5F9、#CCFFFFFF、#99FFFFFF 这三档，
 * 这里把那套三档白搬进卡内 Token，导航卡、应用宫格、歌词卡读到的二级/
 * 三级文字就不会是夜里整页那种偏暗的灰，压在偏亮的玻璃上也能看清。
 */
internal fun glassCardTokens(night: Tokens): Tokens = night.copy(
    textPrimary = Color(0xFFF2F5F9),
    textSecondary = Color(0xCCFFFFFF),
    textTertiary = Color(0x99FFFFFF)
)

/**
 * 在卡片自己的绘制区里画模糊底。
 *
 * [cardPos] 是卡片左上角在 root 里的像素位置；模糊帧本身是一张按屏幕比例
 * 裁好的整屏图，所以只要把整屏图按 -cardPos 平移后铺下来，圆角 clip 自然
 * 会裁出卡片这一块。这里不做任何模糊计算 —— API 29 没有 RenderEffect，
 * 模糊已经在后台生成帧时算完了。
 */
private fun DrawScope.drawFrostedBackdrop(
    frame: FrostedBackdropFrame,
    cardPos: Offset,
    dark: Float
) {
    if (frame.screenW <= 0 || frame.screenH <= 0) return
    // 只画卡片与屏幕交集对应的那一小块贴图区域。以前每张卡片都把整张屏幕尺寸
    // 的镜像图整幅丢给 Skia 再靠 clip 裁掉，30fps 镜像刷新时多张卡会重复录
    // 多遍整屏 drawImage，主线程/渲染线程的绘制开销都被放大。
    val cardL = cardPos.x
    val cardT = cardPos.y
    val visL = cardL.coerceAtLeast(0f)
    val visT = cardT.coerceAtLeast(0f)
    val visR = (cardL + size.width).coerceAtMost(frame.screenW.toFloat())
    val visB = (cardT + size.height).coerceAtMost(frame.screenH.toFloat())
    if (visR <= visL || visB <= visT) return
    val dstX = (visL - cardL).roundToInt()
    val dstY = (visT - cardT).roundToInt()
    val dstW = (visR - visL).roundToInt().coerceAtLeast(1)
    val dstH = (visB - visT).roundToInt().coerceAtLeast(1)
    fun drawOne(img: ImageBitmap, alpha: Float) {
        val sx = img.width / frame.screenW.toFloat()
        val sy = img.height / frame.screenH.toFloat()
        val srcL = kotlin.math.floor(visL * sx).toInt().coerceIn(0, img.width - 1)
        val srcT = kotlin.math.floor(visT * sy).toInt().coerceIn(0, img.height - 1)
        val srcR = kotlin.math.ceil(visR * sx).toInt().coerceIn(srcL + 1, img.width)
        val srcB = kotlin.math.ceil(visB * sy).toInt().coerceIn(srcT + 1, img.height)
        drawImage(
            image = img,
            srcOffset = IntOffset(srcL, srcT),
            srcSize = IntSize(srcR - srcL, srcB - srcT),
            dstOffset = IntOffset(dstX, dstY),
            dstSize = IntSize(dstW, dstH),
            alpha = alpha,
            filterQuality = FilterQuality.Low
        )
    }
    frame.base?.let { drawOne(it, 1f) }
    frame.night?.let { drawOne(it, dark.coerceIn(0f, 1f)) }
    // 壁纸层在图上还压了几层全局色调；卡片里也要压同样的颜色，模糊后的
    // 局部才和卡片外那张清晰壁纸的调子接得上。
    when (frame.overlay) {
        FrostedOverlay.USER ->
            drawRect(Color.Black.copy(alpha = 0.18f + 0.18f * dark))
        FrostedOverlay.THEME ->
            drawRect(
                lerp(
                    Color.White.copy(alpha = 0.10f),
                    Color(0xFF03070C).copy(alpha = 0.16f),
                    dark
                )
            )
        FrostedOverlay.BUILTIN -> {
            if (dark > 0.01f) {
                drawRect(Color(0xFF04070C).copy(alpha = 0.10f * dark))
            }
            drawRect(Color.Black.copy(alpha = 0.10f + 0.06f * dark))
        }
        FrostedOverlay.NONE -> Unit
    }
}

/**
 * 把一张壁纸按屏幕的 ContentScale.Crop 方式裁切、缩小到 1/4，再做一次低成本
 * 盒式模糊（等效于全分辨率约 18px 的模糊半径）。
 *
 * 必须在后台线程调用。直接缩小再模糊，模糊的是 320×180 这一级，不是整张
 * 1280×720；API 29 上 Modifier.blur / RenderEffect 都不可用，CPU 的代价要压到最低。
 */
internal fun blurWallpaper(src: ImageBitmap, screenW: Int, screenH: Int): ImageBitmap? {
    if (screenW <= 0 || screenH <= 0) return null
    val tw = (screenW / 4).coerceAtLeast(1)
    val th = (screenH / 4).coerceAtLeast(1)
    return runCatching {
        val bitmap = src.asAndroidBitmap()
        val srcRatio = bitmap.width.toFloat() / bitmap.height.toFloat()
        val dstRatio = screenW.toFloat() / screenH.toFloat()
        val cropW: Int
        val cropH: Int
        if (srcRatio > dstRatio) {
            // 原图更宽：裁左右，完整保留高度
            cropH = bitmap.height
            cropW = (cropH * dstRatio).toInt().coerceIn(1, bitmap.width)
        } else {
            cropW = bitmap.width
            cropH = (cropW / dstRatio).toInt().coerceIn(1, bitmap.height)
        }
        val left = (bitmap.width - cropW) / 2
        val top = (bitmap.height - cropH) / 2

        val small = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(small)
        canvas.drawBitmap(
            bitmap,
            Rect(left, top, left + cropW, top + cropH),
            Rect(0, 0, tw, th),
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        )

        val pixels = IntArray(tw * th)
        small.getPixels(pixels, 0, tw, 0, 0, tw, th)
        repeatedBoxBlur(pixels, tw, th)
        small.setPixels(pixels, 0, tw, 0, 0, tw, th)
        small.asImageBitmap()
    }.getOrNull()
}

/** 动态帧模糊复用读写像素数组与输出位图，避免高帧率下每帧分配大对象造成 GC 压力 */
private object LiveBlurScratch {
    var pixels = IntArray(0)
    var temp = IntArray(0)
    var lutRadius = -1
    var lut = IntArray(0)
    var outW = 0
    var outH = 0
    var outIndex = 0
    var outBitmaps: Array<Bitmap> = emptyArray()
    var outImages: Array<ImageBitmap> = emptyArray()

    fun lutFor(radius: Int): IntArray {
        if (lutRadius == radius && lut.isNotEmpty()) return lut
        val span = radius * 2 + 1
        val half = span / 2
        val arr = IntArray(255 * span + 1) { (it + half) / span }
        lutRadius = radius
        lut = arr
        return arr
    }
}

/**
 * 把自研动态壁纸传来的镜像帧按配置的模糊半径做成卡片背景帧。
 *
 * 性能要点（车机上 640×360、20fps 时这里是桌面最大的 CPU/GC 来源）：
 *  - 输出位图三缓冲复用，不再每帧 Bitmap.createBitmap 分配 ~1MB；
 *  - 模糊只处理 RGB（镜像帧恒为不透明），用查表代替逐像素浮点除法；
 *  - 滑动窗口去掉 per-pixel 的 coerceIn/函数调用。
 */
internal fun blurLiveFrame(src: Bitmap, blurRadius: Int = 1): ImageBitmap? {
    val w = src.width
    val h = src.height
    if (w <= 0 || h <= 0) return null
    val radius = blurRadius.coerceIn(1, 12)
    return runCatching {
        synchronized(LiveBlurScratch) {
            val size = w * h
            if (LiveBlurScratch.pixels.size != size) {
                LiveBlurScratch.pixels = IntArray(size)
                LiveBlurScratch.temp = IntArray(size)
            }
            val pixels = LiveBlurScratch.pixels
            src.getPixels(pixels, 0, w, 0, 0, w, h)
            // 镜像帧的分辨率与模糊半径由山野壁纸「磨砂输出与模糊」统一配置：
            // 提高镜像分辨率后可以在保留飞鸟/星星轮廓的前提下把半径调大，磨砂更柔。
            liveFrostedBlur(pixels, LiveBlurScratch.temp, w, h, radius)
            if (LiveBlurScratch.outBitmaps.isEmpty() ||
                LiveBlurScratch.outW != w || LiveBlurScratch.outH != h
            ) {
                LiveBlurScratch.outW = w
                LiveBlurScratch.outH = h
                LiveBlurScratch.outBitmaps = Array(OUT_BUFFER_COUNT) {
                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                }
                LiveBlurScratch.outImages =
                    Array(OUT_BUFFER_COUNT) { LiveBlurScratch.outBitmaps[it].asImageBitmap() }
                LiveBlurScratch.outIndex = 0
            }
            val idx = LiveBlurScratch.outIndex
            LiveBlurScratch.outBitmaps[idx].setPixels(pixels, 0, w, 0, 0, w, h)
            LiveBlurScratch.outIndex = (idx + 1) % OUT_BUFFER_COUNT
            LiveBlurScratch.outImages[idx]
        }
    }.getOrNull()
}

/** 输出位图池大小：桌面绘制/合成偶尔慢一拍时不至于写到正在被采样的那张 */
private const val OUT_BUFFER_COUNT = 3

/** 动态壁纸镜像帧的磨砂：2 遍可分离盒式模糊，半径来自壁纸 App 下发的配置 */
private fun liveFrostedBlur(pixels: IntArray, temp: IntArray, w: Int, h: Int, radius: Int) {
    val lut = LiveBlurScratch.lutFor(radius)
    repeat(2) {
        boxBlurOpaque(pixels, temp, w, h, radius = radius, horizontal = true, lut = lut)
        boxBlurOpaque(temp, pixels, w, h, radius = radius, horizontal = false, lut = lut)
    }
}

/**
 * 只模糊 RGB、输出恒不透明的盒式模糊，带滑动窗口查表。
 * 用于动态帧（镜像帧本身就是 ARGB_8888 不透明画面），比通用版少了
 * alpha 通道的求和/除法，且逐像素不再调用 pack() / coerceIn()。
 */
private fun boxBlurOpaque(
    src: IntArray,
    dst: IntArray,
    w: Int,
    h: Int,
    radius: Int,
    horizontal: Boolean,
    lut: IntArray
) {
    if (horizontal) {
        for (y in 0 until h) {
            val row = y * w
            var sr = 0
            var sg = 0
            var sb = 0
            for (k in -radius..radius) {
                val c = src[row + k.coerceIn(0, w - 1)]
                sr += (c shr 16) and 0xFF
                sg += (c shr 8) and 0xFF
                sb += c and 0xFF
            }
            var x = 0
            while (x < w - 1) {
                dst[row + x] = OPAQUE or (lut[sr] shl 16) or (lut[sg] shl 8) or lut[sb]
                val outX = x - radius
                val intoX = x + radius + 1
                val out = src[row + if (outX < 0) 0 else outX]
                val into = src[row + if (intoX >= w) w - 1 else intoX]
                sr += ((into shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                sg += ((into shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                sb += (into and 0xFF) - (out and 0xFF)
                x++
            }
            // 最后一个像素只写不推进窗口，避免越界/多余更新
            dst[row + w - 1] = OPAQUE or (lut[sr] shl 16) or (lut[sg] shl 8) or lut[sb]
        }
    } else {
        for (x in 0 until w) {
            var sr = 0
            var sg = 0
            var sb = 0
            for (k in -radius..radius) {
                val c = src[k.coerceIn(0, h - 1) * w + x]
                sr += (c shr 16) and 0xFF
                sg += (c shr 8) and 0xFF
                sb += c and 0xFF
            }
            var y = 0
            while (y < h - 1) {
                dst[y * w + x] = OPAQUE or (lut[sr] shl 16) or (lut[sg] shl 8) or lut[sb]
                val outY = y - radius
                val intoY = y + radius + 1
                val out = src[(if (outY < 0) 0 else outY) * w + x]
                val into = src[(if (intoY >= h) h - 1 else intoY) * w + x]
                sr += ((into shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                sg += ((into shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                sb += (into and 0xFF) - (out and 0xFF)
                y++
            }
            dst[(h - 1) * w + x] = OPAQUE or (lut[sr] shl 16) or (lut[sg] shl 8) or lut[sb]
        }
    }
}

private const val OPAQUE = 0xFF000000.toInt()

/**
 * 3 遍可分离盒式模糊。半径 4 在 1/4 分辨率下约等于全分辨率 18px 的 σ，
 * 三次 3x3 高斯近似，卡片这种小面积够用了。滑动窗口 O(1)/像素。
 */
private fun repeatedBoxBlur(pixels: IntArray, w: Int, h: Int) {
    val temp = IntArray(pixels.size)
    repeat(3) {
        boxBlur(pixels, temp, w, h, radius = 4, horizontal = true)
        boxBlur(temp, pixels, w, h, radius = 4, horizontal = false)
    }
}

private fun boxBlur(
    src: IntArray,
    dst: IntArray,
    w: Int,
    h: Int,
    radius: Int,
    horizontal: Boolean
) {
    val inv = 1f / (radius * 2 + 1)
    if (horizontal) {
        for (y in 0 until h) {
            val row = y * w
            var sa = 0
            var sr = 0
            var sg = 0
            var sb = 0
            for (k in -radius..radius) {
                val c = src[row + k.coerceIn(0, w - 1)]
                sa += (c ushr 24) and 0xFF
                sr += (c shr 16) and 0xFF
                sg += (c shr 8) and 0xFF
                sb += c and 0xFF
            }
            for (x in 0 until w) {
                dst[row + x] = pack(sa, sr, sg, sb, inv)
                val out = src[row + (x - radius).coerceIn(0, w - 1)]
                val into = src[row + (x + radius + 1).coerceIn(0, w - 1)]
                sa += ((into ushr 24) and 0xFF) - ((out ushr 24) and 0xFF)
                sr += ((into shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                sg += ((into shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                sb += (into and 0xFF) - (out and 0xFF)
            }
        }
    } else {
        for (x in 0 until w) {
            var sa = 0
            var sr = 0
            var sg = 0
            var sb = 0
            for (k in -radius..radius) {
                val c = src[k.coerceIn(0, h - 1) * w + x]
                sa += (c ushr 24) and 0xFF
                sr += (c shr 16) and 0xFF
                sg += (c shr 8) and 0xFF
                sb += c and 0xFF
            }
            for (y in 0 until h) {
                dst[y * w + x] = pack(sa, sr, sg, sb, inv)
                val out = src[(y - radius).coerceIn(0, h - 1) * w + x]
                val into = src[(y + radius + 1).coerceIn(0, h - 1) * w + x]
                sa += ((into ushr 24) and 0xFF) - ((out ushr 24) and 0xFF)
                sr += ((into shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                sg += ((into shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                sb += (into and 0xFF) - (out and 0xFF)
            }
        }
    }
}

private fun pack(sa: Int, sr: Int, sg: Int, sb: Int, inv: Float): Int {
    val a = (sa * inv).toInt().coerceIn(0, 255)
    val r = (sr * inv).toInt().coerceIn(0, 255)
    val g = (sg * inv).toInt().coerceIn(0, 255)
    val b = (sb * inv).toInt().coerceIn(0, 255)
    return (a shl 24) or (r shl 16) or (g shl 8) or b
}
