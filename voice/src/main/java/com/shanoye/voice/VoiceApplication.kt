package com.shanoye.voice

import android.app.Application

// Service startup may precede the first visit to the settings screen.
class VoiceApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        ModelDownloader.installBundled(this)
    }
}
