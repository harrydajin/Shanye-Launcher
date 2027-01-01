package com.shanye.scene

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.FloatBuffer

class SceneMotionTest {
    private fun flock(kind: String = "bird", shape: String = "sphererandom", rate: Float = 30f) =
        requireNotNull(SceneParticles.parse(
            JSONObject("""{"id":9,"particle":"$kind.json","scale":"-0.4 -0.4 1","origin":"0 800 0"}"""),
            JSONObject("""{"maxcount":36,"emitter":[{"name":"$shape","rate":$rate,
                "directions":"1 0.5 0","distancemax":100,"speedmax":15}],
                "initializer":[{"name":"lifetimerandom","min":90,"max":90}],
                "operator":[{"name":"movement","gravity":"-180 -15 0","drag":0.5},
                {"name":"oscillateposition","frequencymax":3,"scalemax":4}]}"""),
            sheet = "atlas.tex"))

    @Test fun denseFlightPreservesPopulationButDoesNotLaunchAllAtOnce() {
        val e = flock()
        assertEquals(90f,e.life,0f)
        assertEquals(36,e.count)
        assertEquals(-20f,e.dy,0f)
        val pool = SceneParticles.ParticlePool(e,1280f,720f,true,31)
        assertTrue(pool.glide < 0f)
        val data = FloatBuffer.allocate(16*e.count)
        fun samples(slot: Int) = (0 until e.count).map { data[16*it+slot] }
        pool.update(data,0,0f)
        val first = data.array().copyOf()
        val births = samples(3)
        assertTrue(births.zipWithNext().all { (a,b) -> a < b })
        assertTrue(births.last()-births.first() > 4f)
        assertTrue(births.all { t -> births.count { it>=t && it<t+1f } < e.count/2 })
        assertTrue(samples(7).distinct().size > 24)
        assertTrue(samples(14).distinct().size > 24)
        assertTrue(samples(15).all { it in -1.61f..0f })
        pool.update(data,0,66f)
        assertArrayEquals(first,data.array(),0f)
        pool.update(data,0,104f)
        assertNotEquals(first[0],data[0])
        pool.update(data,0,0f)
        assertArrayEquals(first,data.array(),0f)
    }

    @Test fun slowEmittersAndNonBirdsKeepTheirTiming() {
        for (e in listOf(flock(rate=.2f),flock(shape="boxrandom"),flock().copy(count=3),
                         flock().copy(gx=0f,gy=0f),flock().copy(drag=0f))) {
            assertEquals(e.count/e.rate,requireNotNull(e.flight).launchSpan(e),0f)
            assertEquals(0f,SceneParticles.ParticlePool(e,1280f,720f).glide,0f)
        }
        for (kind in listOf("butterfly","shootingstar","leaves","snow")) {
            assertNull(flock(kind).flight)
        }
    }

    @Test fun missingButterflyAtlasDoesNotFallBackToBirds() {
        val e = flock("butterfly")
        val data = FloatBuffer.allocate(16*e.count)
        SceneParticles.ParticlePool(e,1280f,720f,false).update(data,0,0f)
        assertEquals(1f,data[7],0f)
        SceneParticles.ParticlePool(e,1280f,720f,true).update(data,0,0f)
        assertEquals(2f,data[7],0f)
    }

    @Test fun onlyMatchingReflectionSharesFlight() {
        val e = flock()
        val flight = requireNotNull(e.flight).copy(verticalScale=-.2f)
        val reflection = e.copy(x=1f,y=100f,seed=27,alpha=.4f,flight=flight)
        assertEquals(e.seed,flight.seedFor(reflection,listOf(e,reflection)))
        for (other in listOf(e.copy(x=80f),e.copy(count=12),e.copy(alpha=.3f),
            e.copy(switches=listOf("alternate")),e.copy(flight=flight.copy(source="other")))) {
            assertEquals(27,flight.seedFor(reflection,listOf(other,reflection)))
        }
    }

    @Test fun packedRipplesBindWaterNormalInsteadOfFoliageOrCloudNoise() {
        fun pass(extra: String) = SceneEffect.steps(JSONObject(
            """{"file":"effects/sixth_motion/effect.json",
                "passes":[{"textures":[null,"watermask","wind"$extra],
                "constantshadervalues":{"treestrength":0.3,"wavestrength":0.1,"ripplestrength":0.07,
                    "rippleratio":3,"ripplescale":2.5,"rippledirection":1.2,
                    "rippleanimspeed":0.07,"ripplescrollspeed":0.12}}]}"""))
        val steps = pass(""","maps/water","clouds"""")
        assertNull(steps[0].auxiliaryMap)
        assertNull(steps[1].auxiliaryMap)
        assertEquals("materials/maps/water.tex",steps[2].auxiliaryMap)
        assertEquals("materials/watermask.tex",steps[2].mask)
        assertArrayEquals(floatArrayOf(.07f,.0049f,2.5f,3f),steps[2].a,.00001f)
        assertArrayEquals(floatArrayOf(1.2f,.0144f,0f,0f),steps[2].b,.00001f)
        assertNull(pass("").last().auxiliaryMap)
        assertNull(pass(",null").last().auxiliaryMap)
    }

    @Test fun packedAndSeparateTreesUseTheSameWindControls() {
        fun effect(path: String, params: String) = SceneEffect.steps(JSONObject(
            """{"file":"effects/$path/effect.json","passes":[{"textures":[null,"tree"],
                "constantshadervalues":{$params}}]}""")).single()
        val separate = effect("foliagesway",""""scrolldirection":-1.6,"speeduv":4,"strength":0.35""")
        val packed = effect("sixth_motion",""""treedirection":-1.6,"treespeeduv":4,"treestrength":0.35""")
        assertEquals(SceneEffect.Kind.FOLIAGE,packed.kind)
        assertFalse(packed.greenMask)
        assertArrayEquals(separate.a,packed.a,0f)
        assertArrayEquals(separate.b,packed.b,0f)
        assertArrayEquals(floatArrayOf(.35f,4f,-1.6f,.5f),packed.a,0f)
        assertArrayEquals(floatArrayOf(.05f,.3f,1f,0f),packed.b,0f)
    }
}
