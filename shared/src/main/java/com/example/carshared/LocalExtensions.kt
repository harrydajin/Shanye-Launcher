package com.example.carshared

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.os.Build
import android.os.Process
import java.io.File
import java.net.URI

/** Fixed, opt-in, same-signer resource packages installed by Android. No paths or code from user storage. */
object LocalExtensions {
    enum class Module(val id: String, val library: String? = null, val abi: String? = null) {
        CLOUD("com.shanoye.extension.cloud"),
        VOICE("com.shanoye.extension.voice", "libaec.so", "armeabi-v7a"),
        SCENE("com.shanoye.extension.scene", "libscenejni.so", "arm64-v8a")
    }

    private fun verified(ctx: Context, module: Module): ApplicationInfo? = runCatching {
        if (module == Module.SCENE && android.os.Build.VERSION.SDK_INT < 29) return null
        val pm = ctx.packageManager
        @Suppress("DEPRECATION")
        val info = pm.getApplicationInfo(module.id, PackageManager.GET_META_DATA)
        if (!info.enabled || info.packageName != module.id ||
            info.metaData?.getInt("com.shanoye.extension.API") != 1 ||
            info.flags and ApplicationInfo.FLAG_HAS_CODE != 0 ||
            pm.checkSignatures(ctx.packageName, module.id) != PackageManager.SIGNATURE_MATCH) return null
        info
    }.getOrNull()

    fun installed(ctx: Context, module: Module) = verified(ctx, module) != null

    // Some x86 devices advertise translated ARM ABIs. JNI audio and GL require native ARM.
    fun nativeArm(abi: String, abis: List<String>): Boolean =
        abis.firstOrNull() in setOf("arm64-v8a", "armeabi-v7a") &&
            (abi == "armeabi-v7a" || abi == "arm64-v8a") && abi in abis

    fun compatible(abi: String, process64: Boolean, abis: List<String>): Boolean =
        nativeArm(abi, abis) && when (abi) {
            "arm64-v8a" -> process64
            "armeabi-v7a" -> !process64
            else -> false
        }

    fun library(ctx: Context, module: Module): File? {
        val name = module.library ?: return null
        if (!compatible(module.abi ?: return null, Process.is64Bit(), Build.SUPPORTED_ABIS.toList())) return null
        val dir = verified(ctx, module)?.nativeLibraryDir ?: return null
        return File(dir, name).takeIf { it.isAbsolute && it.isFile && it.canRead() }
    }

    fun assets(ctx: Context, module: Module): AssetManager? = runCatching {
        ctx.packageManager.getResourcesForApplication(verified(ctx, module) ?: return null).assets
    }.getOrNull()

    fun endpoint(value: String): String? = runCatching {
        val s = value.trim().removeSuffix("/")
        val u = URI(s)
        if (s.length > 512 || u.scheme != "https" || u.host.isNullOrBlank() ||
            u.rawUserInfo != null || u.rawQuery != null || u.rawFragment != null ||
            !u.rawPath.isNullOrEmpty() || (u.port != -1 && u.port !in 1..65535)) return null
        s
    }.getOrNull()

    fun cloud(ctx: Context): String? = runCatching {
        val assets = assets(ctx, Module.CLOUD) ?: return null
        assets.open("shanye/service.txt").bufferedReader().use { endpoint(it.readText()) }
    }.getOrNull()
}
