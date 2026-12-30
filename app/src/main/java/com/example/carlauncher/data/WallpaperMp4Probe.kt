package com.example.carlauncher.data

import java.io.File
import java.io.RandomAccessFile

/**
 * 轻量 MP4 探测：不解码整段视频，只读容器盒判断是否满足本地动态壁纸的导入限制。
 * 支持普通 H.264 MP4 与从实况 JPG 尾部提取出的 MP4。
 */
data class Mp4ProbeResult(
    val ok: Boolean,
    val codec: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0L,
    val fps: Double = 0.0,
    val reason: String = ""
)

object WallpaperMp4Probe {
    const val MAX_BYTES = 100L * 1024 * 1024
    const val MAX_LONG_SIDE = 1280
    const val MAX_SHORT_SIDE = 720
    const val MAX_FPS = 30.5
    const val MAX_DURATION_MS = 120_000L

    private val H264 = setOf("avc1", "avc3")
    private val H265 = setOf("hvc1", "hev1")
    private val NEXT_BOX_AFTER_FTYP = setOf("moov", "mdat", "free", "wide", "uuid", "meta", "skip", "pdin")

    fun probe(file: File): Mp4ProbeResult {
        if (!file.isFile) return fail("文件不存在")
        val len = file.length()
        if (len <= 0L) return fail("视频文件为空")
        if (len > MAX_BYTES) {
            return fail("文件 ${fmtMb(len)}，超过 100MB 上限")
        }
        return runCatching {
            RandomAccessFile(file, "r").use { raf -> probeRaf(raf, len) }
        }.getOrElse { e ->
            fail("读取视频文件失败：${e.message ?: "未知错误"}")
        }
    }

    private fun probeRaf(raf: RandomAccessFile, fileLen: Long): Mp4ProbeResult {
        var pos = 0L
        var hasFtyp = false
        var moov: Box? = null
        while (pos + 8L <= fileLen) {
            val b = readBox(raf, pos, fileLen) ?: break
            if (b.type == "ftyp") hasFtyp = true
            if (b.type == "moov") {
                moov = b
                break
            }
            if (b.size < 8L) break
            pos = b.end
        }
        if (!hasFtyp) return fail("未识别的视频容器（不是标准 MP4）")
        val moovBox = moov ?: return fail("MP4 缺少 moov 轨道信息（文件可能未写入完整）")

        var video: VideoTrack? = null
        forEachChild(raf, moovBox) { child ->
            if (child.type != "trak" || video != null) return@forEachChild
            val t = readTrack(raf, child) ?: return@forEachChild
            if (t.handler == "vide") video = t
        }
        val track = video ?: return fail("未找到视频轨道（仅音频 MP4 不能作为动态壁纸）")
        val fmt = track.format.lowercase()
        if (fmt in H265) {
            return fail("视频为 H.265/HEVC 编码，暂不支持；请转成 H.264（avc1）普通 8bit MP4")
        }
        if (fmt !in H264) {
            return fail("视频编码 ${track.format.ifBlank { "未知" }} 不支持；仅支持 H.264（avc1）普通 MP4")
        }
        if (track.width <= 0 || track.height <= 0) return fail("读不到视频分辨率")
        val longSide = maxOf(track.width, track.height)
        val shortSide = minOf(track.width, track.height)
        if (longSide > MAX_LONG_SIDE || shortSide > MAX_SHORT_SIDE) {
            return fail("分辨率 ${track.width}×${track.height} 超出 1280×720 上限，请先缩小后再导入")
        }
        val durationMs = if (track.timescale > 0 && track.duration > 0L) {
            track.duration * 1000L / track.timescale
        } else if (track.timescale > 0) {
            track.sttsTotalDelta * 1000L / track.timescale
        } else 0L
        if (durationMs <= 500L) return fail("视频时长过短或无法读取")
        if (durationMs > MAX_DURATION_MS) {
            return fail("视频时长 ${formatDuration(durationMs)}，超过 2 分钟上限")
        }
        val fps = if (track.sttsSamples > 0 && durationMs > 0L) {
            track.sttsSamples * 1000.0 / durationMs
        } else 0.0
        if (fps > MAX_FPS) {
            return fail("视频帧率约 ${"%.0f".format(fps)} fps，超过 30fps 上限")
        }
        return Mp4ProbeResult(
            ok = true,
            codec = track.format,
            width = track.width,
            height = track.height,
            durationMs = durationMs,
            fps = fps
        )
    }

    /** 在 JPG 中寻找可识别的 MP4 容器起点（ftyp 前 4 字节的 box 起始偏移）；没有返回 -1。 */
    fun findEmbeddedVideoOffset(file: File): Long {
        if (!file.isFile || file.length() < 16L) return -1L
        val len = file.length()
        val chunk = ByteArray(1 shl 20)
        val needle = byteArrayOf(0x66, 0x74, 0x79, 0x70) // ftyp
        var filePos = 0L
        var carry = 0
        var candidates = 0
        RandomAccessFile(file, "r").use { raf ->
            while (filePos < len && candidates < 8) {
                val read = raf.read(chunk, carry, chunk.size - carry)
                if (read <= 0) break
                val avail = carry + read
                for (i in 4 until avail - 3) {
                    if (chunk[i] != needle[0] || chunk[i + 1] != needle[1] ||
                        chunk[i + 2] != needle[2] || chunk[i + 3] != needle[3]
                    ) continue
                    val absFtyp = filePos - carry + i
                    if (absFtyp < 4L) continue
                    val start = absFtyp - 4L
                    val size = readU32(raf, start)
                    if (size < 8L || start + size > len) continue
                    val nextType = if (start + size + 8L <= len) readAscii(raf, start + size + 4L, 4) else ""
                    if (nextType.isBlank() || nextType in NEXT_BOX_AFTER_FTYP) {
                        candidates++
                        // 必须有 ftyp 之后的 box 或 moov 存在；交给 probe 再确认编码与轨道
                        if (nextType in NEXT_BOX_AFTER_FTYP) return start
                    }
                }
                carry = minOf(7, avail)
                if (carry > 0) System.arraycopy(chunk, avail - carry, chunk, 0, carry)
                filePos += read.toLong()
            }
        }
        return -1L
    }

    private data class VideoTrack(
        var handler: String = "",
        var format: String = "",
        var width: Int = 0,
        var height: Int = 0,
        var timescale: Long = 0L,
        var duration: Long = 0L,
        var sttsSamples: Long = 0L,
        var sttsTotalDelta: Long = 0L
    )

    private fun readTrack(raf: RandomAccessFile, trak: Box): VideoTrack? {
        val out = VideoTrack()
        var found = false
        forEachChild(raf, trak) { child ->
            if (child.type != "mdia") return@forEachChild
            found = true
            forEachChild(raf, child) { mdiaChild ->
                when (mdiaChild.type) {
                    "mdhd" -> readMdhd(raf, mdiaChild, out)
                    "hdlr" -> if (mdiaChild.payloadSize >= 12L) {
                        out.handler = readAscii(raf, mdiaChild.payloadStart + 8L, 4)
                    }
                    "minf" -> forEachChild(raf, mdiaChild) { minfChild ->
                        if (minfChild.type != "stbl") return@forEachChild
                        forEachChild(raf, minfChild) { stblChild ->
                            when (stblChild.type) {
                                "stsd" -> readStsd(raf, stblChild, out)
                                "stts" -> readStts(raf, stblChild, out)
                            }
                        }
                    }
                }
            }
        }
        return if (found) out else null
    }

    private fun readMdhd(raf: RandomAccessFile, b: Box, out: VideoTrack) {
        if (b.payloadSize < 20L) return
        val version = raf.readByteAt(b.payloadStart)
        if (version.toInt() == 1 && b.payloadSize >= 32L) {
            out.timescale = readU32(raf, b.payloadStart + 20L)
            out.duration = readU64(raf, b.payloadStart + 24L)
        } else {
            out.timescale = readU32(raf, b.payloadStart + 12L)
            out.duration = readU32(raf, b.payloadStart + 16L)
        }
    }

    private fun readStsd(raf: RandomAccessFile, b: Box, out: VideoTrack) {
        if (b.payloadSize < 16L) return
        val count = readU32(raf, b.payloadStart + 4L)
        if (count <= 0L) return
        val entryStart = b.payloadStart + 8L
        val entry = readBox(raf, entryStart, b.end) ?: return
        out.format = entry.type
        val samplePayload = entry.payloadStart
        if (entry.payloadSize >= 28L) {
            out.width = readU16(raf, samplePayload + 24L)
            out.height = readU16(raf, samplePayload + 26L)
        }
    }

    private fun readStts(raf: RandomAccessFile, b: Box, out: VideoTrack) {
        if (b.payloadSize < 8L) return
        val entries = readU32(raf, b.payloadStart + 4L).coerceAtMost(200_000L)
        var p = b.payloadStart + 8L
        var i = 0L
        while (i < entries && p + 8L <= b.end) {
            val n = readU32(raf, p)
            val delta = readU32(raf, p + 4L)
            out.sttsSamples += n
            out.sttsTotalDelta += n * delta
            p += 8L
            i++
        }
    }

    private data class Box(
        val start: Long,
        val size: Long,
        val type: String,
        val payloadStart: Long,
        val payloadSize: Long,
        val end: Long
    )

    private inline fun forEachChild(raf: RandomAccessFile, parent: Box, action: (Box) -> Unit) {
        var pos = parent.payloadStart
        var guard = 0
        while (pos + 8L <= parent.end && guard++ < 10_000) {
            val child = readBox(raf, pos, parent.end) ?: break
            action(child)
            if (child.size < 8L) break
            pos = child.end
        }
    }

    private fun readBox(raf: RandomAccessFile, pos: Long, parentEnd: Long): Box? {
        if (pos + 8L > parentEnd) return null
        val size32 = readU32(raf, pos)
        val type = readAscii(raf, pos + 4L, 4)
        var header = 8L
        var size = size32
        if (size32 == 1L) {
            if (pos + 16L > parentEnd) return null
            size = readU64(raf, pos + 8L)
            header = 16L
        } else if (size32 == 0L) {
            size = parentEnd - pos
        }
        if (size < header || pos + size > parentEnd) return null
        return Box(pos, size, type, pos + header, size - header, pos + size)
    }

    private fun readU16(raf: RandomAccessFile, pos: Long): Int {
        raf.seek(pos)
        return raf.readUnsignedShort()
    }

    private fun readU32(raf: RandomAccessFile, pos: Long): Long {
        raf.seek(pos)
        return raf.readInt().toLong() and 0xFFFF_FFFFL
    }

    private fun readU64(raf: RandomAccessFile, pos: Long): Long {
        raf.seek(pos)
        return raf.readLong()
    }

    private fun readAscii(raf: RandomAccessFile, pos: Long, n: Int): String {
        val bytes = ByteArray(n)
        raf.seek(pos)
        if (raf.read(bytes) != n) return ""
        return String(bytes, Charsets.ISO_8859_1)
    }

    private fun RandomAccessFile.readByteAt(pos: Long): Byte {
        seek(pos)
        return readByte()
    }

    private fun fmtMb(bytes: Long): String = "%.1fMB".format(bytes / (1024.0 * 1024.0))

    private fun formatDuration(ms: Long): String {
        val sec = ms / 1000L
        return if (sec >= 60L) "${sec / 60} 分 ${sec % 60} 秒" else "${sec} 秒"
    }

    private fun fail(reason: String) = Mp4ProbeResult(ok = false, reason = reason)
}