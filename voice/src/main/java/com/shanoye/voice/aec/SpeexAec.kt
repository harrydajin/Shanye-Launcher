package com.shanoye.voice.aec

/**
 * SpeexDSP（xiph.org）声学回声消除器的 JNI 包装。
 *
 * 这不是自己写的算法：libspeexaec.so 里编的是 SpeexDSP 1.2.1 的 mdf.c
 * （多延迟频域自适应滤波）+ preprocess.c（残余回声抑制），BSD-3 许可，
 * 十几年的成熟实现，Skype / Asterisk / PulseAudio 都在用。
 *
 * 关键点：mdf 的滤波尾长可以给到 500ms，正好覆盖车机"喇叭出声 → 麦克风收音"
 * 这一整段延迟（实测 114ms，但会随播放缓冲浮动），单抽头 NLMS 覆盖不了。
 */
class SpeexAec private constructor() {

    companion object {
        init {
            System.loadLibrary("speexaec")
        }

        /**
         * @param frameSize  每块样本数，必须与调用方每次传入的长度一致（建议 320 = 20ms@16k）
         * @param filterLen  滤波尾长（样本数），8000 = 500ms
         * @param sampleRate 采样率
         * @return 句柄，0 表示失败
         */
        @JvmStatic
        external fun nativeCreate(frameSize: Int, filterLen: Int, sampleRate: Int): Long

        /** near=麦克风，far=参考（喇叭正在放的声音），out=消回声后的输出。返回 0 成功 */
        @JvmStatic
        external fun nativeProcess(handle: Long, near: ShortArray, far: ShortArray, out: ShortArray): Int

        @JvmStatic
        external fun nativeReset(handle: Long)

        @JvmStatic
        external fun nativeDestroy(handle: Long)
    }
}
