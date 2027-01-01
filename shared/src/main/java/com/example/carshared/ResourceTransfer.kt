package com.example.carshared

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

/** 语音模型和壁纸使用同一套续传校验。地址和授权信息始终由各自的客户端提供。 */
internal object ResourceTransfer {
    data class Progress(val bytes: Long, val total: Long, val rate: Long = 0) {
        val percent get() = (bytes * 100 / total).toInt().coerceIn(0, 100)
        fun label(): String {
            val amount = String.format(Locale.ROOT, "%.1f / %.1f MB", bytes / 1048576.0, total / 1048576.0)
            val speed = if (rate > 0) String.format(Locale.ROOT, " · %.1f MB/s", rate / 1048576.0) else ""
            return "$percent% · $amount$speed"
        }
    }

    fun start(offset: Long, size: Long, status: Int, range: String?, length: Long): Long {
        val begin = when {
            status == 200 -> 0L
            status == 206 && offset in 1 until size && range == "bytes $offset-${size-1}/$size" -> offset
            else -> throw IOException("下载位置不匹配")
        }
        if (length >= 0 && length != size - begin) throw IOException("文件大小不符")
        return begin
    }

    fun copy(input: InputStream, file: File, offset: Long, size: Long, sha: String, check: () -> Unit,
             progress: (Progress) -> Unit) {
        require(size > 0 && offset in 0..size && (offset == 0L || offset == file.length()))
        val buf = ByteArray(64 * 1024)
        val digest = MessageDigest.getInstance("SHA-256")
        var count = 0L
        if (offset > 0) file.inputStream().use { prefix ->
            while (true) {
                check()
                val n = prefix.read(buf)
                if (n < 0) break
                count += n
                digest.update(buf, 0, n)
            }
            if (count != offset) throw IOException("已下载内容发生变化")
        }
        check()
        var mark = System.nanoTime()
        var previous = count
        progress(Progress(count, size))
        FileOutputStream(file, offset > 0).use { output ->
            while (true) {
                check()
                val n = input.read(buf)
                if (n < 0) break
                check()
                count += n
                if (count > size) throw IOException("文件大小超过清单")
                output.write(buf, 0, n)
                digest.update(buf, 0, n)
                val elapsed = System.nanoTime() - mark
                if (elapsed > 350_000_000L || count == size) {
                    val rate = if (elapsed < 100_000_000L) 0L else (count - previous) * 1_000_000_000L / elapsed
                    progress(Progress(count, size, rate))
                    previous = count
                    mark = System.nanoTime()
                }
            }
        }
        check()
        if (count != size) throw IOException("文件下载中断")
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (!actual.equals(sha, true)) {
            file.delete()
            throw IOException("文件校验不通过，请重新下载")
        }
    }
}
