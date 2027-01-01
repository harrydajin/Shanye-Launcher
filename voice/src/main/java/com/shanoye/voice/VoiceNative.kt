package com.shanoye.voice

import android.content.Context
import com.example.carshared.LocalExtensions

/** The app uses extracted JNI libraries. Check the directory selected by Android for
 * this process. A 64-bit process cannot load libraries from the device's 32-bit ABI. */
internal object VoiceNative {
    @Volatile var unisound = false
        private set

    fun detect(ctx: Context) {
        unisound = LocalExtensions.library(ctx, LocalExtensions.Module.VOICE) != null
    }

    @Synchronized fun open(ctx: Context): com.unisound.jni.AEC? {
        val file = LocalExtensions.library(ctx, LocalExtensions.Module.VOICE) ?: return null
        return runCatching {
            System.load(file.absolutePath)
            com.unisound.jni.AEC(16000, 1).also { aec ->
                try {
                    aec.setOptionInt(0, 600)
                    aec.setOptionInt(2, 1)
                    aec.setOptionInt(3, 1)
                    aec.reset(0f, 0f)
                } catch (failure: Throwable) {
                    runCatching { aec.release() }
                    throw failure
                }
            }
        }.getOrNull()
    }
}
