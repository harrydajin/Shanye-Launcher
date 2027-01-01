package com.example.carlauncher.music

import android.content.Context
import com.example.carlauncher.net.AppEndpoints

/** Local consent only. Neither login nor a change of server grants network access. */
internal object LyricAccess {
    private fun prefs(c: Context) = c.getSharedPreferences("lyrics_privacy", Context.MODE_PRIVATE)
    fun enabled(c: Context? = AppEndpoints.appContext()) = c != null && prefs(c).getBoolean("lookup", false)
    fun set(c: Context, allowed: Boolean) {
        prefs(c).edit().putBoolean("lookup", allowed).apply()
        if (allowed) {
            KugouLink.reset()
            NetLyric.resetMisses()
            com.example.carlauncher.data.MediaRepo.retryLyric(c.applicationContext)
        }
    }
}
