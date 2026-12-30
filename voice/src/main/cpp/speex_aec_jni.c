#include <jni.h>
#include <stdlib.h>
#include <string.h>

#include "speex/speex_echo.h"
#include "speex/speex_preprocess.h"

/*
 * SpeexDSP 的 AEC 封装（胶水层，不含算法）。
 *
 * 用它的原因：mdf.c 是 xiph.org 维护了十几年的多延迟频域自适应滤波，
 * 天然支持 100~500ms 的长回声尾（音乐从喇叭绕回麦克风正好是这一段），
 * 带双讲检测和残余回声抑制。手写 NLMS 在这台机器上卡在 1~2dB，就是尾长和收敛的问题。
 *
 * 线程模型：一个 handle 只在一个线程里用（语音的收音线程），不做加锁。
 */

typedef struct {
    SpeexEchoState *echo;
    SpeexPreprocessState *pre;
    int frameSize;
} AecCtx;

JNIEXPORT jlong JNICALL
Java_com_shanoye_voice_aec_SpeexAec_nativeCreate(JNIEnv *env, jclass clazz,
                                                 jint frameSize, jint filterLen,
                                                 jint sampleRate) {
    if (frameSize <= 0 || filterLen <= frameSize) return 0;
    SpeexEchoState *echo = speex_echo_state_init((int) frameSize, (int) filterLen);
    if (echo == NULL) return 0;
    int sr = (int) sampleRate;
    speex_echo_ctl(echo, SPEEX_ECHO_SET_SAMPLING_RATE, &sr);

    AecCtx *ctx = (AecCtx *) calloc(1, sizeof(AecCtx));
    if (ctx == NULL) {
        speex_echo_state_destroy(echo);
        return 0;
    }
    ctx->echo = echo;
    ctx->frameSize = (int) frameSize;
    ctx->pre = speex_preprocess_state_init((int) frameSize, sr);
    if (ctx->pre != NULL) {
        // 让预处理器知道回声道，启用残余回声抑制（RES）
        speex_preprocess_ctl(ctx->pre, SPEEX_PREPROCESS_SET_ECHO_STATE, echo);
        int on = 1;
        speex_preprocess_ctl(ctx->pre, SPEEX_PREPROCESS_SET_ECHO_SUPPRESS, &on);
        int off = 0;
        // 降噪先关掉：它会伤到唤醒词的辅音，等 AEC 稳了再单独评估
        speex_preprocess_ctl(ctx->pre, SPEEX_PREPROCESS_SET_DENOISE, &off);
        speex_preprocess_ctl(ctx->pre, SPEEX_PREPROCESS_SET_AGC, &off);
    }
    return (jlong) (intptr_t) ctx;
}

JNIEXPORT jint JNICALL
Java_com_shanoye_voice_aec_SpeexAec_nativeProcess(JNIEnv *env, jclass clazz, jlong handle,
                                                  jshortArray nearArr, jshortArray farArr,
                                                  jshortArray outArr) {
    AecCtx *ctx = (AecCtx *) (intptr_t) handle;
    if (ctx == NULL) return -1;
    jsize n = (*env)->GetArrayLength(env, nearArr);
    if (n != ctx->frameSize) return -2;
    if ((*env)->GetArrayLength(env, farArr) != n) return -3;
    if ((*env)->GetArrayLength(env, outArr) != n) return -4;

    jshort *nearBuf = (*env)->GetShortArrayElements(env, nearArr, NULL);
    jshort *farBuf = (*env)->GetShortArrayElements(env, farArr, NULL);
    jshort *outBuf = (*env)->GetShortArrayElements(env, outArr, NULL);

    speex_echo_cancellation(ctx->echo, nearBuf, farBuf, outBuf);
    if (ctx->pre != NULL) {
        speex_preprocess_run(ctx->pre, outBuf);
    }

    (*env)->ReleaseShortArrayElements(env, nearArr, nearBuf, JNI_ABORT);
    (*env)->ReleaseShortArrayElements(env, farArr, farBuf, JNI_ABORT);
    (*env)->ReleaseShortArrayElements(env, outArr, outBuf, 0);
    return 0;
}

JNIEXPORT void JNICALL
Java_com_shanoye_voice_aec_SpeexAec_nativeReset(JNIEnv *env, jclass clazz, jlong handle) {
    AecCtx *ctx = (AecCtx *) (intptr_t) handle;
    if (ctx == NULL || ctx->echo == NULL) return;
    speex_echo_state_reset(ctx->echo);
}

JNIEXPORT void JNICALL
Java_com_shanoye_voice_aec_SpeexAec_nativeDestroy(JNIEnv *env, jclass clazz, jlong handle) {
    AecCtx *ctx = (AecCtx *) (intptr_t) handle;
    if (ctx == NULL) return;
    if (ctx->pre != NULL) speex_preprocess_state_destroy(ctx->pre);
    if (ctx->echo != NULL) speex_echo_state_destroy(ctx->echo);
    free(ctx);
}
