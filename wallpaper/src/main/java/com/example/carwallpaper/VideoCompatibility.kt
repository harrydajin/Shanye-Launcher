package com.example.carwallpaper

import com.shanye.scene.SceneArchive

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat as Format
import android.media.MediaMuxer
import android.opengl.EGL14 as EGL
import android.opengl.EGLExt
import android.opengl.GLES20 as GL
import android.opengl.GLES11Ext
import android.os.SystemClock
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.max

/** One-time transcode only for video the local hardware decoder cannot handle. */
internal object VideoCompatibility {
    fun proxy(file: File) = File(file.parentFile, "." + file.name + ".playback.mp4")

    @Synchronized
    fun prepare(source: File, destination: File, packageVideo: Boolean, progress: (Int) -> Unit = {}) {
        val range = if (packageVideo) SceneArchive(source).use { it.video() ?: return } else null
        val input = MediaExtractor()
        val result = proxy(destination)
        var temp: File? = null
        try {
            if (range == null) input.setDataSource(source.path)
            else source.inputStream().use { input.setDataSource(it.fd,range.offset,range.length.toLong()) }
            val tracks = 0 until input.trackCount
            val index = tracks.firstOrNull { input.getTrackFormat(it).getString(Format.KEY_MIME)?.startsWith("video/") == true }
                ?: error("没有视频轨道")
            val format = input.getTrackFormat(index)
            val w = format.getInteger(Format.KEY_WIDTH)
            val h = format.getInteger(Format.KEY_HEIGHT)
            val mime = requireNotNull(format.getString(Format.KEY_MIME))
            val decoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter {
                !it.isEncoder && mime in it.supportedTypes
            }
            // API 26–28 has size capabilities but no reliable hardware/software classification.
            // Let the system play supported formats, without trying a costly software transcode.
            if (android.os.Build.VERSION.SDK_INT < 29) {
                require(decoders.any { runCatching {
                    it.getCapabilitiesForType(mime).videoCapabilities?.isSizeSupported(w,h) == true
                }.getOrDefault(false) }) { "本机不能直接播放此视频，请先转为 720p H.264。自动转码需 Android 10" }
                result.delete()
                return
            }
            if (max(w,h) <= 1920 || decoders.any { it.isHardwareAccelerated && runCatching {
                    it.getCapabilitiesForType(mime).videoCapabilities?.isSizeSupported(w,h) == true
                }.getOrDefault(false) }) {
                result.delete()
                return
            }
            val software = decoders.firstOrNull { it.isSoftwareOnly }
                ?: error("本机不支持此视频尺寸，请使用 1080p 或更低分辨率")
            val duration = runCatching { format.getLong(Format.KEY_DURATION) }.getOrDefault(0L)
            require(w in 1..4096 && h in 1..4096 && w.toLong()*h <= 4096L*2304 && duration in 1L..300000000L) {
                "请先将超大视频转为 1080p 或更小的 H.264 视频"
            }
            require(destination.parentFile!!.usableSpace > duration / 2L + 32L*1024*1024) { "剩余空间不足，无法适配视频" }
            temp = File.createTempFile(".adapt_",".mp4",destination.parentFile)
            val ratio = minOf(1280f / max(w,h),720f / minOf(w,h))
            val outW = ((w*ratio).toInt()/16*16).coerceAtLeast(16)
            val outH = ((h*ratio).toInt()/16*16).coerceAtLeast(16)
            val fps = runCatching { format.getInteger(Format.KEY_FRAME_RATE) }.getOrDefault(30).coerceIn(10,30)
            val target = Format.createVideoFormat("video/avc",outW,outH).apply {
                setInteger(Format.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(Format.KEY_BIT_RATE,3_000_000)
                setInteger(Format.KEY_FRAME_RATE,fps)
                setInteger(Format.KEY_I_FRAME_INTERVAL,2)
            }
            val audio = tracks.firstOrNull { input.getTrackFormat(it).getString(Format.KEY_MIME)=="audio/mp4a-latm" }
            progress(0)
            transcode(input,index,format,software.name,target,temp,duration,audio,progress)
            check(temp.length() > 1024 && temp.renameTo(result)) { "无法保存视频播放副本" }
            progress(100)
        } finally {
            temp?.delete()
            input.release()
        }
    }

    private fun transcode(src: MediaExtractor, index: Int, format: Format, decoder: String, target: Format,
                          file: File, duration: Long, audio: Int?, progress:(Int)->Unit) {
        val mux = MediaMuxer(file.path,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var sourceCodec: MediaCodec? = null
        var outputCodec: MediaCodec? = null
        val bridge = FrameBridge()
        try {
            val orientation = runCatching { format.getInteger(Format.KEY_ROTATION) }.getOrDefault(0)
            if (orientation in listOf(90,180,270)) mux.setOrientationHint(orientation)
            format.setInteger(Format.KEY_ROTATION,0)
            val audioTrack = if (audio != null) mux.addTrack(src.getTrackFormat(audio)) else -1
            val enc = MediaCodec.createEncoderByType("video/avc").also { outputCodec = it }
            enc.configure(target,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
            bridge.init(enc.createInputSurface(),target.getInteger(Format.KEY_WIDTH),target.getInteger(Format.KEY_HEIGHT))
            enc.start()
            val dec = MediaCodec.createByCodecName(decoder).also { sourceCodec = it }
            dec.configure(format,bridge.surface,null,0)
            dec.start()
            src.selectTrack(index)
            val output = MediaCodec.BufferInfo()
            val frame = MediaCodec.BufferInfo()
            var inputDone = false
            var decoded = false
            var videoTrack = -1
            var written = 0
            var lastProgress = 0
            var lastFrame = -1000000L
            var lastWork = SystemClock.elapsedRealtime()
            val minInterval = 1000000L / target.getInteger(Format.KEY_FRAME_RATE)
            while (true) {
                check(!Thread.currentThread().isInterrupted && SystemClock.elapsedRealtime()-lastWork < 20000) { "视频转码超时" }
                if (!inputDone) {
                    val idx = dec.dequeueInputBuffer(3000)
                    if (idx >= 0) {
                        val n = src.readSampleData(requireNotNull(dec.getInputBuffer(idx)),0)
                        if (n < 0) {
                            dec.queueInputBuffer(idx,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            dec.queueInputBuffer(idx,0,n,src.sampleTime,0)
                            src.advance()
                        }
                    }
                }
                if (!decoded) {
                    val idx = dec.dequeueOutputBuffer(frame,5000)
                    if (idx >= 0) {
                        val render = frame.size > 0 && frame.presentationTimeUs - lastFrame >= minInterval - 1000
                        dec.releaseOutputBuffer(idx,render)
                        if (render) {
                            lastFrame = frame.presentationTimeUs
                            bridge.draw(lastFrame)
                            lastWork = SystemClock.elapsedRealtime()
                            val pct = (lastFrame*100/duration).toInt().coerceIn(0,99)
                            if (pct > lastProgress) { lastProgress = pct; progress(pct) }
                        }
                        if (frame.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            decoded = true
                            enc.signalEndOfInputStream()
                        }
                    }
                }
                var finished = false
                while (true) {
                    val n = enc.dequeueOutputBuffer(output,if (decoded) 5000 else 0)
                    if (n == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        videoTrack = mux.addTrack(enc.outputFormat)
                        mux.start()
                    } else if (n >= 0) {
                        if (output.size > 0 && output.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            mux.writeSampleData(videoTrack,requireNotNull(enc.getOutputBuffer(n)),output)
                            written++
                        }
                        enc.releaseOutputBuffer(n,false)
                        if (output.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            finished = true
                            break
                        }
                    } else break
                }
                if (finished) break
            }
            check(written > 0) { "未能解码视频帧" }
            if (audio != null) {
                src.unselectTrack(index)
                src.selectTrack(audio)
                src.seekTo(0,MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                val buffer = ByteBuffer.allocateDirect(512*1024)
                while (src.sampleTrackIndex == audio) {
                    buffer.clear()
                    val size = src.readSampleData(buffer,0)
                    if (size < 0) break
                    output.set(0,size,src.sampleTime,MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    mux.writeSampleData(audioTrack,buffer,output)
                    if (!src.advance()) break
                }
            }
            mux.stop()
        } finally {
            runCatching { sourceCodec?.release() }
            runCatching { outputCodec?.release() }
            runCatching { bridge.release() }
            runCatching { mux.release() }
        }
    }

    /** Short-lived, isolated EGL context. Caller is a background import thread. */
    private class FrameBridge {
        private var display = EGL.EGL_NO_DISPLAY
        private var context = EGL.EGL_NO_CONTEXT
        private var window = EGL.EGL_NO_SURFACE
        private var target: Surface? = null
        private var image: SurfaceTexture? = null
        var surface: Surface? = null
        private var program = 0
        private var uv = 0
        private var points = 0
        private val matrix = FloatArray(16)
        private val pending = Semaphore(0)
        private val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
            .apply { put(floatArrayOf(-1f,-1f,1f,-1f,-1f,1f,1f,1f)); rewind() }

        fun init(output: Surface, width: Int, height: Int) {
            target = output
            display = EGL.eglGetDisplay(EGL.EGL_DEFAULT_DISPLAY)
            check(EGL.eglInitialize(display,null,0,null,0))
            val attrs = intArrayOf(EGL.EGL_RENDERABLE_TYPE,EGL.EGL_OPENGL_ES2_BIT,
                EGL.EGL_SURFACE_TYPE,EGL.EGL_WINDOW_BIT,EGL.EGL_RED_SIZE,8,EGL.EGL_GREEN_SIZE,8,
                EGL.EGL_BLUE_SIZE,8,0x3142,1,EGL.EGL_NONE)
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            check(EGL.eglChooseConfig(display,attrs,0,configs,0,1,IntArray(1),0) && configs[0]!=null)
            context = EGL.eglCreateContext(display,configs[0],EGL.EGL_NO_CONTEXT,intArrayOf(EGL.EGL_CONTEXT_CLIENT_VERSION,2,EGL.EGL_NONE),0)
            window = EGL.eglCreateWindowSurface(display,configs[0],output,intArrayOf(EGL.EGL_NONE),0)
            check(EGL.eglMakeCurrent(display,window,window,context))
            program = GL.glCreateProgram()
            fun attach(kind: Int, text: String) {
                val s = GL.glCreateShader(kind)
                GL.glShaderSource(s,text)
                GL.glCompileShader(s)
                GL.glAttachShader(program,s)
                GL.glDeleteShader(s)
            }
            attach(GL.GL_VERTEX_SHADER,"""
                attribute vec2 pos;
                uniform mat4 transform;
                varying vec2 tex;
                void main() {
                    gl_Position=vec4(pos,0.0,1.0);
                    tex=(transform * vec4(pos*0.5+0.5,0.0,1.0)).xy;
                }
            """)
            attach(GL.GL_FRAGMENT_SHADER,"""#extension GL_OES_EGL_image_external : require
                precision mediump float;
                uniform samplerExternalOES source;
                varying vec2 tex;
                void main() { gl_FragColor=texture2D(source,tex); }
            """)
            GL.glLinkProgram(program)
            val tmp = IntArray(1)
            GL.glGetProgramiv(program,GL.GL_LINK_STATUS,tmp,0)
            check(tmp[0] == 1)
            GL.glUseProgram(program)
            uv = GL.glGetUniformLocation(program,"transform")
            points = GL.glGetAttribLocation(program,"pos")
            GL.glViewport(0,0,width,height)
            GL.glEnableVertexAttribArray(points)
            GL.glVertexAttribPointer(points,2,GL.GL_FLOAT,false,0,quad)
            GL.glGenTextures(1,tmp,0)
            val oes = GLES11Ext.GL_TEXTURE_EXTERNAL_OES
            GL.glBindTexture(oes,tmp[0])
            GL.glTexParameteri(oes,GL.GL_TEXTURE_MIN_FILTER,GL.GL_LINEAR)
            GL.glTexParameteri(oes,GL.GL_TEXTURE_MAG_FILTER,GL.GL_LINEAR)
            image = SurfaceTexture(tmp[0]).apply { setOnFrameAvailableListener { pending.release() } }
            surface = Surface(image)
        }
        fun draw(time: Long) {
            check(pending.tryAcquire(3,TimeUnit.SECONDS)) { "等待视频帧超时" }
            val input = requireNotNull(image)
            input.updateTexImage()
            input.getTransformMatrix(matrix)
            GL.glUniformMatrix4fv(uv,1,false,matrix,0)
            GL.glDrawArrays(GL.GL_TRIANGLE_STRIP,0,4)
            EGLExt.eglPresentationTimeANDROID(display,window,time*1000L)
            check(EGL.eglSwapBuffers(display,window))
        }
        fun release() {
            surface?.release()
            image?.release()
            if (display != EGL.EGL_NO_DISPLAY) {
                EGL.eglMakeCurrent(display,EGL.EGL_NO_SURFACE,EGL.EGL_NO_SURFACE,EGL.EGL_NO_CONTEXT)
                if (window != EGL.EGL_NO_SURFACE) EGL.eglDestroySurface(display,window)
                if (context != EGL.EGL_NO_CONTEXT) EGL.eglDestroyContext(display,context)
                EGL.eglReleaseThread()
                EGL.eglTerminate(display)
            }
            target?.release()
        }
    }
}
