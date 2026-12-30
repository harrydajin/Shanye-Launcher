package com.example.carwallpaper

import org.junit.Test
import org.junit.Assert.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.nio.ByteOrder
import java.nio.ByteBuffer

class SceneRendererTest {
    @get:Rule val folder = TemporaryFolder()

    private fun archive(entries: Map<String,String>): java.io.File {
        val data = ByteBuffer.allocate(16384).order(ByteOrder.LITTLE_ENDIAN)
        data.putInt(8).put("PKGM0019".toByteArray()).putInt(entries.size)
        var offset = 0
        for ((path, content) in entries) {
            val name = path.toByteArray()
            val size = content.toByteArray().size
            data.putInt(name.size).put(name).putInt(offset).putInt(size)
            offset += size
        }
        entries.values.forEach { data.put(it.toByteArray()) }
        return folder.newFile().apply { writeBytes(data.array().copyOf(data.position())) }
    }

    @Test fun overlappingMatchesAndBounds() {
        val data = byteArrayOf(0x22,65,66,2,0,0x10,67)
        assertEquals("ABABABABC", SceneTexture.expand(data,0,data.size,9).decodeToString())
        for (n in 0 until data.size) {
            assertTrue(runCatching { SceneTexture.expand(data,0,n,9) }.isFailure)
        }
        data[3] = 0
        assertTrue(runCatching { SceneTexture.expand(data,0,data.size,9) }.isFailure)
    }

    @Test fun largeRunAcrossWindow() {
        val size = 256*256*4
        val packed = java.io.ByteArrayOutputStream()
        packed.write(0x4f)
        packed.write(byteArrayOf(42,83,1,-1))
        packed.write(byteArrayOf(4,0))
        var n = size-4-19
        while (n >= 255) { packed.write(255); n -= 255 }
        packed.write(n)
        val src = packed.toByteArray()
        val small = SceneTexture.reduced(src,0,src.size,256,256,4,true)
        val full = SceneTexture.expand(src,0,src.size,size)
        assertEquals(64*64*4,small.size)
        assertArrayEquals(full.copyOf(small.size),small)
        assertTrue(runCatching { SceneTexture.reduced(src,0,src.size-1,256,256,4,true) }.isFailure)
    }

    @Test fun decimatesTransparentImagesWithoutLosingThinLines() {
        val rgba = ByteArray(5*5*4)
        rgba[11] = (-1).toByte()
        rgba[99] = 100
        val out = SceneTexture.reduced(rgba,0,rgba.size,5,5,2,false)
        assertEquals(36,out.size)
        assertEquals(255,out[7].toInt() and 255)
        assertEquals(100,out.last().toInt())
    }

    @Test fun usesVideoSliceAndRelativePreview() {
        val file = archive(linkedMapOf("preview.gif" to "GIF", "main.mp4" to "video"))
        SceneArchive(file).use { pack ->
            val entry = requireNotNull(pack.video())
            assertEquals(file.length()-5,entry.offset)
            assertEquals(5,entry.length)
            assertNull(pack.bytes("main.mp4",4))
            assertNull(pack.bytes("../main.mp4",32))
        }
        assertEquals("GIF", SceneArchive.preview(file)?.decodeToString())
    }

    @Test fun respectsParentVisibilityAndTimeSlots() {
        val src = """{"general":{"orthogonalprojection":{"width":800,"height":480}},
            "objects":[{"id":1,"visible":false},{"id":2,"parent":1,"image":"m.json"},
            {"id":3,"image":"m.json","effects":[{"file":"effects/blend/effect.json",
            "passes":[{"textures":[null,"day","night"],"constantshadervalues":{
            "multiply":{"script":"const START_HOUR=6;const END_HOUR=18;"}}}]}]}]}"""
        val file = archive(mapOf("scene.json" to src,"m.json" to """{"material":"x.json"}""",
            "x.json" to """{"passes":[{"textures":["night"]}]}""",
            "materials/day.tex" to "1","materials/night.tex" to "2"))
        val plan = SceneArchive(file).use { SceneGraph.read(it) }
        assertEquals(800f,plan.width,0f)
        assertEquals(listOf(1,0),plan.layers.single().slots.map { it.index })
        assertEquals(listOf(6f,18f),plan.layers.single().slots.map { it.time })
        assertEquals(400f,plan.layers.single().x,0f)
    }

    @Test fun rejectsUnrenderablePackages() {
        val file = archive(mapOf("scene.json" to """{"objects":[]}""","extra.mp4" to "bonus"))
        SceneArchive(file).use { pack ->
            assertNull(pack.video())
            assertTrue(runCatching { SceneGraph.read(pack) }.isFailure)
        }
        for (size in 0..100) {
            assertTrue(runCatching { SceneTexture.decode(ByteArray(size)) }.isFailure)
        }
    }
}
