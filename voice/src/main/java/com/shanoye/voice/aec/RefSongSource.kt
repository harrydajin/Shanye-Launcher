package com.shanoye.voice.aec

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Log

/**
 * 歌曲参考源（零权限路线）。
 *
 * 桌面只把"正在放哪首歌、放到第几毫秒、是不是在放"发过来，这里自己把这首歌
 * 解码成 16k 单声道，按播放位置切片给 AEC 当参考。
 *
 * 为什么不用 AudioPlaybackCapture：那个 API 的 Builder 强制要 MediaProjection，
 * 抓自家音频也得弹一次系统授权框，做不到零权限。
 *
 * 时序：以收到消息那一刻的墙钟为锚点，playing 时按实时外推位置；
 * 桌面上暂停/跳转/切歌都会再发一次消息把锚点校准回来。
 *
 * 解码不是从文件头开始的：一首 9 分钟的 MV 从头解要十几秒，这段时间参考一直是空的。
 * 改成从当前播放位置前 1 秒 seek 过去，解 [SEG_MS] 这么长；解到尾巴再顺着续下一段。
 */
object RefSongSource {

    private const val TAG = "AecRefSong"
    const val SR = 16000

    /** 一段解码结果：PCM 本身 + 它第 0 个样本对应歌曲的第几个 16k 样本 */
    private class Seg(val pcm: ShortArray, val base: Long)

    /**
     * 整体替换，不做分段赋值：换段时 pcm 和 base 必须一起变，
     * 否则是"新基准 + 旧数据"，算出来的位置全是错的。
     */
    @Volatile private var seg: Seg? = null
    @Volatile private var path: String? = null
    @Volatile private var anchorPosMs = 0L
    @Volatile private var anchorAt = 0L
    @Volatile private var playing = false

    /** 每次只解这么长（毫秒）。AEC 只要有当前时刻附近的连续参考，不需要整首。
     *  60 秒一段：解码约一秒，续解也不会太频繁 */
    private const val SEG_MS = 60_000L

    /** 从当前位置往前多解一点，避免刚开口那几百毫秒没数据 */
    private const val PRE_MS = 1_500L

    /** 每次换曲 / 续段递增，老解码线程看到代际变了就自己退出 */
    private var gen = 0

    /** 上一次续段的时刻，防止越界时每帧都去解一遍 */
    @Volatile private var extendAt = 0L

    /** 有解码线程在跑。续解必须等它跑完，否则每秒都开一个新线程、把上一个作废，永远解不出来 */
    @Volatile private var decoding = false

    /** 剩余不足这么多就提前续解，新旧两段能无缝接上 */
    private const val PREEXT_S = 5L

    /** 桌面通知：当前曲目、位置、是否在放 */
    fun onState(p: String?, positionMs: Long, isPlaying: Boolean) {
        if (p.isNullOrBlank()) {
            playing = false
            return
        }
        anchorPosMs = positionMs.coerceAtLeast(0)
        anchorAt = SystemClock.elapsedRealtime()
        playing = isPlaying
        if (p != path) {
            path = p
            seg = null
            cursor = -1L
            val g = synchronized(this) { ++gen }
            val startMs = (positionMs - PRE_MS).coerceAtLeast(0)
            Log.i(TAG, "换曲解码 ${p.substringAfterLast('/')} @${positionMs}ms（从 ${startMs}ms 起解）")
            startDecode(p, g, startMs)
        } else {
            Log.i(TAG, "位置校准 ${positionMs}ms playing=$isPlaying")
        }
    }

    private fun startDecode(p: String, g: Int, startMs: Long) {
        decoding = true
        Thread({ decode(p, g, startMs) }, "AecRefSong").also {
            it.isDaemon = true
            it.start()
        }
    }

    fun stop() {
        synchronized(this) {
            gen++
            path = null
            seg = null
        }
        playing = false
    }

    fun isReady(): Boolean = seg != null

    /** 当前播放位置（换算成 16k 样本号） */
    private fun posSamples(): Long {
        val base = anchorPosMs * SR / 1000
        return if (playing) base + (SystemClock.elapsedRealtime() - anchorAt) * SR / 1000 else base
    }

    /**
     * 取 n 个样本；未就绪、位置越界都返回 null（AEC 会自动旁路）。
     *
     * 关键：不能每次都按墙钟重新定位。处理一帧的时间不可能是精确的 40ms，
     * 每次重定位都会漏掉或多取几十个样本，参考就被拼碎了 —— 这和之前
     * RefTap 用"取最后 N 帧"踩的坑是同一个。这里维护一个连续游标，
     * 只在偏差超过 200ms 时才用墙钟重新校准（比如拖动进度条）。
     */
    fun take(n: Int): ShortArray? {
        val sg = seg ?: return null
        // 换算成"这段 pcm 里的相对位置"：解码是从播放位置附近 seek 开始的
        val target = posSamples() - sg.base
        if (target < 0) return null
        val d = sg.pcm
        val remain = d.size - (target + n)
        // 快用完了就提前解下一段；解码要一两秒，提前量够才不会断
        if (remain < SR * PREEXT_S) extendIfNeeded()
        if (remain < 0) return null
        if (cursor < 0 || kotlin.math.abs(cursor - target) > SR / 5) {
            cursor = target
        }
        val s = cursor
        if (s < 0 || s + n > d.size) return null
        cursor = s + n
        val i = s.toInt()
        return d.copyOfRange(i, i + n)
    }

    /** 当前读游标（相对本段开头的样本号），-1 表示还没开始读 */
    @Volatile private var cursor = -1L

    private fun extendIfNeeded() {
        if (decoding) return
        val now = SystemClock.elapsedRealtime()
        if (now - extendAt < 1000) return
        extendAt = now
        val p = path ?: return
        val posMs = posSamples() * 1000 / SR
        val startMs = (posMs - PRE_MS).coerceAtLeast(0)
        val g = synchronized(this) { ++gen }
        Log.i(TAG, "续解下一段 ${startMs}ms")
        startDecode(p, g, startMs)
    }

    // ---------------- 解码 ----------------

    private fun decode(p: String, g: Int, startMs: Long) {
        var ex: MediaExtractor? = null
        var codec: MediaCodec? = null
        try {
            ex = MediaExtractor()
            ex.setDataSource(p)
            var ti = -1
            var fmt: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("audio/")) {
                    ti = i
                    fmt = f
                    break
                }
            }
            if (ti < 0 || fmt == null) {
                Log.w(TAG, "没有音频轨")
                return
            }
            ex.selectTrack(ti)
            // 从播放位置附近开始，而不是文件头：整首解要十几秒，那段时间参考全空
            runCatching {
                ex.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }
            val actualUs = runCatching { ex.sampleTime }.getOrDefault(-1L)
            // seek 之后的 ex.sampleTime 报的是"seek 目标"，不是真正解出来的首帧时间：
            // 实测播到中途接上时，参考整体错位 3.4 秒，AEC 怎么都收敛不了。
            // 以第一条解码输出的 PTS 为准（下面 firstPtsUs），这里只做兜底。
            var newBase = if (actualUs > 0) actualUs * SR / 1_000_000 else startMs * SR / 1000
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return
            val srcRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val srcCh = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(fmt, null, null, 0)
            codec.start()

            val step = srcRate.toDouble() / SR
            resampleCursor = 0.0
            val sink = ShortSink()
            // 只解到够 AEC 用的长度就收手，别为了一首歌把整段 MV 都解完
            val limit = (SEG_MS * SR / 1000).toInt()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var firstPtsUs = -1L
            val mono = FloatArray(8192)

            while (!outputDone && sink.size < limit) {
                if (g != gen) return
                if (!inputDone) {
                    val ii = codec.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val ib = codec.getInputBuffer(ii)
                        if (ib == null) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val sz = ex.readSampleData(ib, 0)
                            if (sz < 0) {
                                codec.queueInputBuffer(
                                    ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(ii, 0, sz, ex.sampleTime, 0)
                                ex.advance()
                            }
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 10_000)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
                if (oi >= 0) {
                    val ob = codec.getOutputBuffer(oi)
                    if (ob != null && info.size > 0) {
                        if (firstPtsUs < 0) firstPtsUs = info.presentationTimeUs
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        val sb = ob.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
                        val frames = sb.remaining() / srcCh
                        if (frames > mono.size) {
                            // 超长 buffer（少见）：分段处理，避免再分配
                            var base = 0
                            while (base < frames) {
                                val n = minOf(mono.size, frames - base)
                                mixAndResample(sb, base, n, srcCh, mono, step, sink)
                                base += n
                            }
                        } else {
                            mixAndResample(sb, 0, frames, srcCh, mono, step, sink)
                        }
                    }
                    codec.releaseOutputBuffer(oi, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
            if (g != gen) return
            // 首帧 PTS 才是这段 PCM 真正的起点，seek 目标只是"想去哪"
            // 注意用 >= 0：部分老 MV（24kHz 那类）首帧 PTS 就是 0，
            // 若因 > 0 不成立退回 startMs，参考会整体错位数秒，互相关掉到 0.1。
            if (firstPtsUs >= 0) newBase = firstPtsUs * SR / 1_000_000
            val arr = sink.toArray()
            // 和数据一起换，读侧永远看到的是一致的一组
            seg = Seg(arr, newBase)
            Log.i(
                TAG,
                "解码完成 ${arr.size} 样本 / ${arr.size * 1000L / SR}ms" +
                    "（起点 ${newBase * 1000L / SR}ms，源 ${srcRate}Hz ${srcCh}ch，" +
                    "首帧PTS ${firstPtsUs}us，seek兜底 ${startMs}ms）"
            )
        } catch (t: Throwable) {
            Log.w(TAG, "解码失败：${t.message}")
        } finally {
            // 只清自己这一代的标志：换曲/续解时老线程收尾不能把新线程的占用解除
            if (g == gen) decoding = false
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { ex?.release() }
        }
    }

    /** 重采样相位，跨 buffer 延续（decode 单线程访问） */
    private var resampleCursor = 0.0

    /**
     * 把一段交织 PCM 混成单声道再线性插值到 16k。
     *
     * 线性插值不抗混叠，但参考和麦克风走的是同一首歌，混叠成分也同源，
     * 对自适应滤波影响有限；AEC 内部还有 250Hz 高通兜底。
     */
    private fun mixAndResample(
        sb: java.nio.ShortBuffer,
        base: Int,
        frames: Int,
        ch: Int,
        mono: FloatArray,
        step: Double,
        sink: ShortSink
    ) {
        for (i in 0 until frames) {
            var acc = 0
            val off = (base + i) * ch
            for (c in 0 until ch) acc += sb.get(off + c).toInt()
            mono[i] = acc.toFloat() / ch
        }
        var x = resampleCursor
        while (x < frames) {
            val i0 = x.toInt()
            val f = x - i0
            val a = mono[i0]
            val b = if (i0 + 1 < frames) mono[i0 + 1] else a
            sink.add((a + (b - a) * f).toInt().coerceIn(-32768, 32767).toShort())
            x += step
        }
        resampleCursor = x - frames
    }

    /** 简单的分块 Short 容器，避免 ArrayList<Short> 的装箱开销 */
    private class ShortSink {
        private val chunks = ArrayList<ShortArray>()
        private var cur = ShortArray(1 shl 16)
        private var len = 0
        private var total = 0

        val size: Int get() = total

        fun add(v: Short) {
            if (len == cur.size) {
                chunks.add(cur)
                cur = ShortArray(1 shl 16)
                len = 0
            }
            cur[len++] = v
            total++
        }

        fun toArray(): ShortArray {
            val out = ShortArray(total)
            var p = 0
            for (c in chunks) {
                System.arraycopy(c, 0, out, p, c.size)
                p += c.size
            }
            System.arraycopy(cur, 0, out, p, len)
            return out
        }
    }
}
