package com.unisound.jni;

/**
 * 云知声 AEC 库（libaec.so）的 JNI 包装。
 *
 * 类名、包名、字段名（a 用来存 native 句柄）和方法签名必须与 libaec.so 的导出符号
 * （Java_com_unisound_jni_AEC_*）及原同行者里的定义保持一致，不能混淆、不能改名，
 * 所以单独放在同包名下；不要改成 Kotlin 或挪包名，否则 native 层找不到实现。
 */
public class AEC {

    int a;

    static {
        System.loadLibrary("aec");
    }

    public AEC(int sampleRate, int channel) {
        this.a = init(sampleRate, channel);
    }

    private native int init(int sampleRate, int channel);

    public native byte[] getlast();

    public native byte[] process(byte[] stereoPcm, byte[] out);

    public native int process2(byte[] in, int inLen, byte[] out, int outLen, byte[] extra);

    public native void release();

    public native void reset(float first, float second);

    public native int setOptionInt(int option, int value);

    public byte[] write(byte[] stereoPcm, byte[] out) {
        return process(stereoPcm, out);
    }
}