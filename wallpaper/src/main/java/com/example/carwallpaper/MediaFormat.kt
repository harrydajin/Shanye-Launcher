package com.example.carwallpaper

/** Supported local formats, shared by import, cloud catalogue, and playlist migration. */
internal object MediaFormat {
    private val pictures = setOf("jpg", "jpeg", "png", "webp")
    fun isPhoto(path: String?) = VideoWallpaper.fileExtension(path) in pictures
    fun isStandardMedia(path: String?) = isPhoto(path) || VideoWallpaper.hasVideoExtension(path)
}
