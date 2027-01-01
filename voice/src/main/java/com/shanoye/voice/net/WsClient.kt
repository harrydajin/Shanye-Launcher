package com.shanoye.voice.net

import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.SecureRandom
import java.util.Base64
import javax.net.ssl.SSLSocketFactory

/**
 * 极简 WebSocket 客户端（RFC 6455），只覆盖讯飞听写需要的场景。
 *
 * 为什么不用 OkHttp：这个工程是离线构建的，本机 gradle 缓存里没有 okhttp/okio，
 * 加依赖要联网拉包，等于给一个本来能编的工程引入构建风险。讯飞听写只是
 * "连上 → 发文本帧 → 收文本帧"，协议部分两百行能写完，不需要整个 HTTP 栈。
 *
 * 支持：文本帧收发、分片重组、ping/pong、服务端关闭帧。
 * 不支持：扩展协商、二进制应用数据（讯飞用不到）。
 */
class WsClient(
    private val url: String,
    private val onOpen: () -> Unit,
    private val onText: (String) -> Unit,
    private val onClosed: (String) -> Unit,
    private val socketFactory: SSLSocketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory,
    private val extraHeaders: Map<String, String> = emptyMap()
) {

    @Volatile
    private var sock: Socket? = null

    @Volatile
    private var out: OutputStream? = null

    @Volatile
    private var running = false

    private val rnd = SecureRandom()
    @Volatile private var aborted = false

    // 取消不等写锁，也不在主线程进行网络 I/O。
    fun abort() {
        aborted = true
        running = false
        val socket = sock ?: return
        Thread({ runCatching { socket.close() } }, "asr-disconnect").apply { isDaemon = true }.start()
    }

    fun connect() {
        val u = URI(url)
        val host = u.host
        require(u.scheme.equals("wss", true) && !host.isNullOrBlank() && u.rawUserInfo == null) { "语音识别需要 WSS 地址" }
        val port = if (u.port > 0) u.port else 443
        val path = (u.rawPath ?: "/") + (u.rawQuery?.let { "?$it" } ?: "")
        val plain = Socket()
        sock = plain
        check(!aborted) { "已取消" }
        plain.connect(InetSocketAddress(host, port), 2500)
        plain.soTimeout = 3000
        val conn = try {
            val ssl = socketFactory.createSocket(plain, host, port, true) as javax.net.ssl.SSLSocket
            ssl.sslParameters = ssl.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            ssl.startHandshake()
            ssl
        } catch (e: Exception) {
            runCatching { plain.close() }
            throw e
        }
        sock = conn
        out = conn.getOutputStream()

        val key = ByteArray(16).also { rnd.nextBytes(it) }
        val keyB64 = Base64.getEncoder().encodeToString(key)
        val req = buildString {
            append("GET $path HTTP/1.1\r\n")
            append("Host: ${u.rawAuthority}\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: $keyB64\r\n")
            append("Sec-WebSocket-Version: 13\r\n")
            extraHeaders.forEach { (name, value) ->
                if (name.matches(Regex("^[A-Za-z0-9-]{1,64}$")) && value.none { it == '\r' || it == '\n' }) {
                    append("$name: $value\r\n")
                }
            }
            append("\r\n")
        }
        out!!.write(req.toByteArray(Charsets.UTF_8))
        out!!.flush()

        val input: InputStream = BufferedInputStream(conn.getInputStream())
        val statusLine = readLine(input) ?: throw IllegalStateException("握手无响应")
        require(statusLine.split(" ").getOrNull(1) == "101") { "WebSocket 握手失败" }
        val headers = mutableMapOf<String, String>()
        for (i in 0..64) {
            val line = readLine(input) ?: error("握手响应不完整")
            if (line.isEmpty()) break
            require(i < 64) { "响应头过多" }
            headers[line.substringBefore(':').trim().lowercase()] = line.substringAfter(':').trim()
        }
        val expected = Base64.getEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-1")
            .digest((keyB64 + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII)))
        require(headers["upgrade"].equals("websocket", true) &&
            headers["connection"]?.split(',')?.any { it.trim().equals("upgrade", true) } == true &&
            headers["sec-websocket-accept"] == expected) { "WebSocket 响应无效" }
        check(!aborted) { "已取消" }
        conn.soTimeout = 20000
        running = true
        onOpen()
        Thread({ readLoop(input) }, "ws-read").apply { isDaemon = true }.start()
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) {
                if (sb.endsWith("\r")) sb.setLength(sb.length - 1)
                return sb.toString()
            }
            sb.append(b.toChar())
        }
    }

    private fun readLoop(input: InputStream) {
        val frag = StringBuilder()
        try {
            while (running) {
                val b0 = input.read()
                if (b0 < 0) break
                val fin = (b0 and 0x80) != 0
                val opcode = b0 and 0x0F
                val b1 = input.read()
                if (b1 < 0) break
                val masked = (b1 and 0x80) != 0
                var len = (b1 and 0x7F).toLong()
                if (len == 126L) {
                    len = ((input.read() shl 8) or input.read()).toLong()
                } else if (len == 127L) {
                    len = 0
                    repeat(8) { len = (len shl 8) or input.read().toLong() }
                }
                require(len in 0L..1_048_576L && frag.length + len <= 1_048_576L) { "语音响应过长" }
                val mask = ByteArray(4)
                if (masked) readFully(input, mask)
                val payload = ByteArray(len.toInt())
                readFully(input, payload)
                if (masked) {
                    for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                }
                when (opcode) {
                    0x1, 0x0 -> {
                        frag.append(String(payload, Charsets.UTF_8))
                        if (fin) {
                            val msg = frag.toString()
                            frag.setLength(0)
                            onText(msg)
                        }
                    }
                    0x8 -> {
                        val closeCode = if (payload.size >= 2) {
                            ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
                        } else 0
                        val reason = if (payload.size > 2) {
                            String(payload, 2, payload.size - 2, Charsets.UTF_8)
                        } else ""
                        val detail = "服务端关闭[$closeCode]${if (reason.isBlank()) "" else " $reason"}"
                        running = false
                        runCatching { out?.close() }
                        runCatching { sock?.close() }
                        sock = null
                        out = null
                        onClosed(detail)
                        return
                    }
                    0x9 -> sendFrame(0xA, payload)
                    else -> {}
                }
            }
            onClosed("连接结束")
        } catch (t: Throwable) {
            if (running) onClosed(t.message ?: "读取中断")
        }
    }

    private fun readFully(input: InputStream, buf: ByteArray) {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n <= 0) throw IllegalStateException("连接被关闭")
            off += n
        }
    }

    fun sendText(text: String) = sendFrame(0x1, text.toByteArray(Charsets.UTF_8))

    fun sendBinary(data: ByteArray, length: Int = data.size) = sendFrame(0x2, data, length)

    private fun sendFrame(opcode: Int, payload: ByteArray, length: Int = payload.size) {
        val o = out ?: return
        synchronized(this) {
            val mask = ByteArray(4).also { rnd.nextBytes(it) }
            o.write(clientFrame(opcode, payload, length, mask))
            o.flush()
        }
    }

    fun close(reason: String = "客户端关闭") {
        if (!running && sock == null) return
        running = false
        if (!aborted) runCatching { sendFrame(0x8, ByteArray(0)) }
        runCatching { out?.close() }
        runCatching { sock?.close() }
        sock = null
        out = null
        onClosed(reason)
    }
}

/** 一次写入帧头和实际音频，最后一帧不能带入缓冲区上一次的尾部。 */
internal fun clientFrame(opcode: Int, payload: ByteArray, length: Int, mask: ByteArray): ByteArray {
    require(mask.size == 4)
    require(length in 0..payload.size)
    val headerSize = when { length < 126 -> 2; length <= 0xffff -> 4; else -> 10 }
    val frame = ByteArray(headerSize + 4 + length)
    frame[0] = (0x80 or opcode).toByte()
    frame[1] = (0x80 or when (headerSize) { 2 -> length; 4 -> 126; else -> 127 }).toByte()
    for (i in 2 until headerSize) {
        frame[i] = (length.toLong() ushr ((headerSize - 1 - i) * 8)).toByte()
    }
    mask.copyInto(frame, headerSize)
    for (i in 0 until length) {
        frame[headerSize + 4 + i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
    }
    return frame
}
