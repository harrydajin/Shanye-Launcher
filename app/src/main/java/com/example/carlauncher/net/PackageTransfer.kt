package com.example.carlauncher.net

import java.io.File
import java.net.HttpURLConnection
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A part belongs to one exact manifest digest. A completed APK is still checked by ApkVerify. */
internal object PackageTransfer {
    class Stopped : java.io.IOException()
    class Invalid(val hint: String) : Exception(hint)
    private class Request {
        val stop = AtomicBoolean()
        @Volatile var connection: HttpURLConnection? = null
    }
    data class Snapshot(
        val bytes: Long, val total: Long, val rate: Long = 0,
        val paused: Boolean = false, val stopping: Boolean = false,
        val digest: String = ""
    ) {
        val percent get() = if (total > 0L) (bytes * 100 / total).toInt().coerceIn(0, 100) else -1
        val eta get() = if (rate > 0 && total > bytes) (total - bytes + rate - 1) / rate else 0
    }
    private val running = ConcurrentHashMap<String, Request>()
    private val statuses = ConcurrentHashMap<String, MutableStateFlow<Snapshot?>>()
    private fun status(id: String) = statuses.computeIfAbsent(id) { MutableStateFlow(null) }
    fun watch(id: String): StateFlow<Snapshot?> = status(id)
    fun cancel(id: String) {
        val task = running[id] ?: return
        if (!task.stop.compareAndSet(false, true)) return
        val flow = status(id)
        val current = flow.value
        if (current != null && !current.paused) flow.compareAndSet(current, current.copy(stopping = true))
        task.connection?.let { connection ->
            kotlin.concurrent.thread(name = "pause-$id", isDaemon = true) { runCatching { connection.disconnect() } }
        }
    }
    fun active(id: String) = running.containsKey(id)

    // 只记录字节数和摘要，不持久化服务地址、下载链接或会话。
    fun restore(id: String, out: File) {
        val flow = status(id)
        if (active(id) || flow.value?.paused == false) return
        val read = File(out.path + ".part").length()
        val tag = File(out.path + ".sha256")
        val totalFile = File(out.path + ".length")
        val digest = if (tag.length() == 64L) runCatching { tag.readText() }.getOrNull() else null
        val total = if (totalFile.length() in 1..20)
            runCatching { totalFile.readText().toLong() }.getOrDefault(0L) else 0L
        if (digest != null && read > 0 && !active(id)) flow.compareAndSet(null,
            Snapshot(read, total, paused = true, digest = digest))
    }

    fun discard(id: String, out: File): Boolean {
        val lock = Request()
        if (running.putIfAbsent(id, lock) != null) return false
        try {
            val part = File(out.path + ".part")
            if (part.exists() && !part.delete()) return false
            File(out.path + ".length").delete()
            status(id).value = null
            return true
        } finally { running.remove(id, lock) }
    }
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
        val task = Request()
        val stopped = task.stop
        if (running.putIfAbsent(id, task) != null) throw Invalid("此应用已有下载任务")
        val flow = status(id)
        val part = File(out.path + ".part")
        val totalFile = File(out.path + ".length")
        val tag = File(out.path + ".sha256")
        fun checkStop() { if (stopped.get() || cancelled()) throw Stopped() }
        try {
            val old = if (tag.length() == 64L) tag.readText() else ""
            if (!digest.equals(old, true)) {
                if ((out.exists() && !out.delete()) || (part.exists() && !part.delete()))
                    throw Invalid("不能更新下载缓存")
                totalFile.delete()
                tag.writeText(digest)
            }
            checkStop()
            if (out.length() in 1L..limit && (declared == 0L || declared == out.length())) {
                progress(100, "正在核验缓存安装包")
                return
            }
            if (part.length() > limit || (declared > 0 && part.length() > declared)) part.delete()
            val cachedTotal = if (declared > 0) declared else if (totalFile.length() in 1..20)
                runCatching { totalFile.readText().toLong() }.getOrDefault(0L) else 0L
            if (cachedTotal in 1..limit && part.length() == cachedTotal && part.renameTo(out)) {
                progress(100, "正在核验缓存安装包")
                return
            }
            repeat(2) {
                checkStop()
                val offset = part.length()
                flow.value = Snapshot(offset, cachedTotal, digest = digest)
                val connection = open(offset)
                task.connection = connection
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
                    if (total > 0) totalFile.writeText(total.toString()) else totalFile.delete()
                    var read = start
                    var last = System.nanoTime()
                    var previous = start
                    var speed = 0L
                    flow.value = Snapshot(start, total, digest = digest)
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
                                if (now - last >= 300_000_000L || read == total) {
                                    checkStop()
                                    val sample = ((read - previous) * 1_000_000_000L / (now - last).coerceAtLeast(1L))
                                    speed = if (speed == 0L) sample else (speed * 2 + sample) / 3
                                    last = now
                                    previous = read
                                    flow.value = Snapshot(read, total, speed, digest = digest)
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
                } finally { task.connection = null; connection.disconnect() }
            }
            throw Invalid("无法续传，请重新下载")
        } catch (e: Exception) {
            if (stopped.get() || cancelled()) throw Stopped()
            throw e
        } finally {
            val bytes = part.length()
            flow.value = if (bytes > 0 || stopped.get()) Snapshot(bytes,
                flow.value?.total ?: declared, paused = true, digest = digest) else null
            if (out.isFile) totalFile.delete()
            running.remove(id, task)
        }
    }

    private fun File.outputStreamFor(offset: Long) = java.io.FileOutputStream(this, offset > 0)
}
