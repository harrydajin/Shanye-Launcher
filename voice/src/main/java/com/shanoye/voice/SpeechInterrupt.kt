package com.shanoye.voice

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** One playback. Only a confirmed interruption becomes available to an ASR reader. */
internal class SpeechInterrupt(val id: Int, private val onSpeech: () -> Unit) {
    private val gate = NearSpeech()
    private val lead = ShortArray(16 * 300)
    private var head = 0
    private var saved = 0
    private val frame = ShortArray(320)
    private val reference = ShortArray(320)
    private var fill = 0
    @Volatile var stream: SpeechStream? = null
        private set
    @Volatile private var closed = false
    var frames = 0
        private set
    val stats get() = "frames=$frames peak=" + gate.peak + " ref=" + gate.refPeak +
        " voiced=" + gate.voicedFrames + " run=" + gate.longest

    // SherpaWake normalizes both hardware layouts to [speaker reference, mic] before AEC.
    fun accept(stereo: ByteArray, clean: ByteArray) {
        if (closed || clean.isEmpty() || stereo.size < 4) return
        val count = clean.size / 2
        val pairs = stereo.size / 4
        for (i in 0 until count) {
            frame[fill] = sample(clean, i * 2)
            reference[fill] = sample(stereo, (i * pairs / count) * 4)
            if (++fill == frame.size) {
                fill = 0
                process()
            }
        }
    }

    private fun sample(bytes: ByteArray, i: Int) =
        ((bytes[i].toInt() and 255) or (bytes[i + 1].toInt() shl 8)).toShort()

    private fun process() {
        if (closed) return
        frames++
        stream?.let { it.append(frame); return }
        frame.copyInto(lead, head)
        head = (head + frame.size) % lead.size
        saved = minOf(saved + frame.size, lead.size)
        if (!gate.detect(frame, reference)) return
        synchronized(this) {
            if (closed) return
            val s = SpeechStream()
            if (saved == lead.size) s.append(lead, head, lead.size - head)
            s.append(lead, 0, head)
            stream = s
        }
        onSpeech()
    }

    @Synchronized fun close() {
        closed = true
        stream?.close()
    }
}

/** Keep the beginning, including audio captured during the ASR handshake. */
internal class SpeechStream(val interrupt: Boolean = true) {
    private val lock = Object()
    // 一轮上限 25 秒，另留 3 秒给建连。仅保存在内存中，结束或取消立即清零。
    // 每秒按需分配 32 KiB，短命令不用为最长一句话预留整块数组。
    private val blockSize = 16000
    private val pcm = arrayOfNulls<ShortArray>(28)
    private val capacity = pcm.size * blockSize
    private var end = 0
    private var cursor = 0
    private var closed = false
    private var sealed = false
    private var replayUntil = 0
    val accepting get() = synchronized(lock) { !closed && !sealed && end < capacity }
    val replaying get() = synchronized(lock) { cursor < replayUntil }

    fun append(src: ShortArray, offset: Int = 0, length: Int = src.size) = synchronized(lock) {
        if (closed || sealed || length <= 0) return@synchronized
        var copied = 0
        while (copied < length && end < capacity) {
            val index = end / blockSize
            val start = end % blockSize
            val n = minOf(blockSize - start, length - copied)
            val block = pcm[index] ?: ShortArray(blockSize).also { pcm[index] = it }
            src.copyInto(block, start, offset + copied, offset + copied + n)
            copied += n
            end += n
        }
        lock.notifyAll()
    }

    fun read(buf: ShortArray, offset: Int, length: Int): Int = synchronized(lock) {
        if (end == cursor && accepting) lock.wait(if (cursor == 0 && !interrupt) 2500L else 650L)
        if (closed || end == cursor) return@synchronized -1
        val n = minOf(length, end - cursor)
        var copied = 0
        while (copied < n) {
            val start = cursor % blockSize
            val count = minOf(n - copied, blockSize - start)
            pcm[cursor / blockSize]!!.copyInto(buf, offset + copied, start, start + count)
            copied += count
            cursor += count
        }
        n
    }

    private fun eraseFrom(position: Int) {
        for (index in position / blockSize until pcm.size) {
            val start = (position - index * blockSize).coerceAtLeast(0)
            pcm[index]?.fill(0, start)
            if (start == 0) pcm[index] = null
        }
    }

    // 已提交 END 后，只允许重放这句话，不能把等待服务端期间的下一句话拼上。
    fun sealAtCursor() = synchronized(lock) {
        if (closed) return@synchronized
        eraseFrom(cursor)
        end = cursor
        sealed = true
        lock.notifyAll()
    }

    fun endCapture() = synchronized(lock) {
        sealed = true
        lock.notifyAll()
    }

    fun rewind() = synchronized(lock) {
        replayUntil = cursor
        cursor = 0
    }

    fun close() = synchronized(lock) {
        closed = true
        eraseFrom(0)
        end = 0
        cursor = 0
        replayUntil = 0
        lock.notifyAll()
    }
}

/** 20 ms at 16 kHz. Reject correlated loudspeaker bleed, impulses and broadband noise. */
private class NearSpeech {
    private val ref = ShortArray(320 * 11)
    private val clean = ShortArray(640)
    private var age = 0
    private var floor = 52.0
    private var recentRef = 0.0
    private var evidence = 0
    private var periodic = 0
    var peak = 0
    var refPeak = 0
    var voicedFrames = 0
    var longest = 0

    fun detect(frame: ShortArray, speaker: ShortArray): Boolean {
        age++
        ref.copyInto(ref, 0, speaker.size)
        speaker.copyInto(ref, ref.size - speaker.size)
        clean.copyInto(clean, 0, frame.size)
        frame.copyInto(clean, frame.size)
        var sum = 0.0
        var power = 0.0
        var refPower = 0.0
        var crossings = 0
        var maxAbs = 0
        for (i in frame.indices) {
            val v = frame[i].toInt()
            sum += v
            power += v.toDouble() * v
            refPower += speaker[i].toDouble() * speaker[i]
            maxAbs = max(maxAbs, abs(v))
            if (i > 0 && (v < 0) != (frame[i - 1] < 0)) crossings++
        }
        val rms = sqrt(max(0.0, power / frame.size - (sum / frame.size) * (sum / frame.size)))
        val far = sqrt(refPower / frame.size)
        recentRef = max(far, recentRef * .87)
        peak = max(peak, rms.toInt())
        refPeak = max(refPeak, far.toInt())
        val threshold = maxOf(220.0, floor * 3.0, recentRef * .038)
        val candidate = age >= 2 && rms >= threshold && crossings in 2..92 &&
            maxAbs < rms * 8 && (recentRef < 145 || !matchesEcho())
        if (!candidate) floor += .075 * (minOf(rms, floor * 2.0, 600.0) - floor)
        val voiced = candidate && hasPitch()
        if (voiced) voicedFrames++
        evidence = ((evidence shl 1) or if (candidate) 1 else 0) and 63
        periodic = ((periodic shl 1) or if (voiced) 1 else 0) and 63
        longest = max(longest, Integer.bitCount(evidence))
        return candidate && Integer.bitCount(evidence) >= 4 && Integer.bitCount(periodic) >= 3
    }

    private fun hasPitch(): Boolean {
        for (lag in 38..214 step 2) {
            var sum = 0.0
            var a = 0.0
            var b = 0.0
            for (i in 320 until 640 step 2) {
                val x = clean[i].toDouble()
                val y = clean[i - lag].toDouble()
                sum += x * y
                a += x * x
                b += y * y
            }
            if (sum > 0 && sum * sum > .29 * a * b) return true
        }
        return false
    }

    // Check up to 200 ms of acoustic delay, downsampling the dot products.
    private fun matchesEcho(): Boolean {
        var energy = 0.0
        for (i in 0 until 320 step 4) {
            val x = clean[320 + i].toDouble()
            energy += x * x
        }
        for (offset in 0..3200 step 2) {
            var sum = 0.0
            var other = 0.0
            for (i in 0 until 320 step 4) {
                val y = ref[offset + i].toDouble()
                other += y * y
                sum += clean[320 + i] * y
            }
            if (other > 80.0 * 100 * 100 && sum * sum > .40 * energy * other) return true
        }
        return false
    }
}
