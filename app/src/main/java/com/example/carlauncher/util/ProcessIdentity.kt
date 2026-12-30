package com.example.carlauncher.util

object ProcessIdentity {
    val guard: Boolean by lazy {
        val name = if (android.os.Build.VERSION.SDK_INT >= 28) android.app.Application.getProcessName()
        else runCatching { java.io.File("/proc/self/cmdline").readText().substringBefore('\u0000') }.getOrDefault("")
        name.endsWith(":guard")
    }
}
