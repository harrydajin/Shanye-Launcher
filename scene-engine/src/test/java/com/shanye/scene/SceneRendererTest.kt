package com.shanye.scene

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

    private fun plan(objects: String, vararg entries: Pair<String,String>): SceneGraph.Plan {
        val file = archive(mapOf("scene.json" to """{"objects":[$objects]}""",
            "m.json" to """{"material":"x.json"}""",
            "x.json" to """{"passes":[{"textures":["base"]}]}""",
            "materials/base.tex" to "base", *entries))
        return SceneArchive(file).use(SceneGraph::read)
    }

    @Test fun separateMasksAndBranchesRetainDeclaredOrder() {
        val scene = plan("""{"image":"m.json","effects":[
            {"file":"effects/waterripple/effect.json","passes":[{"textures":[null,"masks/a"],"constantshadervalues":{"ripplestrength":0.02}}]},
            {"file":"effects/godrays/effect.json","passes":[{},{"constantshadervalues":{"center":"0.7 0.2","raylength":0.3}},{},{},{}]},
            {"file":"effects/waterripple/effect.json","passes":[{"textures":[null,"masks/b"],"constantshadervalues":{"ripplestrength":0.05}}]},
            {"file":"effects/blurprecise/effect.json","passes":[{},{"textures":[null,null,"masks/b"]}]}
        ]}""","materials/masks/a.tex" to "a","materials/masks/b.tex" to "b")
        val ops = scene.layers.single().effects
        assertEquals(listOf("RIPPLE","RAYS","RIPPLE","BLUR"),ops.map { it.kind.name })
        assertEquals(9,ops.sumOf { it.kind.cost })
        assertNotEquals(ops[0].mask,ops[2].mask)
        assertEquals(ops[2].mask,ops[3].mask)
        assertEquals(.02f,ops[0].a[0],.0001f)
        assertEquals(.05f,ops[2].a[0],.0001f)
        assertEquals(.7f,ops[1].b[0],.0001f)
        assertEquals(.3f,ops[1].a[1],.0001f)
    }

    @Test fun unknownOrMissingMaskNeverBecomesGlobalDistortion() {
        val scene = plan("""{"image":"m.json","effects":[
          {"file":"effects/malicious_water/effect.json","passes":[{}]},
          {"file":"effects/waterwaves/effect.json","passes":[{"textures":[null,"missing"]}]},
          {"file":"effects/blur/effect.json","visible":false,"passes":[{}]},
          {"file":"effects/pulse/effect.json","passes":[{"constantshadervalues":{"speed":"NaN","amount":"1e30"}}]}
        ]}""")
        assertEquals(2,scene.skippedEffects)
        val op = scene.layers.single().effects.single()
        assertEquals(SceneEffect.Kind.PULSE,op.kind)
        assertTrue(op.a.all { it.isFinite() })
        assertEquals(4f,op.a.first(),0f)
    }

    @Test fun affineParentsWithRotationAndNonUniformScale() {
        val scene = plan("""{"id":1,"origin":"100 50","angles":"0 0 1.5707963","scale":"2 3","alpha":0.5},
            {"id":2,"parent":1,"origin":"4 1","visible":{"user":"group","value":true}},
            {"image":"m.json","parent":2,"origin":"1 2","alpha":0.6},
            {"id":3,"parent":4,"image":"m.json"},{"id":4,"parent":3}""")
        val layer = scene.layers.single()
        assertEquals(91f,layer.x,.0001f)
        assertEquals(60f,layer.y,.0001f)
        assertEquals(-3f,layer.transform.b,.0001f)
        assertEquals(2f,layer.transform.c,.0001f)
        assertEquals(.3f,layer.alpha*layer.parentAlpha,.00001f)
        assertEquals(listOf("group"),layer.parentKeys)
    }

    @Test fun projectLayerMustFollowDrawableContent() {
        val post = """{"image":"models/util/projectlayer.json","effects":[
            {"file":"effects/reflection/effect.json","passes":[{}]}]}"""
        val scene = plan("""$post,{"image":"m.json"},$post""")
        assertEquals(2,scene.layers.size)
        assertFalse(scene.layers.first().postProcess)
        assertTrue(scene.layers.last().postProcess)
    }

    @Test fun gpuLimitsAreBoundedAndNeverSplitEffects() {
        val budget = PassBudget(6)
        assertTrue(budget.reserve(SceneEffect.Kind.RAYS))
        assertFalse(budget.reserve(SceneEffect.Kind.BLUR))
        assertTrue(budget.reserve(SceneEffect.Kind.SCROLL))
        assertFalse(budget.reserve(SceneEffect.Kind.OPACITY))
        assertEquals(1280 to 720,SceneTargets.dimensions(1280,720,4096))
        val (w,h) = SceneTargets.dimensions(7680,4320,4096)
        assertTrue(w*h <= 2_304_000)
        assertEquals(16f/9,w.toFloat()/h,.01f)
        assertTrue(SceneTargets.dimensions(32768,16,2048).first <= 2048)
    }

    @Test fun spectrumMapsAllBandsAndUsesProjectDefaults() {
        val scene = plan("""{"image":"m.json"},{"image":"models/util/composelayer.json","size":"80 40",
            "effects":[{"file":"effects/workshop/local/effect.json","passes":[{"constantshadervalues":{
            "Bar Count":{"user":"count","value":32},"Bar Color":"0.1 0.3 0.5","Bar Spacing":0.3}}]}]}""",
            "project.json" to """{"general":{"properties":{"count":{"value":48}}}}""")
        val style = requireNotNull(scene.layers.last().bars)
        assertEquals(48,style.count)
        assertEquals(.3f,style.rgb[1],.001f)
        val spectrum = SpectrumBars()
        spectrum.audio(FloatArray(64) { if (it == 63) .75f else Float.NaN })
        assertEquals(.75f,spectrum.peak(47,48),0f)
        assertEquals(0f,spectrum.peak(0,48),0f)
        spectrum.audio(floatArrayOf(2f))
        assertEquals(1f,spectrum.peak(0,48),0f)
        assertEquals(0f,spectrum.peak(47,48),0f)
    }

    @Test fun multipleEmittersUseIndependentSettings() {
        val scene = plan("""{"image":"m.json"},{"particle":"birds.json","origin":"60 80"}""",
            "birds.json" to """{"emitter":[{"rate":1},{"rate":2,"origin":"10 20 0"}],
            "initializer":[{"name":"lifetimerandom","max":4}]}""")
        assertEquals(listOf(4,8),scene.emitters.map { it.count })
        assertEquals(listOf(60f,70f),scene.emitters.map { it.x })
        assertTrue(scene.emitters.all { it.style == 2 })
    }

    @Test fun overnightEffectKeepsBothSidesOfMidnightAndStopsAtEnd() {
        val window = requireNotNull(SceneGraph.timeWindow(
            "const START_HOUR = 19; const END_HOUR = 5; engine.timeOfDay"))
        assertTrue(window.active(19f))
        assertTrue(window.active(.5f))
        assertFalse(window.active(5f))
        assertFalse(window.active(12f))
        assertNull(SceneGraph.timeWindow("let START_HOUR=60; let END_HOUR=1; engine.timeOfDay"))
        assertNull(SceneGraph.timeWindow("engine.timeOfDay"))
    }

    @Test fun packedRegionsUseRedForBranchesAndGreenForWater() {
        val scene = plan("""{"image":"m.json","effects":[{"file":"effects/sixth_motion/effect.json",
            "passes":[{"textures":[null,"packed"],"constantshadervalues":{
            "treestrength":0.3,"wavestrength":0.1,"wavescale":202,"ripplestrength":0.08}}]}]}""",
            "materials/packed.tex" to "x")
        val steps = scene.layers.single().effects
        assertEquals(listOf("FOLIAGE","WAVES","RIPPLE"),steps.map { it.kind.name })
        assertEquals(listOf(false,true,true),steps.map { it.greenMask })
        assertEquals(1,steps.map { it.mask }.distinct().size)
        assertEquals(202f,steps[1].a[2],0f)
        assertEquals(.08f,steps[2].a[0],.0001f)
    }

    @Test fun skewLiftsTheConfiguredEdgeAndKeepsTheOppositeAnchor() {
        val effects = org.json.JSONArray("""[
           {"file":"effects/skew/effect.json","passes":[{"combos":{"MODE":1},
             "constantshadervalues":{"left":0.555,"right":0}}]},
           {"passes":[{"constantshadervalues":{"Bar Count":48}}]}
        ]""")
        val skew = requireNotNull(SpectrumBars.parse(effects,org.json.JSONObject())).skew
        fun y(x: Float) = 360f-(1813f-100f+100f*skew.offset(x))/6f
        assertEquals(56f,y(-1f),.001f)
        assertEquals(74.5f,y(1f),.001f)
        assertEquals(65.25f,y(0f),.001f)
        assertEquals(.8f,VerticalSkew(0f,.4f).offset(1f),.001f)
        assertEquals(0f,VerticalSkew.NONE.offset(-1f),0f)
    }

    @Test fun clockLabelsRespectPropertiesAndSkipUnrecognizedScripts() {
        val project = org.json.JSONObject("""{"format":{"value":true}}""")
        val node = org.json.JSONObject("""{"name":"Clock","text":{"scriptproperties":{
            "showSeconds":true,"use24hFormat":{"user":"format","value":false}}}}""")
        val clock = requireNotNull(SceneLabel.parse(node,project))
        val ms = java.time.Instant.parse("2026-12-31T21:07:06Z").toEpochMilli()
        assertEquals("21:07:06",clock.value(ms,java.time.ZoneOffset.UTC))
        assertEquals(1000L,clock.refreshMs)
        val weekday = SceneLabel.parse(org.json.JSONObject("""{"name":"D a y","text":{"value":"DAY"}}"""),project)
        assertEquals("THURSDAY",weekday?.value(ms,java.time.ZoneOffset.UTC))
        val unknown = org.json.JSONObject("""{"name":"Artist","text":{"value":"Test","script":"unknown()"}}""")
        assertNull(SceneLabel.parse(unknown,project))
    }

    @Test fun projectClockControlsTakePrecedenceAcrossMidnight() {
        val layer = plan("""{"image":"m.json","effects":[{"file":"effects/blend/effect.json","passes":[
          {"textures":[null,"pm"],"constantshadervalues":{"multiply":{"script":"engine.timeOfDay",
          "scriptproperties":{"time":{"user":"pm","value":11},"timeZ":{"user":"am","value":5}}}}},
          {"textures":[null,"evening"],"constantshadervalues":{"multiply":{"script":"engine.timeOfDay",
          "scriptproperties":{"time":{"value":19},"timeZ":{"user":"am"}}}}},
          {"textures":[null,"late"],"constantshadervalues":{"multiply":{"script":"engine.timeOfDay",
          "scriptproperties":{"time":{"value":1},"timeZ":{"user":"am"}}}}}]}]}""",
            "materials/pm.tex" to "1","materials/evening.tex" to "1","materials/late.tex" to "1",
            "project.json" to """{"general":{"properties":{"am":{"value":7},"pm":{"value":15}}}}""")
            .layers.single()
        val slots = layer.slots
        assertEquals(listOf(1f,7f,15f,19f),slots.map { it.time })
        assertEquals(listOf(2,3,0,0,1,2,2),listOf(0f,1f,7f,12f,15f,19f,23f).map {
            SceneGraph.transition(slots,it).from
        })
        assertEquals(.5f,SceneGraph.transition(slots,14.998f).weight,.002f)
    }

    @Test fun transitionEndsAtTheDeclaredBoundary() {
        val slots = listOf(SceneGraph.Slot(0f,1,.5f),SceneGraph.Slot(6f,0,.5f))
        assertEquals(.5f,SceneGraph.transition(slots,23.75f).weight,.0001f)
        assertEquals(1,SceneGraph.transition(slots,0f).from)
        assertEquals(0,SceneGraph.transition(slots,6f).from)
    }

    @Test fun rowsOfParticleFramesMustFitInsideTheSheet() {
        val b = ByteBuffer.allocate(21+4*32).order(ByteOrder.LITTLE_ENDIAN)
        b.put("TEXS0003".toByteArray()).put(0).putInt(4).putInt(16).putInt(8)
        repeat(4) {
            b.putInt(0).putFloat(.0625f).putFloat(it%2*16f).putFloat(it/2*8f)
                .putFloat(16f).putFloat(0f).putFloat(0f).putFloat(8f)
        }
        val grid = requireNotNull(SpriteGrid.parse(b.array(),32,16))
        assertEquals(2,grid.columns)
        assertEquals(16f,grid.fps,0f)
        assertEquals(2f,grid.aspect,0f)
        assertNull(SpriteGrid.parse(b.array(),31,16))
        b.putInt(13,Int.MAX_VALUE)
        assertNull(SpriteGrid.parse(b.array(),32,16))
        assertNull(SpriteGrid.parse(ByteArray(0),32,16))
    }

    @Test fun particlesUseTheirOwnScheduleRateAndWarmUp() {
        val emitter = plan("""{"image":"m.json"},{"particle":"star.json","instanceoverride":{
            "alpha":{"value":0.4,"script":"const START_HOUR = 7; const END_HOUR = 18; engine.timeOfDay"},
            "rate":2}}""","star.json" to """{"starttime":3,"emitter":[{"rate":0.5}]}""").emitters.single()
        assertEquals(3f,emitter.warmUp,0f)
        assertEquals(1f,emitter.rate,0f)
        assertTrue(requireNotNull(emitter.alphaWindow).active(12f))
        assertFalse(requireNotNull(emitter.alphaWindow).active(22f))
    }

    @Test fun fontDirectoryRejectsInvalidSizesAndTableOffsets() {
        val font = ByteBuffer.allocate(112).order(ByteOrder.BIG_ENDIAN)
        font.putInt(0x10000).putShort(3).position(12)
        for (tag in listOf("cmap","head","maxp")) {
            font.put(tag.toByteArray()).putInt(0).putInt(60).putInt(16)
        }
        assertTrue(SceneFonts.validDirectory(font.array()))
        font.putInt(20,Int.MAX_VALUE)
        assertFalse(SceneFonts.validDirectory(font.array()))
        for (n in 0..12) assertFalse(SceneFonts.validDirectory(ByteArray(n)))
    }

    @Test fun sunsetDoesNotJumpStraightToNight() {
        assertEquals(0f,SceneGraph.daylightStage(12f),0f)
        assertTrue(SceneGraph.daylightStage(18f) in .9f..1f)
        assertEquals(2f,SceneGraph.daylightStage(23f),0f)
    }

    @Test fun scrollAndWaterTimingUseTheirOwnUnits() {
        val result = plan("""{"image":"m.json","effects":[
            {"file":"effects/scroll/effect.json","passes":[{"constantshadervalues":{"speedx":0.2,"speedy":-0.5,"repeat":"1 2"}}]},
            {"file":"effects/waterripple/effect.json","passes":[{"constantshadervalues":{"animationspeed":0.1,"scrollspeed":0.05}}]},
            {"file":"effects/waterwaves/effect.json","passes":[{"constantshadervalues":{"speed":-0.8}}]},
            {"file":"effects/shake/effect.json","passes":[{"constantshadervalues":{"speed":0}}]}]}""")
        val fx = result.layers.first().effects
        assertEquals(25f,1f/fx[0].a[0],.00001f)
        assertEquals(-.25f,fx[0].a[1],.00001f)
        assertEquals(.01f,fx[1].a[1],.00001f)
        assertEquals(.0025f,fx[1].b[1],.00001f)
        assertEquals(-.8f,fx[2].a[1],.00001f)
        assertEquals(0f,fx[3].a[1],0f)
    }

    @Test fun normalMapAndGeneratedCloudsStayInLayerOrder() {
        val result = plan("""{"image":"m.json","effects":[{"file":"effects/waterripple/effect.json",
            "passes":[{"textures":[null,"masks/water","waves"]}]}]},
            {"image":"models/util/composelayer.json","effects":[{"file":"effects/workshop/x/procedural_noise/effect.json",
            "passes":[{"constantshadervalues":{"Exponent":2.5}}]}]},
            {"image":"models/util/fullscreenlayer.json","effects":[{"file":"effects/workshop/x/color_grading/effect.json",
            "passes":[{"constantshadervalues":{"Contrast":0.3}}]}]}""",
            "materials/masks/water.tex" to "1","materials/waves.tex" to "2")
        assertEquals("materials/waves.tex",result.layers.first().effects.single().auxiliaryMap)
        assertEquals(SceneEffect.Kind.CLOUDS,result.layers[1].effects.single().kind)
        assertEquals(2.5f,result.layers[1].effects.single().exponent,0f)
        assertTrue(result.layers.last().postProcess)
        assertEquals(SceneEffect.Kind.GRADING,result.layers.last().effects.single().kind)
    }

    @Test fun projectRecentRipplesIntoEachLayerAndClearExpiredContacts() {
        val trail = RippleTrail()
        trail.push(0,20f,40f,1f)
        trail.push(80,60f,40f,1f)
        trail.project(160,.6f,.4f,.01f,0f,0f,.01f)
        assertEquals(.6f,trail.projected[0],.0001f)
        assertEquals(.2f,trail.projected[4],.0001f)
        assertTrue(trail.projected[3] > trail.projected[7])
        trail.project(180,.1f,.4f,.01f,0f,0f,.01f)
        assertEquals(0f,trail.projected[7],0f)
        trail.project(1600,.6f,.4f,.01f,0f,0f,.01f)
        assertTrue(trail.projected.all { it == 0f })
    }

    @Test fun fastTouchesOnDistantLayersRemainIndependent() {
        val trail = RippleTrail()
        trail.push(0,20f,40f,1f)
        trail.push(20,22f,42f,1f)
        trail.push(40,320f,140f,1f)
        trail.project(80,.5f,.5f,1f/640,0f,0f,1f/280)
        assertTrue(trail.projected[7] > 0f)
        assertEquals(22f/640,trail.projected[4],.001f)
        assertEquals(0f,trail.projected[11],0f)
    }

    @Test fun bokehPreservesAuthoredPeakAndIsNotAStar() {
        val p = plan("""{"image":"m.json"},{"name":"Bokeh","particle":"dust.json"}""",
            "dust.json" to """{"emitter":[{"rate":1}],"operator":[{"name":"oscillatealpha",
            "frequencymax":7,"scalemin":0.5,"scalemax":0.8}]}""")
        val e = p.emitters.single()
        assertTrue(e.bokeh)
        assertFalse(e.twinkle)
        assertEquals(.8f,e.alphaCeiling,.001f)
    }

    @Test fun particleLivesVaryButSeeksAndConstellationsAreStable() {
        val info = """{"emitter":[{"rate":3,"distancemax":"90 60 0"}],
            "initializer":[{"name":"lifetimerandom","min":3,"max":4},
            {"name":"velocityrandom","min":"5 3","max":"30 12"}]}"""
        val leaf = plan("""{"image":"m.json"},{"particle":"leaf.json"}""","leaf.json" to info).emitters.single()
        fun sample(e: SceneParticles.Emitter, seed: Int, vararg times: Float): FloatArray {
            val pool = SceneParticles.ParticlePool(e,1280f,720f,true,seed)
            val data = java.nio.FloatBuffer.allocate(16*e.count)
            for (time in times) pool.update(data,0,time)
            return data.array()
        }
        val initial = sample(leaf,1,4f)
        assertTrue(initial.contentEquals(sample(leaf,1,4f,4.01f)))
        assertFalse(initial.contentEquals(sample(leaf,1,8f)))
        assertFalse(initial.contentEquals(sample(leaf,2,4f)))
        assertTrue(initial.contentEquals(sample(leaf,1,4f,9f,44f,4f)))
        val sky = leaf.copy(twinkle=true,style=0)
        assertTrue(sample(sky,2,0f).contentEquals(sample(sky,3,999f)))
    }

    @Test fun horizontalAtlasRecoveryRequiresAUniqueLayout() {
        for ((w,h) in listOf(520 to 258,512 to 256)) {
            val g = requireNotNull(SpriteGrid.resolve("fx/notes_130x285_4.tex",byteArrayOf(),w,h))
            assertEquals(4,g.columns)
            assertEquals(4,g.count)
            assertEquals(.25f,g.u,.0001f)
            assertEquals(1f,g.v,.0001f)
        }
        assertEquals(8,SpriteGrid.resolve("birds_128x120x16.tex",byteArrayOf(),512,120)?.columns)
        assertEquals(8,SpriteGrid.resolve("bird sprite sheet.tex",byteArrayOf(),1280,492)?.columns)
        assertEquals(4,SpriteGrid.resolve("birdspritesheet1.tex",byteArrayOf(),512,512)?.columns)
        for (name in listOf("x.tex","bad_0x1_4.tex","bad_8x8_256.tex","invalid_1x1_7.tex"))
            assertNull(SpriteGrid.resolve(name,byteArrayOf(),520,258))
    }

    @Test fun longTrailsKeepTheirOwnLengthAndTwoLightLayers() {
        val e = plan("""{"image":"m.json"},{"particle":"shootingstar.json","scale":"3.5 3.5 1"}""",
            "shootingstar.json" to """{"emitter":[{}],"renderer":[{"name":"ropetrail","length":3}],
                "operator":[{"name":"movement","gravity":"0 -40 0"}],
                "children":[{"type":"eventfollow","name":"particles/glow.json"},
                            {"type":"eventfollow","name":"particles/shine.json","scale":"2.5 2.5 1"}]}""",
            "particles/glow.json" to """{"initializer":[{"name":"sizerandom","max":150}]}""",
            "particles/shine.json" to """{"initializer":[{"name":"sizerandom","max":40}]}""").emitters.single()
        assertEquals(3f,e.trail,.0001f)
        assertEquals(-40f,e.gy,.0001f)
        assertTrue(requireNotNull(e.halo).follow)
        assertTrue(e.extraHalos.single().shine)
        assertEquals(150f,e.extraHalos.single().radius,.01f)
    }

    @Test fun randomFrameNotesFollowAnAudioBandAndExpire() {
        val e = plan("""{"image":"m.json"},{"particle":"glow.json"}""","glow.json" to """
            {"animationmode":"randomframe","emitter":[{"audioprocessingmode":3,"audioprocessingfrequencyend":15,
            "audioprocessingbounds":"0 1"}]}""").emitters.single()
        assertTrue(e.randomFrame)
        val spectrum = SpectrumBars()
        val band = requireNotNull(e.audioBand)
        spectrum.audio(FloatArray(64) { if (it==16) 1f else 0f })
        assertEquals(0f,spectrum.modulation(band,true),0f)
        spectrum.audio(FloatArray(64) { if (it==14) .7f else 0f })
        assertEquals(.7f,spectrum.modulation(band,true),.001f)
        assertEquals(0f,spectrum.modulation(band,false),0f)
    }

    @Test fun meteorSlotsVaryBetweenLivesButNeverBetweenFrames() {
        val json = """{"maxcount":12,"emitter":[{"rate":2}],"initializer":[
            {"name":"velocityrandom","min":"100 0 0","max":"250 0 0"},
            {"name":"lifetimerandom","min":4,"max":5},{"name":"sizerandom","min":3,"max":5}]}"""
        val e = plan("""{"image":"m.json"},{"particle":"meteor.json"}""","meteor.json" to json).emitters.single()
        val pool = SceneParticles.ParticlePool(e,1280f,720f)
        val data = java.nio.FloatBuffer.allocate(16*(e.count+1))
        val period = e.count/e.rate
        pool.update(data,1,0f)
        assertTrue((1..e.count).all { data[it*16+3] > 0f })
        pool.update(data,1,period)
        val start = data.array().copyOf()
        pool.update(data,1,period+.016f)
        assertTrue(start.contentEquals(data.array()))
        for (k in listOf(0,4,6,11,14,15)) {
            assertTrue((1..e.count).map { data[it*16+k] }.distinct().size > 1)
        }
        pool.update(data,1,period*2)
        assertEquals(0f,data[3],0f)
        assertTrue(data[16] != start[16])
        assertTrue(data[20] != start[20])
        assertTrue(data[30] != start[30])
        val direct = java.nio.FloatBuffer.allocate(data.capacity())
        SceneParticles.ParticlePool(e,1280f,720f).update(direct,1,period*2)
        assertTrue(data.array().contentEquals(direct.array()))
    }

    @Test fun turbulenceSeparatesFirefliesFromFixedStars() {
        val json = """{"emitter":[{}],"operator":[{"name":"turbulence","speedmax":170,"timescale":1},
            {"name":"oscillatealpha","frequencymax":3}]}"""
        val scene = plan("""{"image":"m.json"},{"name":"FireFly","particle":"star.json"},
            {"name":"Stars","particle":"star.json"}""","star.json" to json)
        assertEquals(51f,scene.emitters.first().wander,.001f)
        assertFalse(scene.emitters.first().twinkle)
        assertEquals(0f,scene.emitters.last().wander,0f)
        assertTrue(scene.emitters.last().twinkle)
    }

    @Test fun meteorRateFallsBackOnlyWhenMissing() {
        val info = """{"maxcount":24,"emitter":[{}],"initializer":[{"name":"lifetimerandom","max":4}]}"""
        val result = plan("""{"image":"m.json"},{"particle":"shooting_star.json"},{"particle":"shooting_star2.json"}""",
            "shooting_star.json" to info,"shooting_star2.json" to info.replace("{}","{\"rate\":0}"))
        assertEquals(2.2f,result.emitters.single().rate,.001f)
    }

    @Test fun starTreatmentExcludesDriftingFirefliesAndShootingStars() {
        val json = """{"emitter":[{"rate":2}],"operator":[{"name":"oscillatealpha",
            "frequencymin":0.1,"frequencymax":3,"scalemin":0.2}]}"""
        val scene = plan("""{"image":"m.json"},{"name":"Blinking Stars","particle":"star.json"},
            {"name":"FireFly","particle":"star.json"},{"particle":"shooting_star.json"},
            {"particle":"star2.json"}""",
            "star.json" to json, "shooting_star.json" to json,
            "star2.json" to json.replace("oscillatealpha","alphafade"))
        assertEquals(listOf(true,false,false,false),scene.emitters.map { it.twinkle })
        assertEquals(.1f,scene.emitters.first().minHz,.001f)
        assertEquals(3,scene.emitters[2].style)
    }

    @Test fun emittersRetainMaterialAndDrawOrderAcrossNonImageNodes() {
        val scene = plan("""{"image":"m.json"},{"name":"group"},{"particle":"star.json"},{"image":"m.json"}""",
            "star.json" to """{"material":"mat.json","emitter":[{"rate":5}],
                "initializer":[{"name":"sizerandom","min":8,"max":32}]}""",
            "mat.json" to """{"passes":[{"blending":"additive","textures":["halo"]}]}""",
            "materials/halo.tex" to "tex")
        val e = scene.emitters.single()
        assertEquals(listOf(0,3),scene.layers.map { it.order })
        assertEquals(2,e.order)
        assertTrue(e.additive)
        assertEquals("materials/halo.tex",e.texture)
        assertEquals(.25f,e.minimumSize,0f)
    }

    @Test fun clockUsesDeclaredSoftnessAndIgnoresHiddenEffects() {
        val item = org.json.JSONObject("""{"name":"clock","text":{"value":"12:23"},"effects":[
            {"file":"effects/workshop/sample/blurprecise/effect.json","passes":[
                {"constantshadervalues":{"scale":"0.4 0.4"}}]},
            {"file":"effects/shine/effect.json","visible":false,"passes":[{},{}]}]}""")
        val label = requireNotNull(SceneLabel.parse(item,org.json.JSONObject()))
        assertEquals(.4f,label.blur,.001f)
        assertEquals(0f,label.glow,0f)
    }

    @Test fun disabledCameraLeavesTheForegroundFixed() {
        val scene = plan("", "scene.json" to """{"general":{"cameraparallax":false},
            "objects":[{"image":"m.json","parallaxDepth":"1 1"}]}""")
        assertEquals(0f,scene.layers.single().parallax,0f)
    }

    @Test fun mobileSheetsKeepFractionalRowHeightsWithoutAcceptingInconsistentCells() {
        val b = ByteBuffer.allocate(21+4*32).order(ByteOrder.LITTLE_ENDIAN)
        b.put("TEXS0003".toByteArray()).put(0).putInt(4).putInt(128).putInt(121)
        repeat(4) {
            b.putInt(0).putFloat(.05f).putFloat(it%2*64f).putFloat(it/2*60.5f)
                .putFloat(64f).putFloat(0f).putFloat(0f).putFloat(60.5f)
        }
        val grid = requireNotNull(SpriteGrid.parse(b.array(),128,121))
        assertEquals(.5f,grid.u,0f)
        assertEquals(.5f,grid.v,0f)
        assertEquals(2,grid.columns)
        assertNull(SpriteGrid.parse(b.array(),128,120))
        val full = requireNotNull(SpriteGrid.parse(b.array(),256,242))
        assertEquals(2,full.columns)
        assertEquals(.5f,full.u,0f)
        b.putFloat(21+2*32+12,60f)
        assertNull(SpriteGrid.parse(b.array(),128,121))
    }

    @Test fun reflectionUsesTheFourAuthoredCornersAndKeepsTheirOrder() {
        val ops = plan("""{"image":"m.json","effects":[
            {"file":"effects/waterflow/effect.json","passes":[{"textures":[null,"flow","phase"]}]},
            {"file":"effects/reflection/effect.json","passes":[{"constantshadervalues":{
                "point0":"0.1 0.2","point1":"0.7 0.2","point2":"1 1","point3":"0 0.8","offset":-0.2}}]}]}""",
            "materials/flow.tex" to "f").layers.single().effects
        assertEquals("materials/phase.tex",ops[0].auxiliaryMap)
        assertArrayEquals(floatArrayOf(.1f,.2f,.7f,.2f),ops[1].b,0f)
        assertArrayEquals(floatArrayOf(0f,.8f,1f,1f),ops[1].c,0f)
        assertEquals(-.2f,ops[1].a[1],0f)
    }

    @Test fun particleRotationAffectsItsOriginAndGravityAndAllowsOneHalo() {
        val scene = plan("""{"image":"m.json"},{"particle":"star.json","origin":"100 50","angles":"0 0 1.5707963"}""",
            "star.json" to """{"emitter":[{"origin":"8 0 0","name":"sphererandom"}],
                "operator":[{"name":"movement","gravity":"5 0 0"}],
                "children":[{"type":"eventfollow","name":"particles/glow.json"}]}""",
            "particles/glow.json" to """{"initializer":[{"name":"sizerandom","max":120}],
                "children":[{"name":"particles/glow.json","type":"eventfollow"}]}""")
        val e = scene.emitters.single()
        assertEquals(100f,e.x,.001f)
        assertEquals(58f,e.y,.001f)
        assertEquals(0f,e.gx,.001f)
        assertEquals(5f,e.gy,.001f)
        assertTrue(e.spherical)
        assertTrue(requireNotNull(e.halo).follow)
    }

    @Test fun pulseUsesOnlyTheSelectedBandAndExpiresWithTheAudioInput() {
        val fx = plan("""{"image":"m.json","effects":[{"file":"effects/pulse/effect.json","passes":[
            {"constantshadervalues":{"frequencymin":0.25,"frequencymax":0.5,
            "audiobounds":"0.2 0.8","audioamount":1,"audioexponent":2}}]}]}""")
            .layers.single().effects.single()
        val spectrum = SpectrumBars()
        val pulse = requireNotNull(fx.pulse)
        spectrum.audio(FloatArray(64) { if (it == 19) .5f else if (it == 2) 1f else 0f })
        assertEquals(.25f,spectrum.modulation(pulse,true),.001f)
        assertEquals(0f,spectrum.modulation(pulse,false),0f)
        spectrum.audio(floatArrayOf(1f,Float.NaN))
        assertEquals(0f,spectrum.modulation(pulse,true),0f)
    }

    @Test fun sceneLightFollowsAllLayersAndUsesTheAuthoredThreshold() {
        val scene = plan("", "scene.json" to """{"general":{"bloom":{"value":true,"user":"light"},
            "bloomthreshold":0.82,"bloomtint":"1 0.75 0.5","bloomstrength":0.8},
            "objects":[{"image":"m.json"},{"image":"m.json"}]}""")
        assertEquals(3,scene.layers.size)
        val last = scene.layers.last()
        assertTrue(last.postProcess)
        assertEquals(Int.MAX_VALUE,last.order)
        val light = last.effects.single()
        assertEquals(SceneEffect.Kind.BLOOM,light.kind)
        assertEquals(.82f,light.a[0],.001f)
        assertEquals(.8f,light.a[2],.001f)
        assertEquals(.75f,light.c[1],.001f)
        assertEquals("light",light.enabledKey)
        assertNull(SceneEffect.sceneBloom(org.json.JSONObject("""{"bloom":false}""")))
    }

    @Test fun cloudGeometryAndRayBlurDoNotShareTheirParameters() {
        val fx = plan("""{"image":"m.json","effects":[
           {"file":"effects/workshop/x/procedural_noise/effect.json","passes":[{"combos":{"PERSPSWITCH":1},
              "constantshadervalues":{"Fractals":64,"Fractal scaling":1.8,"point0":"-0.5 0.1"}}]},
           {"file":"effects/shine/effect.json","passes":[{},{"constantshadervalues":{"direction":0.9}},
              {"constantshadervalues":{"scale":"2 0"}},{"constantshadervalues":{"scale":"0 3"}}]}]}""")
            .layers.single().effects
        val shape = requireNotNull(fx[0].cloudShape)
        assertEquals(12,shape.size)
        assertEquals(8f,shape[2],0f)
        assertEquals(-.5f,shape[4],0f)
        assertEquals(2f,fx[1].c[3],0f)
        val params = requireNotNull(fx[1].light)
        assertEquals(3f,params[0],0f)
        assertEquals(.9f,params[2],.0001f)
    }

    @Test fun controlsOnlyExposeConnectedPropertiesAndKeepTheBackground() {
        val scene = plan("""{"image":"m.json","visible":{"user":"base","value":true}},
            {"id":2,"visible":{"user":"birds","value":true}},
            {"parent":2,"particle":"star.json","visible":{"user":"stars","value":true}},
            {"image":"m.json","visible":{"user":"base","value":true},"alpha":{"user":"opacity","value":0.8}}""",
            "star.json" to """{"emitter":[{"rate":5}]}""")
        val props = org.json.JSONObject("""{"base":{"type":"bool","text":"Background","value":true},
            "unconnected":{"type":"bool","value":true},"opacity":{"type":"slider","text":"<b>Opacity</b>",
            "min":0.3,"max":1,"value":0.6}}""")
        val controls = SceneControl.collect(scene.layers,scene.emitters,props)
        assertEquals(listOf("opacity","stars","birds"),controls.map { it.key })
        assertEquals(listOf("stars","birds"),scene.emitters.single().switches)
        val opacity = controls.first()
        assertEquals("Opacity",opacity.label)
        assertEquals(60,opacity.initial)
        val out = org.json.JSONObject()
        opacity.put(out,-1)
        controls[1].put(out,0)
        assertEquals(.3,out.getDouble("opacity"),.0001)
        assertFalse(out.getBoolean("stars"))
    }

    @Test fun wideSpectraInterpolateWithoutGapsOrLostEndpoints() {
        val bars = SpectrumBars()
        bars.audio(FloatArray(64) { (it+1)/64f })
        assertEquals(1f,bars.peak(199,200),0f)
        assertEquals(1f/64,bars.peak(0,200),0f)
        assertTrue((1..199).all { bars.peak(it,200) > bars.peak(it-1,200) })
    }
}
