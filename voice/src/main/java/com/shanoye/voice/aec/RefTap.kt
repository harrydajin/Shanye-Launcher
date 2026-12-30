package com.shanoye.voice.aec

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 参考信号（far-end）来源：一个跑在 root 下的小进程抓到"系统正在播放的声音"。
 *
 * 为什么必须这么绕：要有真 AEC，就得知道"喇叭此刻在放什么"。这台车机的媒体音
 * 是 QQ 音乐在放，走的是系统混音输出，普通应用既拿不到它的 PCM（它不允许
 * AudioPlaybackCapture），也拿不到系统级 permission（CAPTURE_AUDIO_OUTPUT 是签名权限）。
 *
 * 唯一不刷机就能走通的路：用 root 的 app_process 以 uid=0 打开 REMOTE_SUBMIX 录音
 *（实测可行，AudioFlinger 会自动建一条 DUPLICATING 输出线程，把混音同时送喇叭和
 * 这个虚拟设备，所以音乐照常外放、不会哑掉），再把它写进本应用私有目录下的一个
 * FIFO，本应用当普通文件读。
 *
 * FIFO 放私有目录是为了绕开 SELinux/目录权限：root 写什么都行，应用只读自己的文件。
 * 每帧带 8 字节序号，方便发现丢帧/滞后。
 */
object RefTap {

    private const val TAG = "AecRef"

    /** 请桌面（已获 root 授权的进程）帮忙拉起抓流程序 */
    private const val ACTION_SPAWN = "com.shanoye.voice.AEC_TAP"

    const val SR = 16000
    const val FRAME = 320          // 20ms
    private const val HEADER = 8
    private const val PACKET = HEADER + FRAME * 2

    /** 帧头标记，读端靠它扫出帧边界（与 AecTap.java 里一致） */
    private const val MAGIC = 0x3CC3A55A.toInt()

    /** 环形缓冲容量：4 秒 */
    private const val RING = 200

    @Volatile
    private var started = false

    @Volatile
    private var alive = false

    /** 最近一次真的收到参考帧的时刻（看门狗用） */
    @Volatile
    private var lastDataAt = 0L

    /** 写端在帧头里塞的"这一帧实际播出时刻"（epoch ms 的低 32 位） */
    @Volatile
    var lastWallMs = 0L
        private set

    @Volatile
    private var lastWallAt = 0L

    /** 参考比当前时间滞后多少毫秒（含 FIFO 积压 + 播放缓冲），异常时返回 -1 */
    fun lagMs(): Long {
        if (lastWallAt == 0L) return -1
        val now = System.currentTimeMillis()
        val nowLow = now and 0xFFFFFFFFL
        var d = (nowLow - lastWallMs) and 0xFFFFFFFFL
        if (d > 0x7FFFFFFFL) d -= 0x100000000L
        // 加上读到这帧之后又过去的时间，得到"最新一帧"的真实滞后
        return d + (now - lastWallAt)
    }

    private var thread: Thread? = null

    // 参考帧环形缓冲，按"绝对帧号"索引（written = 累计写入帧数）。
    //
    // 这里原来用 ArrayDeque + "取最后 N 帧"。问题：处理线程每 80ms 取 4 帧，
    // 但它的节奏与写端 20ms/帧 不可能严丝合缝，稍有偏差就会漏掉或重复一两帧，
    // 拼出来的参考是断的。实测那份参考与原始音频相关只有 0.173（正确的应该是 1.0），
    // 任何自适应滤波器都学不到东西 —— 这才是 AEC 一直压不掉回声的真正原因。
    // 现在提供 takeSequential()，按游标顺序取，保证连续。
    private val ringBuf = arrayOfNulls<ShortArray>(RING)
    private var written = 0L
    private var readPtr = -1L
    private val lock = Any()

    /** 丢帧/落后统计，日志用 */
    @Volatile
    var dropped = 0
        private set

    /** 顺序读被迫跳帧的次数（落后超过缓冲一圈才会发生） */
    @Volatile
    var seqDrops = 0L
        private set

    fun isAlive(): Boolean = alive

    /** 启动抓取（可重复调用，只生效一次） */
    @Synchronized
    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        thread = Thread({ loop(app) }, "aec-ref").apply {
            isDaemon = true
            start()
        }
        // 看门狗：读线程偶尔会卡在阻塞 read 上再也醒不过来（实测参考一直是空、
        // 而写端在照常写）。这里盯着"多久没收到帧"，超时就请桌面强制重启抓流进程。
        Thread({
            val startedAt = System.currentTimeMillis()
            while (true) {
                runCatching { Thread.sleep(4000) }
                val last = if (lastDataAt > 0) lastDataAt else startedAt
                val idle = System.currentTimeMillis() - last
                if (idle > 15000) {
                    Log.w(TAG, "参考 ${idle}ms 没数据，强制重启抓流")
                    lastDataAt = System.currentTimeMillis()
                    spawn(app, force = true)
                }
            }
        }, "aec-ref-wd").apply {
            isDaemon = true
            start()
        }
    }

    private fun loop(ctx: Context) {
        val jar = File(ctx.filesDir, "aectap.jar")
        val fifo = File(ctx.filesDir, "aec_ref.fifo")
        val pid = File(ctx.filesDir, "aectap.pid")
        putJar(ctx, jar)
        if (!mkfifo(fifo)) {
            Log.w(TAG, "FIFO 建不起来，AEC 不启用")
            return
        }
        spawn(ctx)

        var attempt = 0
        while (true) {
            val raw = try {
                FileInputStream(fifo)
            } catch (e: Exception) {
                Log.w(TAG, "打不开 FIFO：${e.message}")
                null
            }
            if (raw != null) {
                val input = java.io.BufferedInputStream(raw, 8192)
                try {
                    alive = true
                    Log.i(TAG, "参考流已连通")
                    attempt = 0
                    // 对齐到帧边界：读端可能从任意字节接入，靠帧头标记扫出第一帧
                    if (!sync(input)) {
                        Log.w(TAG, "同步不到帧头")
                    } else {
                        // 再排空 64KB（FIFO 默认容量）：新接入时缓冲区里是最老的 2 秒，
                        // 不扔掉的话后面永远慢 2 秒，AEC 的参考就和人声对不上
                        drain(input)
                        val buf = ByteArray(PACKET)
                        var sinceLog = 0
                        while (true) {
                            if (readFully(input, buf, PACKET) == null) break
                            if (!isMagic(buf)) {
                                if (sinceLog % 40 == 0) {
                                    Log.w(TAG, "帧头不对（已收 $sinceLog 帧）：${buf[0]} ${buf[1]} ${buf[2]} ${buf[3]}")
                                }
                                // 写端重启过：重新找头，找不到就放弃这一轮
                                if (!sync(input)) break
                                continue
                            }
                            var seq = 0L
                            for (i in 4 until 8) {
                                seq = seq or ((buf[i].toLong() and 0xFF) shl (8 * (i - 4)))
                            }
                            // 写端在头里放了这一帧的"播出墙钟"（低 32 位），拿它算参考滞后
                            lastWallMs = seq
                            lastWallAt = System.currentTimeMillis()
                            val pcm = ShortArray(FRAME)
                            for (i in 0 until FRAME) {
                                pcm[i] = (((buf[HEADER + i * 2 + 1].toInt() shl 8) or
                                    (buf[HEADER + i * 2].toInt() and 0xFF))).toShort()
                            }
                            synchronized(lock) {
                                ringBuf[(written % RING).toInt()] = pcm
                                written++
                            }
                            lastDataAt = System.currentTimeMillis()
                            sinceLog++
                            // 只在开始时打两条：这里每秒 50 帧，逐帧打日志会把 logcat 刷爆
                            if (sinceLog == 250 || sinceLog == 2500) {
                                Log.i(TAG, "读循环 $sinceLog 帧，seq=$seq，环内 ${minOf(written, RING.toLong())} 帧，跳帧 $seqDrops")
                            }
                        }
                        Log.w(TAG, "读循环退出，本轮收到 $sinceLog 帧")
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "参考流断开：${e.message}")
                } finally {
                    runCatching { raw.close() }
                }
            }
            alive = false
            attempt++
            // 写端没了（tap 被杀/崩溃）：清空后重启，退避 1s
            synchronized(lock) {
                ringBuf.fill(null)
                written = 0
                readPtr = -1
            }
            runCatching { Thread.sleep(1000) }
            if (attempt % 5 == 0) {
                Log.i(TAG, "重启参考抓取，第 $attempt 次")
                spawn(ctx)
            }
        }
    }

    /** 拿最新的 [n] 个样本（不足则返回 null）；不带 n 时返回最新一块 */
    fun latest(n: Int): ShortArray? = latestDelayed(n, 0)

    /**
     * 取"窗口末尾往前推 [delayFrames] 帧"的那一段（诊断用，主路径不再使用）。
     */
    fun latestDelayed(n: Int, delayFrames: Int): ShortArray? {
        if (n <= 0) return null
        val frames = (n + FRAME - 1) / FRAME
        val d = delayFrames.coerceAtLeast(0)
        synchronized(lock) {
            if (written < frames + d) return null
            val end = written - d
            val start = end - frames
            val out = ShortArray(frames * FRAME)
            var o = 0
            for (af in start until end) {
                val f = ringBuf[(af % RING).toInt()] ?: return null
                System.arraycopy(f, 0, out, o, FRAME)
                o += FRAME
            }
            return if (o == n) out else out.copyOfRange(o - n, o)
        }
    }

    /**
     * 顺序取 [n] 个样本：从"上次取到的位置"接着往下取，保证参考是一路连续信号。
     *
     * AEC 要的是 far 与 mic 严格同速率、不断档的配对；只要中间漏一两帧，
     * 自适应滤波器就学不到传递函数（实测漏帧时相关从 1.0 掉到 0.17）。
     * 落后超过缓冲一圈（处理太慢）才丢帧跳到最新，并记进 [seqDrops]。
     */
    fun takeSequential(n: Int): ShortArray? {
        if (n <= 0) return null
        val frames = (n + FRAME - 1) / FRAME
        if (frames <= 0 || frames > RING / 2) return null
        synchronized(lock) {
            if (written < frames) return null
            if (readPtr < 0) readPtr = written - frames      // 从最新可用的一段开始
            if (readPtr < 0) readPtr = 0
            if (written - readPtr > RING - frames) {          // 落后超过一圈：只能跳
                seqDrops += (written - readPtr) - (RING - frames)
                readPtr = written - frames
            }
            if (readPtr + frames > written) return null       // 还没写到，等下一轮
            val out = ShortArray(frames * FRAME)
            for (k in 0 until frames) {
                val f = ringBuf[((readPtr + k) % RING).toInt()] ?: return null
                System.arraycopy(f, 0, out, k * FRAME, FRAME)
            }
            readPtr += frames
            return if (frames * FRAME == n) out else out.copyOfRange(0, n)
        }
    }

    /** 调试用：看一眼环形缓冲的读写位置 */
    fun debugState(): String {
        synchronized(lock) { return "written=$written read=$readPtr 空槽=${ringBuf.count { it == null }}/$RING" }
    }

    // ---------------- 进程管理 ----------------

    private fun putJar(ctx: Context, jar: File) {
        // 只有 2KB，每次覆盖写，省掉「怎么可靠拿到 assets 条目长度」这件事
        runCatching {
            ctx.assets.open("aectap.jar").use { input ->
                jar.outputStream().use { input.copyTo(it) }
            }
        }.onFailure { Log.w(TAG, "拷贝 aectap.jar 失败", it) }
    }

    private fun mkfifo(fifo: File): Boolean {
        if (fifo.exists()) return true
        return runCatching {
            val p = ProcessBuilder("/system/bin/mkfifo", fifo.absolutePath)
                .redirectErrorStream(true).start()
            p.waitFor()
            fifo.exists()
        }.getOrDefault(false)
    }

    private fun spawn(ctx: Context, force: Boolean = false) {
        // 自己 su 不行：这台机器的 /system/xbin/su 对普通应用会挂住等授权
        //（实测 10 秒超时，从不返回）。桌面进程早就被授权过 root，让它代劳。
        runCatching {
            ctx.sendBroadcast(
                android.content.Intent(ACTION_SPAWN)
                    .setPackage("com.example.carlauncher")
                    .putExtra("force", force)
            )
            Log.i(TAG, "已请桌面拉起参考抓取${if (force) "（强制）" else ""}")
        }.onFailure { Log.w(TAG, "请桌面拉起失败（桌面没装？AEC 将旁路）", it) }
    }

    private fun drain(input: java.io.InputStream) {
        // 只丢掉很少的积压就够：ring 本身是环形的，最新帧永远在尾部，
        // 多读几帧毫无收益；而按"100 帧"去读会在写端没灌满时卡死在 read 上
        //（实测死循环：drain 等数据 → idle 超时 → 杀进程重启 → drain 又等数据）。
        val pkt = ByteArray(PACKET)
        var n = 0
        while (n < 3) {
            if (readFully(input, pkt, PACKET) == null) break
            if (!isMagic(pkt)) break
            n++
            dropped++
        }
        Log.i(TAG, "排空积压 ${n} 帧")
    }

    /** 逐字节扫帧头，直到锁定一帧（返回 true 表示已停在下一帧的帧头之前） */
    private fun sync(input: java.io.InputStream): Boolean {
        var win = 0
        var b = input.read()
        var guard = 0
        while (b >= 0 && guard < 20000) {
            win = (win shl 8) or (b and 0xFF)
            if (win == MAGIC) {
                // 必须把这一帧剩下的部分整个读掉（4 字节 seq + 640 字节 payload），
                // 否则返回后是从 payload 中间接着读，后面每一包都差 8 字节、帧头永远对不上
                val skip = ByteArray(4 + FRAME * 2)
                return readFully(input, skip, skip.size) != null
            }
            b = input.read()
            guard++
        }
        return false
    }

    private fun isMagic(b: ByteArray): Boolean =
        b[0] == 0x3C.toByte() && b[1] == 0xC3.toByte() &&
            b[2] == 0xA5.toByte() && b[3] == 0x5A.toByte()

    private fun readFully(input: java.io.InputStream, buf: ByteArray, len: Int): Boolean? {
        var got = 0
        while (got < len) {
            val n = input.read(buf, got, len - got)
            if (n <= 0) return null
            got += n
        }
        return true
    }
}

/** 极简 su 调用：语音是独立 APK，不引桌面的工具类 */
object RootExec {

    private const val TAG = "AecRoot"

    @Volatile
    private var good: String? = null

    fun exec(script: String, timeoutSec: Long = 10): String? {
        val cands = if (good != null) listOf(good!!) else
            listOf("su", "/system/xbin/su", "/system/bin/su", "/sbin/su", "/debug_ramdisk/su")
        for (bin in cands) {
            val out = run(arrayOf(bin, "-c", script), timeoutSec)
            if (out == null) continue
            if (out.contains("invalid option") || out.contains("invalid uid")) continue
            good = bin
            return out
        }
        return null
    }

    private fun run(cmd: Array<String>, timeoutSec: Long): String? {
        var p: Process? = null
        return runCatching {
            p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
            val text = StringBuilder()
            val reader = Thread {
                runCatching {
                    p!!.inputStream.bufferedReader().forEachLine { line ->
                        if (text.length < 4096) text.append(line).append('\n')
                    }
                }
            }.apply { isDaemon = true; start() }
            val done = p!!.waitFor(timeoutSec, java.util.concurrent.TimeUnit.SECONDS)
            if (!done) {
                p!!.destroy()
                Log.w(TAG, "su 超时：${cmd.last().take(40)}")
                null
            } else {
                reader.join(500)
                text.toString()
            }
        }.getOrNull()
    }
}
