package com.example.carwallpaper

import java.io.File
import java.security.MessageDigest

/** Old seed files share the cloud directory with user downloads. Name alone is insufficient. */
internal object LegacySamples {
    private val known = mapOf(
        "deep_space" to "a6a05728ad2058a428d81f1ba1a4f24c46334f4896f119824c23cd6afb2cf627",
        "earth_parallax" to "691443cef170f8e3297232118fae7313df38ec3e01e5b6da25edac256b1dde4d",
        "fantastic_car" to "5cee2a74848662b13a1871220970054d7d14a64af7e83c18ccbd1ff75748f8e4",
        "neon_sunset" to "582f79143ab580765d4a1ccefaad83fb6517b2bd8aaf1ace1ca8f07f2a3399e9",
    )
    val ids get() = known.keys

    fun matches(file: File): Boolean {
        if (!file.name.startsWith("cloud_") || !file.name.endsWith(".mpkg")) return false
        val expected = known[file.name.removePrefix("cloud_").removeSuffix(".mpkg")] ?: return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == expected
    }
}
