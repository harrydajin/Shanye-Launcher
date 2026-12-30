// SpeexDSP AEC 的 JNI 封装（库本体为 xiph.org SpeexDSP 1.2.1，BSD-3）。
// 只做胶水：把一帧远场参考(far)喂给回声消除器，再把一帧近场麦克风(near)消完回声输出。
#include <jni.h>
#include <cstring>
#include <android/log.h>

extern "C" {
#include "speex/speex_echo.h"
#include "speex/speex_preprocess.h"
}

#define LOG_TAG "SpeexAec"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO,  LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

struct SpeexAecCtx {
    SpeexEchoState *echo;
    SpeexPreprocessState *pre;
    int frame;
    int sampleRate;
    int filterLen;
    long long frames;
};

extern "C" JNIEXPORT jlong JNICALL
Java_com_shanoye_voice_aec_SpeexAec_nativeCreate(JNIEnv *, jclass,
                                                 jint frame, jint filterLen, jint sampleRate) {
    if (frame <= 0 || filterLen < frame) return 0;

    SpeexEchoState *echo = speex_echo_state_init(frame, filterLen);
    if (!echo) {
        LOGE("speex_echo_state_init 失败 frame=%d filter=%d", frame, filterLen);
        return 0;
    }
    int sr = sampleRate;
    speex_echo_ctl(echo, SPEEX_ECHO_SET_SAMPLING_RATE, &sr);

    SpeexPreprocessState *pre = speex_preprocess_state_init(frame, sampleRate);
    if (pre) {
        int zero = 0, one = 1;
        speex_preprocess_ctl(pre, SPEEX_PREPROCESS_SET_ECHO_STATE, echo);   // 打开残余回声抑制
        speex_preprocess_ctl(pre, SPEEX_PREPROCESS_SET_DENOISE, &zero);     // 降噪交给系统/模型
        speex_preprocess_ctl(pre, SPEEX_PREPROCESS_SET_AGC, &zero);         // 别动音量
        speex_preprocess_ctl(pre, SPEEX_PREPROCESS_SET_VAD, &zero);
        speex_preprocess_ctl(pre, SPEEX_PREPROCESS_SET_DEREVERB, &zero);
        int suppress = -40;                                                 // dB，残余抑制强度
        speex_preprocess_ctl(pre, SPEEX_PREPROCESS_SET_ECHO_SUPPRESS, &suppress);
        int suppressA = -15;
        speex_preprocess_ctl(pre, SPEEX_PREPROCESS_SET_ECHO_SUPPRESS_ACTIVE, &suppressA);
        (void) one;
    }

    SpeexAecCtx *ctx = new SpeexAecCtx();
    ctx->echo = echo;
    ctx->pre = pre;
    ctx->frame = frame;
    ctx->sampleRate = sampleRate;
    ctx->filterLen = filterLen;
    ctx->frames = 0;
    LOGI("初始化 frame=%d filterLen=%d(%dms) sr=%d pre=%d",
         frame, filterLen, filterLen * 1000 / sampleRate, sampleRate, pre ? 1 : 0);
    return reinterpret_cast<jlong>(ctx);
}

extern "C" JNIEXPORT void JNICALL
Java_com_shanoye_voice_aec_SpeexAec_nativeDestroy(JNIEnv *, jclass, jlong h) {
    auto *ctx = reinterpret_cast<SpeexAecCtx *>(h);
    if (!ctx) return;
    if (ctx->pre) speex_preprocess_state_destroy(ctx->pre);
    if (ctx->echo) speex_echo_state_destroy(ctx->echo);
    LOGI("销毁，共处理 %lld 帧", ctx->frames);
    delete ctx;
}

extern "C" JNIEXPORT void JNICALL
Java_com_shanoye_voice_aec_SpeexAec_nativeReset(JNIEnv *, jclass, jlong h) {
    auto *ctx = reinterpret_cast<SpeexAecCtx *>(h);
    if (!ctx || !ctx->echo) return;
    speex_echo_state_reset(ctx->echo);
    ctx->frames = 0;
}

extern "C" JNIEXPORT void JNICALL
Java_com_shanoye_voice_aec_SpeexAec_nativePlayback(JNIEnv *env, jclass, jlong h, jshortArray farArr) {
    auto *ctx = reinterpret_cast<SpeexAecCtx *>(h);
    if (!ctx || !ctx->echo || !farArr) return;
    if (env->GetArrayLength(farArr) < ctx->frame) return;
    jshort *far = env->GetShortArrayElements(farArr, nullptr);
    if (!far) return;
    speex_echo_playback(ctx->echo, reinterpret_cast<const spx_int16_t *>(far));
    env->ReleaseShortArrayElements(farArr, far, JNI_ABORT);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_shanoye_voice_aec_SpeexAec_nativeProcess(JNIEnv *env, jclass, jlong h,
                                                  jshortArray nearArr, jshortArray farArr,
                                                  jshortArray outArr) {
    auto *ctx = reinterpret_cast<SpeexAecCtx *>(h);
    if (!ctx || !ctx->echo || !nearArr || !farArr || !outArr) return -1;
    if (env->GetArrayLength(nearArr) < ctx->frame || env->GetArrayLength(farArr) < ctx->frame ||
        env->GetArrayLength(outArr) < ctx->frame) {
        return -2;
    }
    jshort *near = env->GetShortArrayElements(nearArr, nullptr);
    jshort *far = env->GetShortArrayElements(farArr, nullptr);
    jshort *out = env->GetShortArrayElements(outArr, nullptr);
    if (!near || !far || !out) {
        if (near) env->ReleaseShortArrayElements(nearArr, near, JNI_ABORT);
        if (far) env->ReleaseShortArrayElements(farArr, far, JNI_ABORT);
        if (out) env->ReleaseShortArrayElements(outArr, out, JNI_ABORT);
        return -3;
    }
    // 同一个 frame 内同时给出近场(rec)与远场参考(play)，由 SpeexDSP 的 MDF 自适应抵消
    speex_echo_cancellation(ctx->echo,
                            reinterpret_cast<const spx_int16_t *>(near),
                            reinterpret_cast<const spx_int16_t *>(far),
                            reinterpret_cast<spx_int16_t *>(out));
    if (ctx->pre) {
        speex_preprocess_run(ctx->pre, reinterpret_cast<spx_int16_t *>(out));
    }
    env->ReleaseShortArrayElements(nearArr, near, JNI_ABORT);
    env->ReleaseShortArrayElements(farArr, far, JNI_ABORT);
    env->ReleaseShortArrayElements(outArr, out, 0);
    ctx->frames++;
    return 0;
}
