package com.shanye.scene

import android.opengl.GLES30 as GL
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A tiny generated fixture verifies actual pixel placement, including a non-default caller FBO. */
internal object CompositionCheck {
    private fun buffer(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
    private fun tex(format: Int, bytes: ByteArray): ByteArray {
        val out = buffer(256)
        out.put("TEXV0001\u0000TEXI0001\u0000".toByteArray())
        for (i in intArrayOf(format,0,4,4,4,4,0)) out.putInt(i)
        out.put("TEXB0002\u0000".toByteArray())
        for (i in intArrayOf(1,1,4,4,0,bytes.size,bytes.size)) out.putInt(i)
        out.put(bytes)
        return out.array().copyOf(out.position())
    }

    private fun fixture(path: File, objects: String? = null, settings: String = "") {
        val entries = linkedMapOf(
            "scene.json" to """{"general":{"orthogonalprojection":{"width":4,"height":4}},"objects":[
                {"image":"base.json","effects":[{"file":"effects/tint/effect.json","passes":[
                    {"textures":[null,"left"],"constantshadervalues":{"color":"1 0 0","alpha":1}}]}]},
                {"image":"models/util/projectlayer.json","effects":[{"file":"effects/reflection/effect.json",
                    "passes":[{"constantshadervalues":{"direction":1.5707963,"alpha":1}}]},
                    {"file":"effects/blurprecise/effect.json","passes":[{"constantshadervalues":{"scale":"0.2 0.2"}},{}]}]}
            ]}""".toByteArray(),
            "base.json" to """{"material":"image.json"}""".toByteArray(),
            "image.json" to """{"passes":[{"textures":["base"]}]}""".toByteArray(),
            "materials/base.tex" to tex(0,ByteArray(64) { if (it < 32 || it % 4 == 3) -1 else 32 }),
            "materials/left.tex" to tex(9,ByteArray(16) { if (it % 4 < 2) -1 else 0 })
        )
        if (objects != null) {
            entries["scene.json"] = """{"general":{${settings}"orthogonalprojection":{"width":4,"height":4}},
                "objects":[$objects]}""".toByteArray()
            entries["star.json"] = """{"emitter":[{"rate":4,"distancemax":"0 0 0"}],
                "maxcount":1,"starttime":2,"initializer":[{"name":"sizerandom","min":2,"max":2}]}""".toByteArray()
        }
        if (objects?.contains("sixth_motion") == true) {
            entries["materials/shore.tex"] = tex(0,ByteArray(64) {
                if (it % 4 == 3 || it % 4 == 1 && it / 4 % 4 >= 2) -1 else 0
            })
            entries["materials/normal.tex"] = tex(0,ByteArray(64) {
                if (it % 4 == 0) 127 else -1
            })
        }
        if (objects?.contains("flag.mdl") == true) {
            val model = buffer(256).put("MDLV0013\u0000".toByteArray()).putInt(9).putInt(1).putInt(1)
            model.put("plain.json\u0000".toByteArray()).putInt(0).putInt(60)
            for ((x,y) in listOf(-.5f to -.4f,.5f to -.4f,0f to .5f))
                model.putFloat(x).putFloat(y).putFloat(0f).putFloat(0f).putFloat(0f)
            model.putInt(6).putShort(0).putShort(1).putShort(2).put(0)
            entries["flag.mdl"] = model.array().copyOf(model.position())
        }
        val out = buffer(4096).putInt(8).put("PKGM0019".toByteArray()).putInt(entries.size)
        var offset = 0
        for ((name,data) in entries) {
            out.putInt(name.length).put(name.toByteArray()).putInt(offset).putInt(data.size)
            offset += data.size
        }
        entries.values.forEach { out.put(it) }
        path.writeBytes(out.array().copyOf(out.position()))
    }

    fun run(root: File) {
        val caller = SceneTargets()
        val file = File(root,"synthetic.mpkg")
        val renderer = SceneRenderer()
        val pixel = ByteBuffer.allocateDirect(4)
        val state = IntArray(4)
        fun channel(x: Int,y: Int,c: Int): Int {
            pixel.clear()
            GL.glReadPixels(x+5,y+7,1,1,GL.GL_RGBA,GL.GL_UNSIGNED_BYTE,pixel)
            return pixel.get(c).toInt() and 255
        }
        try {
            fixture(file)
            check(caller.begin(256,256,512,false))
            caller.target(0)
            GL.glGetIntegerv(GL.GL_DRAW_FRAMEBUFFER_BINDING,state,0)
            val expected = state[0]
            renderer.load(file)
            for (size in intArrayOf(64,101,64)) {
                GL.glViewport(5,7,size,size)
                renderer.draw(size,size)
                check(renderer.effectPasses == 4) { "Incomplete composite" }
                GL.glGetIntegerv(GL.GL_DRAW_FRAMEBUFFER_BINDING,state,0)
                check(state[0] == expected && expected != 0)
                GL.glGetIntegerv(GL.GL_VIEWPORT,state,0)
                check(state.contentEquals(intArrayOf(5,7,size,size)))
                GL.glBindFramebuffer(GL.GL_READ_FRAMEBUFFER,expected)
                val near = size/8
                val far = size-1-near
                // Top-left is white. Tint must move from left to right. Bottom stays dark.
                check(channel(near,far,1)>240 && channel(far,far,1)<10 && channel(far,far,0)>240)
                check(channel(near,near,0) in 26..38)
                GL.glBindFramebuffer(GL.GL_READ_FRAMEBUFFER,0)
                check(GL.glGetError() == GL.GL_NO_ERROR)
            }
            checkSpectrum(expected)
            checkLayersAndWater(file,expected)
            var now = 0L
            val animated = SceneRenderer({ now })
            try {
                fixture(file,"""{"model":"flag.mdl","origin":"0 0 -2","rig":{"duration":2,
                    "bones":[{"keys":[{"time":0}]},{"parent":0,"keys":[{"time":0},{"time":1,"translation":"1 0 0"}]}],
                    "weights":[[0],[0],[1,0,0.9]]}}""")
                GL.glBindFramebuffer(GL.GL_FRAMEBUFFER,expected)
                GL.glViewport(5,7,160,160)
                animated.load(file)
                animated.draw(160,160)
                check(channel(80,100,1) > 60) { "Missing triangle" }
                now = 1000L
                animated.draw(160,160)
                check(channel(80,100,1) < 10 && channel(132,100,1) > 60) { "Skin weights ignored" }
                check(GL.glGetError() == GL.GL_NO_ERROR)
            } finally { animated.release() }
        } finally {
            renderer.release()
            caller.restore()
            caller.release()
            file.delete()
        }
    }

    private fun checkLayersAndWater(file: File, target: Int) {
        var now = 5000L
        val renderer = SceneRenderer({ now })
        val surface = """{"image":"base.json"}"""
        val star = """{"particle":"star.json","origin":"2 1 0"}"""
        val water = """{"image":"base.json","effects":[{"file":"effects/cursorripple/effect.json",
            "passes":[{"constantshadervalues":{"ripplescale":0.5}},
            {"constantshadervalues":{"ripplespeed":0.3},"textures":[null,"left"]},
            {"constantshadervalues":{"ripplestrength":0.9}}]}]}"""
        fun render(x: Float? = null): ByteBuffer {
            if (x != null) {
                renderer.touch(true,x,64f,1f)
                now += 220
            }
            GL.glViewport(0,0,128,128)
            renderer.draw(128,128)
            GL.glBindFramebuffer(GL.GL_READ_FRAMEBUFFER,target)
            val out = ByteBuffer.allocateDirect(128*128*4)
            GL.glReadPixels(0,0,128,128,GL.GL_RGBA,GL.GL_UNSIGNED_BYTE,out)
            check(GL.glGetError() == GL.GL_NO_ERROR)
            return out
        }
        try {
            fixture(file,"$star,$surface")
            renderer.load(file)
            val covered = render().get(4*(32*128+64)).toInt() and 255
            fixture(file,"$surface,$star")
            renderer.load(file)
            val visible = render().get(4*(32*128+64)).toInt() and 255
            check(covered < 40 && visible > 180) { "Particle ordering $covered / $visible" }
            check(renderer.controls.single { it.key == "@media" }.initial == 0)
            val starKey = renderer.controls.single { it.key == "@particles" }.key
            renderer.applyControls(mapOf(starKey to 0))
            val hidden = render().get(4*(32*128+64)).toInt() and 255
            check(hidden < 40 && renderer.visibleEmitters == 0)
            renderer.applyControls(emptyMap())
            check((render().get(4*(32*128+64)).toInt() and 255) == visible && renderer.visibleEmitters == 1)
            fixture(file,water)
            renderer.load(file)
            val still = render()
            val blocked = render(24f)
            val active = render(100f)
            var changed = 0
            for (i in 0 until 128*128) {
                fun diff(other: ByteBuffer) = kotlin.math.abs((other.get(4*i).toInt() and 255) -
                    (still.get(4*i).toInt() and 255))
                check(diff(blocked) <= 2) { "Dry touch produced a wave" }
                if (i%128 < 40) check(diff(active) <= 2) { "Water moved a dry pixel" }
                if (i%128 >= 88 && diff(active) >= 5) changed++
            }
            check(changed > 10) { "No surface ripple" }

            // An upward normal and a horizontal travelling wave both displace
            // the horizontal colour edge. Only the green half of the mask is wet.
            fixture(file,"""{"image":"base.json","effects":[{"file":"effects/sixth_motion/effect.json",
                "passes":[{"textures":[null,"shore",null,"normal"],"constantshadervalues":{
                "wavestrength":0.21,"wavedirection":1.5707963,"wavespeed":1,"wavescale":0,
                "ripplestrength":0.19,"ripplescale":1}}]}]}""")
            renderer.load(file)
            now += 1571
            fun edge(wave: Boolean, ripple: Boolean): Int {
                renderer.applyControls(mapOf("@waves" to (if (wave) 1 else 0),"@water" to (if (ripple) 1 else 0)))
                val data = render()
                check(renderer.effectPasses == if (wave || ripple) 1 else 0) { "Unexpected water pass count" }
                fun value(x: Int) = data.get(4*(64*128+x)).toInt() and 255
                check(kotlin.math.abs(value(16)-value(32)) <= 2)
                // Positive v samples the darker half of the white-to-grey test texture.
                return value(16)-value(96)
            }
            val none = edge(false,false)
            val waves = edge(true,false)
            val ripples = edge(false,true)
            val together = edge(true,true)
            check(kotlin.math.abs(none)<=2 && waves>8 && ripples>8 && together>maxOf(waves,ripples)+5) {
                "Unexpected water displacements $none / $waves / $ripples / $together"
            }
            renderer.applyControls(emptyMap())

            fixture(file,surface,""""bloom":true,"bloomthreshold":0.6,"bloomtint":"1 0 0","bloomstrength":2,""")
            renderer.load(file)
            val bloom = render()
            check(renderer.effectPasses == 4)
            val border = 4*(62*128+64)
            check((bloom.get(border).toInt() and 255) > (bloom.get(border+1).toInt() and 255)+3) {
                "Missing red halo at the light boundary"
            }
            check((bloom.get(4*64).toInt() and 255) in 30..34)

            // Only the red channel is graded. The second pass reflects through an explicit
            // crop that selects the dark half instead of the unwarped white half.
            fixture(file,"""{"image":"base.json","effects":[
                {"file":"effects/workshop/test/color_grading/effect.json","passes":[
                    {"constantshadervalues":{"Brightness":0.4,"Channel influence":"1 0 0"}}]},
                {"file":"effects/reflection/effect.json","passes":[{"constantshadervalues":{
                    "point0":"0 0.75","point1":"1 0.75","point2":"1 1","point3":"0 1"}}]}]}""")
            renderer.load(file)
            val warped = render()
            for (y in intArrayOf(20,108)) {
                val i = 4*(y*128+64)
                check((warped.get(i).toInt() and 255) in 83..94)
                check((warped.get(i+1).toInt() and 255) in 30..34)
            }

            fixture(file,"""{"image":"base.json","effects":[{"file":"effects/pulse/effect.json",
                "passes":[{"constantshadervalues":{"amount":1,"audioamount":1,"tinthigh":"0 1 0"}}]}]}""")
            renderer.load(file)
            val i = 4*(110*128+64)
            check((render().get(i+1).toInt() and 255) < 5)
            renderer.audio(FloatArray(64) { 1f })
            val lit = render()
            check((lit.get(i).toInt() and 255) < 5 && (lit.get(i+1).toInt() and 255) > 240)
            now += 400L
            check((render().get(i+1).toInt() and 255) < 5)
        } finally {
            renderer.release()
            GL.glBindFramebuffer(GL.GL_READ_FRAMEBUFFER,0)
        }
    }

    private fun checkSpectrum(target: Int) {
        val bars = SpectrumBars()
        val style = SpectrumBars.Style(4,.25f,floatArrayOf(1f,1f,1f),1f,0f,.25f,
            "count","opacity",VerticalSkew(.5f,0f))
        val props = org.json.JSONObject()
        val image = ByteBuffer.allocateDirect(128*128*4)
        try {
            GL.glBindFramebuffer(GL.GL_READ_FRAMEBUFFER,target)
            GL.glViewport(0,0,128,128)
            bars.prepare()
            bars.audio(FloatArray(64) { 1f })
            for (skew in listOf(style.skew,VerticalSkew.NONE,VerticalSkew(0f,.5f))) {
                GL.glClearColor(0f,0f,0f,1f)
                GL.glClear(GL.GL_COLOR_BUFFER_BIT)
                bars.begin()
                bars.draw(style.copy(skew=skew),props,SceneGraph.Transform(1f,0f,0f,1f),
                    0f,0f,64f,64f,1f/64f,1f/64f,1f)
                check(bars.drawn == 4)
                image.clear()
                GL.glReadPixels(0,0,128,128,GL.GL_RGBA,GL.GL_UNSIGNED_BYTE,image)
                fun bottom(x: Int) = (0 until 128).first { image.get((it*128+x)*4).toInt() != 0 }
                // Readback starts at the lower edge of the framebuffer.
                val left = bottom(16)
                val right = bottom(112)
                when (skew) {
                    style.skew -> check(left == 56 && right == 8)
                    VerticalSkew.NONE -> check(left == 0 && right == 0)
                    else -> check(left == 8 && right == 56)
                }
            }
            check(GL.glGetError() == GL.GL_NO_ERROR)
        } finally {
            GL.glBindFramebuffer(GL.GL_READ_FRAMEBUFFER,0)
            bars.release()
        }
    }
}
