package com.example.carwallpaper

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WallpaperFilesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun onlyBrowseSupportedFilesAndVisibleFolders() {
        val root = temp.newFolder("drive")
        listOf("B.jpg", "A.MPKG", "x.MP4", ".hidden.jpg", "readme.txt", "other.apk", "w.weBp")
            .forEach { File(root, it).writeText("test") }
        listOf("folder", ".cache", "Android").forEach { File(root, it).mkdir() }
        assertEquals(listOf("folder", "A.MPKG", "B.jpg", "w.weBp", "x.MP4"),
            WallpaperFiles.children(root, root)?.map { it.name })
        assertFalse(WallpaperFiles.readable(root, File(root,"other.apk")))
        assertTrue(WallpaperFiles.readable(root, File(root,"A.MPKG")))
    }

    @Test fun removedDriveAndSiblingAreNotAccessible() {
        val root = temp.newFolder("USB")
        val other = temp.newFolder("USB-2")
        val image = File(other, "photo.jpg").apply { writeText("test") }
        assertNull(WallpaperFiles.children(root, other))
        assertFalse(WallpaperFiles.readable(root, image))
        assertNull(WallpaperFiles.children(root, File(root, "detached")))
        assertFalse(WallpaperFiles.readable(root, File(root, "removed.mp4")))
    }
}
