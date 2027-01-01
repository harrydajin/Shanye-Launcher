package com.example.carlauncher.net

import java.io.File
import java.net.HttpURLConnection
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** A part belongs to one exact manifest digest. A completed APK is still checked by ApkVerify. */
internal object PackageTransfer {
    class Stopped : java.io.IOException()
    class Invalid(val hint: String) : Exception(hint)
    private val running = ConcurrentHashMap<String, AtomicBoolean>()
    fun cancel(id: String) { running[id]?.set(true) }
    fun active(id: String) = running.containsKey(id)
    fun size(bytes: Long) = if (bytes <= 0) "未知大小" else
        String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1048576.0)

    private val range = Regex("""bytes (\d+)-(\d+)/(\d+)""")
    fun validRange(value: String, start: Long, length: Long, expected: Long, limit: Long): Long? {
        val match = range.matchEntire(value.trim()) ?: return null
        val a = match.groupValues[1].toLongOrNull() ?: return null
        val b = match.groupValues[2].toLongOrNull() ?: return null
        val total = match.groupValues[3].toLongOrNull() ?: return null
        return total.takeIf { a == start && a >= 0 && a <= b && total in 1L..limit && b == total - 1 &&
            (length < 0 || length == total - a) && (expected <= 0 || total == expected) }
    }

    fun receive(id: String, out: File, digest: String, declared: Long, limit: Long,
                cancelled: () -> Boolean, progress: (Int,String) -> Unit,
                open: (Long) -> HttpURLConnection) {
        if (!digest.matches(Regex("[a-fA-F0-9]{64}")) || declared !in 0L..limit)
            throw Invalid("安装包清单无效，请重新检查")
        val stopped = AtomicBoolean()
        if (running.putIfAbsent(id, stopped) != null) throw Invalid("此应用已有下载任务")
        val part = File(out.path + ".part")
        val tag = File(out.path + ".sha256")
        fun checkStop() { if (stopped.get() || cancelled()) throw Stopped() }
        try {
            val old = if (tag.length() == 64L) tag.readText() else ""
            if (!digest.equals(old, true)) {
                if ((out.exists() && !out.delete()) || (part.exists() && !part.delete()))
                    throw Invalid("不能更新下载缓存")
                tag.writeText(digest)
            }
            checkStop()
            if (out.length() in 1L..limit && (declared == 0L || declared == out.length())) {
                progress(100, "正在核验缓存安装包")
                return
            }
            if (part.length() >= limit || (declared > 0 && part.length() >= declared)) part.delete()
            repeat(2) {
                checkStop()
                val offset = part.length()
                val connection = open(offset)
                try {
                    checkStop()
                    val code = connection.responseCode
                    val len = connection.contentLengthLong
                    val start = if (code == 206) offset else 0L
                    val total = when (code) {
                        206 -> validRange(connection.getHeaderField("Content-Range").orEmpty(), offset, len, declared, limit)
                        200 -> if (len > limit || (declared > 0 && len >= 0 && len != declared)) null
                               else declared.takeIf { it > 0 } ?: len
                        416 -> null
                        else -> throw java.io.IOException("HTTP $code")
                    }
                    if (total == null) {
                        part.delete()
                        if (offset > 0L) return@repeat
                        throw Invalid("服务器文件与清单不一致，请重新检查")
                    }
                    val free = part.parentFile!!.usableSpace
                    val remaining = (total - start).coerceAtLeast(0)
                    if (free > 0 && free < remaining + maxOf(16L shl 20, total))
                        throw Invalid("本机空间不足，安装包和安装过程还需约 " + size(remaining + maxOf(16L shl 20, total)))
                    var read = start
                    var last = 0L
                    connection.inputStream.use { input ->
                        part.outputStreamFor(start).use { output ->
                            val buffer = ByteArray(65536)
                            while (true) {
                                checkStop()
                                val n = input.read(buffer)
                                if (n < 0) break
                                read += n
                                if (read > limit || (total > 0 && read > total))
                                    throw Invalid("安装包大小异常，请重新检查")
                                output.write(buffer, 0, n)
                                val now = System.nanoTime()
                                if (last == 0L || now - last > 160000000L) {
                                    last = now
                                    val p = if (total > 0) (read * 100 / total).toInt() else -1
                                    progress(p, (if (start > 0) "续传 " else "下载 ") + size(read) + " / " + size(total))
                                }
                            }
                        }
                    }
                    checkStop()
                    if (read <= 0 || total > 0 && read != total) throw java.io.EOFException()
                    if (!part.renameTo(out)) throw Invalid("无法保存安装包，请检查空间")
                    return
                } finally { connection.disconnect() }
            }
            throw Invalid("无法续传，请重新下载")
        } finally { running.remove(id, stopped) }
    }

    private fun File.outputStreamFor(offset: Long) = java.io.FileOutputStream(this, offset > 0)
}
