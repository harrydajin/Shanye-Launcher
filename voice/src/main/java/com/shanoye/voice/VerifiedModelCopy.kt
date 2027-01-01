package com.shanoye.voice

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

internal object VerifiedModelCopy {
    fun copy(input: InputStream, file: File, release: SpeechModelRelease, progress: (Int) -> Unit) {
        val hash = MessageDigest.getInstance("SHA-256")
        var count = 0L
        var last = -1
        val block = ByteArray(65536)
        file.outputStream().use { out ->
            while (true) {
                val n = input.read(block)
                if (n == -1) break
                count += n
                if (count > release.size) throw IOException("模型过大")
                hash.update(block, 0, n)
                out.write(block, 0, n)
                val percent = (count * 100 / release.size).toInt()
                if (last != percent) { last = percent; progress(percent) }
            }
        }
        if (count != release.size || hash.digest().joinToString("") { "%02x".format(it) } != release.sha256)
            throw IOException("模型下载不完整或摘要不符")
    }
}
