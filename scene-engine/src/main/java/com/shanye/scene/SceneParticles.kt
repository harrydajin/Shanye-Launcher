package com.shanye.scene

import android.opengl.GLES30 as GL
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import kotlin.random.Random

/** Mobile point-sprite pass. Values are resolved once per emitter, animation runs on the GPU. */
internal class SceneParticles {
    data class Halo(val radius: Float, val opacity: Float, val life: Float, val follow: Boolean,
                    val shine: Boolean = false)
    data class Emitter(val x: Float, val y: Float, val dx: Float, val dy: Float,
        val vx: Float, val vy: Float, val life: Float, val radius: Float, val count: Int,
        val color: FloatArray, val alpha: Float, val style: Int, val seed: Int,
        val maxVx: Float, val maxVy: Float, val fadeIn: Float, val fadeOut: Float,
        val frequency: Float, val amplitude: Float, val rate: Float, val warmUp: Float,
        val alphaWindow: SceneGraph.Window?, val texture: String?, val flip: Boolean,
        val gx: Float, val gy: Float, val drag: Float, val trail: Float,
        val order: Int, val additive: Boolean, val sizeEnd: Float, val alphaMin: Float, val alphaMax: Float,
        val frequencyAlpha: Float, val alphaFloor: Float, val minimumSize: Float,
        val angle: Float, val minLife: Float, val halo: Halo?, val sequenceFps: Float, val spherical: Boolean,
        val switches: List<String>, val gates: List<SceneChoice.Gate> = emptyList(),
        val burst: Burst? = null, val twinkle: Boolean = false, val minHz: Float = 0f,
        val bokeh: Boolean = false, val alphaCeiling: Float = 1f,
        val wander: Float = 0f, val wanderRate: Float = 1f,
        val extraHalos: List<Halo> = emptyList(), val audioBand: SceneEffect.Pulse? = null,
        val randomFrame: Boolean = false, val flight: Flight? = null)

    /** Only moving birds qualify. Butterflies also use style 2, but have their own timing. */
    data class Flight(val source: String, val speed: Float, val verticalScale: Float,
                      val radialX: Float, val radialY: Float, val glide: Float) {
        // A tightly packed emitter with drag quickly converges to a common velocity.
        // Spread the launch rather than deleting birds or producing a continuous stream.
        fun launchSpan(e: Emitter): Float {
            val authored = e.count/e.rate
            if (!e.spherical || e.count < 8 || e.drag <= 0f || authored >= e.life*.4f ||
                (e.gx == 0f && e.gy == 0f)) return authored
            return max(authored,min(e.life*.4f,e.count*.16f))
        }

        // A flattened water image of the same flight should track the birds above it.
        // Keep the layer's own scale, angle, opacity and visibility.
        fun seedFor(e: Emitter, all: List<Emitter>): Int {
            val other = all.firstOrNull { top ->
                val f = top.flight
                f != null && f.source == source && top.count == e.count && top.rate == e.rate &&
                    top.life == e.life && f.speed == speed && top.warmUp == e.warmUp &&
                    top.y > e.y && abs(top.x-e.x) <= 2f && top.dx == e.dx &&
                    abs(verticalScale) < abs(f.verticalScale)*.85f && top.alpha > e.alpha &&
                    top.switches == e.switches && top.gates == e.gates && top.alphaWindow == e.alphaWindow
            }
            return other?.seed ?: e.seed
        }
    }
    data class Burst(val count: Int, val speed: Float, val gravity: Float, val drag: Float, val life: Float)
    private data class Batch(val first: Int, val size: Int, val emitter: Emitter,
                             val texture: Int, val grid: SpriteGrid, val pool: ParticlePool? = null)

    // Regenerate only the slots whose previous life has ended. The seed depends on the
    // birth, never the frame number. A slow frame, pause or seek cannot change a path.
    internal class ParticlePool(private val e: Emitter, width: Float, height: Float,
                                textured: Boolean = false, sessionSeed: Int = 0) {
        // The sky is fixed. Its brightness changes, not the constellation.
        private val seed = e.seed xor if (e.twinkle) 0 else sessionSeed
        private val style = when { e.wander > 0f -> -3f; e.bokeh -> -2f; e.twinkle -> -1f; else -> e.style.toFloat() }
        private val diameter = e.radius * when {
            e.style == 3 || e.wander > 0f -> 1f
            e.bokeh -> if (textured) .44f else .82f
            e.twinkle && e.radius <= 48f -> if (textured) .365f else .25f
            e.style == 0 && textured -> .54f
            e.style != 2 -> 1f
            textured -> .52f
            else -> .32f
        }
        private val opacity = when {
            e.bokeh -> .78f
            e.twinkle && e.radius <= 48f -> 1.24f
            else -> 1f
        }
        private val hasSheet = textured
        private val x = e.x-width*.5f
        private val y = e.y-height*.5f
        private val c = cos(e.angle)
        private val s = sin(e.angle)
        private val period = max(e.life,e.count/e.rate)
        private val span = e.flight?.launchSpan(e) ?: 0f
        private val dense = span > e.count/e.rate
        val glide = if (dense) e.flight?.glide ?: 0f else 0f
        private val phases = Random(seed).let { rng ->
            FloatArray(e.count) {
                val slot = it+.05f+.9f*rng.nextFloat()
                if (!dense) slot/e.rate else {
                    // Slight gaps between small groups. Monotonic even for short lifetimes.
                    val u = slot / e.count
                    val groups = max(2,e.count/9)
                    span*(u - .58f*sin(2f*PI.toFloat()*groups*u)/(2f*PI.toFloat()*groups))
                }
            }
        }
        private val cycles = IntArray(e.count) { Int.MIN_VALUE }

        private var next = Float.NEGATIVE_INFINITY
        private var previous = Float.NEGATIVE_INFINITY
        fun update(data: java.nio.FloatBuffer, first: Int, time: Float) {
            val unchanged = time >= previous && time < next
            previous = time
            if (unchanged) return
            next = Float.POSITIVE_INFINITY
            for (i in phases.indices) {
                val cycle = if (e.twinkle) 0 else floor((time-phases[i])/period).toInt().coerceAtLeast(0)
                if (!e.twinkle) next = min(next,phases[i]+period*(cycle+1))
                if (cycle == cycles[i]) continue
                cycles[i] = cycle
                val rng = Random((i*1664525 + seed*1013904223) xor (cycle*1597334677))
                val u = 2f*rng.nextFloat()-1f
                val v = 2f*rng.nextFloat()-1f
                val r = sqrt(.5f+.5f*v)
                val dx = e.dx * if (e.spherical) cos(u*PI.toFloat())*r else u
                val dy = e.dy * if (e.spherical) sin(u*PI.toFloat())*r else v
                var vx = e.vx + (e.maxVx-e.vx)*rng.nextFloat()
                var vy = e.vy + (e.maxVy-e.vy)*rng.nextFloat()
                val flight = e.flight
                if (flight != null && e.spherical) {
                    val impulse = rng.nextFloat()
                    vx += flight.radialX*cos(u*PI.toFloat())*impulse
                    vy += flight.radialY*sin(u*PI.toFloat())*impulse
                }
                val life = e.minLife+(e.life-e.minLife)*rng.nextFloat()
                val size = e.minimumSize+(1f-e.minimumSize)*rng.nextFloat()
                val depth = rng.nextFloat()
                val alpha = e.alpha*(e.alphaMin+(e.alphaMax-e.alphaMin)*rng.nextFloat())
                val p = (first+i)*16
                data.put(p,x+c*dx-s*dy).put(p+1,y+s*dx+c*dy)
                data.put(p+2,life).put(p+3,phases[i]+period*cycle)
                data.put(p+4,c*vx-s*vy).put(p+5,s*vx+c*vy)
                // Slots 0..4 are fixed styles. For flight, pack speed variation in the
                // style channel, leaving the layout shared by all point sprites intact.
                val kind = when {
                    flight != null -> 5f + flight.speed * (if (dense) .9f+.2f*depth else 1f)
                    // An unavailable butterfly atlas must never produce the gull silhouette.
                    style == 2f && !hasSheet -> 1f
                    else -> style
                }
                data.put(p+6,diameter*size).put(p+7,kind)
                data.put(p+8,e.color[0]).put(p+9,e.color[1]).put(p+10,e.color[2])
                data.put(p+11,alpha*if (e.style == 3) .34f+.46f*depth else opacity)
                data.put(p+12,e.fadeIn).put(p+13,e.fadeOut)
                when {
                    flight != null -> data.put(p+14,e.frequency*(.72f+.28f*depth))
                        .put(p+15,e.amplitude*flight.verticalScale*(.45f+.55f*rng.nextFloat()))
                    e.style == 3 -> data.put(p+14,.35f+.62f*rng.nextFloat()+.35f*depth).put(p+15,depth)
                    e.wander > 0f -> data.put(p+14,e.wanderRate*(.7f+.6f*rng.nextFloat()))
                        .put(p+15,e.wander*(.55f+.45f*rng.nextFloat()))
                    e.twinkle -> {
                        val lower = e.minHz.coerceAtMost(e.frequencyAlpha)
                        val hz = lower+(e.frequencyAlpha-lower)*(.055f+.23f*depth*depth)
                        data.put(p+14,hz*6.283185f).put(p+15,0f)
                    }
                    else -> data.put(p+14,e.frequency).put(p+15,e.amplitude)
                }
            }
        }
    }
    private val batches = ArrayList<Batch>()
    private var cursor = 0
    private var glow = 0
    private val trails = MeteorTrails()
    private var animation = 0
    private var audioLevel = 0
    private var spectrum: SpectrumBars? = null
    private var sprite = 0
    private var cell = 0
    private var playback = 0

    private var program = 0
    private var physics = 0
    private var clock = 0
    private var viewport = 0
    private var offset = 0
    private var count = 0
    private val attributes = IntArray(4)
    private var buf: java.nio.FloatBuffer? = null
    fun load(emitters: List<Emitter>, width: Float, height: Float,
             sessionSeed: Int = 0, texture: (String) -> Pair<Int, SpriteGrid?>?) {
        if (emitters.isEmpty()) return
        // Up to 24 emitters. Reserve their own allocations so dense stars cannot starve later birds.
        val points = emitters.sumOf { it.count }
        if (points == 0) return
        val data = ByteBuffer.allocateDirect(points * 64).order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (e in emitters) {
            if (count == points || e.count == 0) continue
            val first = count
            val image = if (e.style == 3) null else e.texture?.let(texture)?.takeIf { it.second != null }
            val rng = Random(e.seed xor sessionSeed)
            val burst = e.burst
            if (burst != null) {
                // A shared rocket ascends with its own drag, then fans out at the death event.
                val vy = (e.vy + e.maxVy)*.5f
                val vx = (e.vx + e.maxVx)*.5f
                for (i in 0 until e.count) {
                    val phase = 2f * PI.toFloat() * rng.nextFloat()
                    val speed = burst.speed * sqrt(rng.nextFloat())
                    val life = burst.life * (.24f+.76f*rng.nextFloat())
                    data.put(e.x-width*.5f).put(e.y-height*.5f).put(life).put(phase)
                    data.put(cos(phase)*speed).put(sin(phase)*speed).put(4f+7f*rng.nextFloat()).put(4f)
                    data.put(e.color[0]).put(e.color[1]).put(e.color[2]).put(e.alpha)
                    data.put(vx).put(vy).put(burst.drag).put(burst.gravity)
                    count++
                }
                batches += Batch(first,count-first,e,0,SpriteGrid.SINGLE)
                continue
            }
            val linkedSeed = e.flight?.seedFor(e,emitters) ?: e.seed
            val pool = ParticlePool(e,width,height,image != null,sessionSeed xor e.seed xor linkedSeed)
            batches += Batch(first,e.count,e,image?.first ?: 0,image?.second ?: SpriteGrid.SINGLE,pool)
            count += e.count
            data.position(count*16)
        }
        data.rewind()
        buf = data
        val vertex = """
            attribute vec4 motion;
            attribute vec4 spawn;
            attribute vec4 flow;
            attribute vec4 color;
            uniform vec3 clock;
            uniform vec4 physics;
            uniform vec3 animation;
            uniform float audioLevel;
            uniform vec4 glow;
            uniform vec3 viewport;
            uniform vec3 offset;
            varying vec4 shade;
            varying vec2 style;
            varying float pointRadius;
            void main() {
                pointRadius = 1.0;
                if (flow.w == 4.0) {
                    float flight = clock.z;
                    float t = mod(clock.x,clock.y);
                    float ascent = min(flight,t);
                    float k = max(.01,physics.z);
                    float s = (1.0-exp(-k*ascent))/k;
                    vec2 at = spawn.xy + motion.xy*s + physics.xy*((ascent-s)/k);
                    float d = max(0.0,t-flight);
                    float ds = (1.0-exp(-motion.z*d))/motion.z;
                    // Each burst keeps a coherent fan for its whole lifetime. Rotate and
                    // vary it at the rocket boundary, never in the middle of an explosion.
                    float turn = mod(floor(clock.x/clock.y)*2.39996323,6.2831853);
                    float co = cos(turn), si = sin(turn);
                    vec2 spray = mat2(co,si,-si,co)*flow.xy;
                    at += spray*(ds*(.94+.10*cos(turn+spawn.w))) + vec2(0.0,motion.w*(d-ds)/motion.z);
                    gl_Position = vec4((at+offset.xy)*viewport.xy,0.,1.);
                    float light = t < flight ? step(spawn.w,.16) : 1.0-smoothstep(.1,1.,d/spawn.z);
                    gl_PointSize = clamp((t < flight ? 24.0 : flow.z*(1.+light))*viewport.z,1.,60.);
                    shade = vec4(mix(color.rgb,vec3(1.),.25*light),color.a*light);
                    style = vec2(0.);
                    return;
                }
                float elapsed = clock.x - spawn.w;
                bool meteor = flow.w == 3.0;
                float life = max(0.,elapsed);
                if (flow.w == -1.) life = mod(life,max(spawn.z,clock.y));
                float age = life / spawn.z;
                float angle = spawn.w * 78.0 + clock.x * 1.7;
                float k = physics.z;
                bool flying = flow.w >= 5.;
                float travelTime = flying ? life*(flow.w-5.) : life;
                float traveled = k > .001 ? (1.0-exp(-k*travelTime))/k : travelTime;
                float fall = k > .001 ? (travelTime-traveled)/k : travelTime*travelTime*.5;
                vec2 drift = flow.xy*traveled + physics.xy*fall;
                if (flow.w == 1.0) drift.x += 9.0 * sin(angle);
                float hz = flow.w < -1.5 ? min(motion.z,.14+.12*fract(spawn.w*4.17)) : motion.z;
                if (flow.w < -2.5) {
                    float u = motion.z*clock.x + 17.31*spawn.w;
                    drift += motion.w*vec2(sin(u)+.24*sin(2.27*u),.72*cos(1.31*u+spawn.x));
                } else if (!meteor) drift.y += motion.w * sin(clock.x*hz*6.283185 + spawn.w*15.0);
                if (flying && physics.w != 0.) {
                    // Gliding and flapping have distinct periods. Shared launch times keep
                    // the reflected flight in phase even when the water layer is compressed.
                    float phase = spawn.w*11.37;
                    float turn = travelTime*(.46+.36*fract(phase)) + phase;
                    drift.y += physics.w*(sin(turn)+.46*sin(.57*turn+spawn.w))*smoothstep(0.,2.,travelTime);
                }
                vec2 at = spawn.xy + drift;
                float diameter = meteor ? 7./viewport.z : flow.z*mix(1.0,animation.x,age);
                if (glow.x > 0. && glow.w < .5) at = spawn.xy;
                gl_Position = vec4((at + offset.xy) * viewport.xy,0.0,1.0);
                float halo = meteor ? glow.x*mix(.40,.86,motion.w) : glow.x;
                gl_PointSize = clamp((glow.x > 0.0 ? halo : diameter)*viewport.z,1.0,144.0);
                pointRadius = gl_PointSize*.5;
                float light = smoothstep(0.0,motion.x,age)*(1.0-smoothstep(motion.y,1.0,age));
                if (meteor) {
                    // A single swell per flight, offset from the launch and from other meteors.
                    light *= .66+.34*sin(3.14159*pow(clamp(age,0.,1.),.65+motion.w));
                } else if (flow.w < -2.5 && animation.y > 0.) {
                    light *= mix(animation.z,1.,.6+.37*sin(clock.x*min(animation.y,2.6)*motion.z+spawn.w*11.));
                } else if (flow.w < -1.5 && animation.y > 0.0) {
                    // Optical bokeh breathes gently. Independent phases prevent flashing in unison.
                    float phase = spawn.w*13.17 + spawn.y*.17;
                    float rate = mix(.21,.36,fract(spawn.x*.133+spawn.w));
                    float wave = sin(phase+clock.x*min(rate,animation.y)*6.283185);
                    light *= mix(animation.z,physics.w,.5+.42*wave);
                } else if (flow.w < -.5 && animation.y > 0.0) {
                    // No common beat. Gentle variation around the midpoint of the authored
                    // opacity range, without a hard restart when the particle is recycled.
                    float phase = spawn.w*67.31 + spawn.x*.123 + spawn.y*.071;
                    float wave = .76*sin(clock.x*motion.z+phase)
                        + .24*sin(clock.x*motion.z*1.642+phase*3.1);
                    light *= mix(animation.z,1.,.56+.29*wave);
                } else if (animation.y > 0.0) {
                    float cycle = .5+.5*cos(angle + life*animation.y*6.283185);
                    light *= mix(animation.z,1.0,cycle);
                }
                if (glow.x > 0.0) {
                    float phase = glow.w > .5 ? age : life/glow.z;
                    if (glow.w > 1.5) light *= glow.y*(.76+.24*sin(clock.x*4.1+spawn.w*27.));
                    else if (glow.w > .5 && (meteor || flow.w < -2.5)) light *= glow.y;
                    else light = glow.y*smoothstep(0.0,.35,phase)*(1.0-smoothstep(.55,1.0,phase));
                }
                if (elapsed < 0.0 || age >= 1.0) light = 0.0;
                shade = vec4(color.rgb,color.a*light*audioLevel);
                if (light <= 0.) gl_Position.xy = vec2(4.);
                if (meteor) {
                    style = vec2(3.,clamp(.28+flow.z*viewport.z*(.016+.079*motion.w),.32,.91));
                    return;
                }
                float frame = clock.z < 0. ? floor(spawn.w*13.+spawn.x*1.37) :
                    (clock.z > 0. ? floor(life*clock.z + spawn.w*13.0) : angle);
                if (flying && clock.z > 0.) {
                    float individual = fract(spawn.w*33.73);
                    frame = floor(life*clock.z*(.87+.26*individual) + 19.*individual);
                }
                style = vec2(flying ? 2. : flow.w,frame);
            }
        """
        val fragment = """
            precision highp float;
            uniform sampler2D sheet;
            uniform vec4 cell;
            uniform vec3 playback;
            varying vec4 shade;
            varying vec2 style;
            varying float pointRadius;
            void main() {
                vec2 d = gl_PointCoord * 2.0 - 1.0;
                if (playback.x < -.5) {
                    float r2 = dot(d,d);
                    if (playback.x < -1.5) {
                        float ray = exp(-abs(d.x*d.y)*156.)*(1.-smoothstep(.0,.84,r2));
                        gl_FragColor = vec4(shade.rgb,shade.a*(.48*ray+exp(-22.*r2)));
                        return;
                    }
                    float shape = exp(-7.0*r2) + .22*exp(-2.5*r2)*(1.0-smoothstep(.7,1.0,r2));
                    gl_FragColor = vec4(shade.rgb,shade.a*shape);
                    return;
                }
                if (style.x < -2.5) {
                    float rr = dot(d,d)*pointRadius*pointRadius;
                    gl_FragColor = vec4(mix(shade.rgb,vec3(1.),.27),shade.a*exp(-rr*1.15));
                    return;
                }
                if (style.x > 2.5) {
                    vec2 px = d*pointRadius;
                    float head = exp(-dot(px,px)/(.46+1.32*style.y*style.y));
                    gl_FragColor = vec4(shade.rgb,shade.a*head);
                    return;
                }
                if (playback.x > 0.5) {
                    float idx = mod(floor(style.y),cell.w);
                    vec2 origin = vec2(mod(idx,cell.z),floor(idx/cell.z));
                    vec2 p = vec2(d.x*playback.z,d.y*playback.y);
                    if (abs(p.y)>1.0 || abs(p.x)>1.0) discard;
                    vec2 texel = (origin + .5 + .497*p)*cell.xy;
                    gl_FragColor = texture2D(sheet,texel)*shade;
                    return;
                }
                float l = dot(d, d);
                if (style.x > 1.5) {
                    // Procedural gull silhouette with flapping outer wings and a tapered body.
                    float u = abs(d.x);
                    float beat = sin(style.y*4.8);
                    float wing = -.30*sin(3.14159*u)+beat*.30*u;
                    float edge = .04+.095*(1.0-u);
                    float cover = (1.0-smoothstep(edge*.5,edge+.075,abs(d.y-wing)))*
                        (1.0-smoothstep(.82,1.0,u));
                    gl_FragColor = vec4(shade.rgb,shade.a*cover);
                    return;
                }
                if (style.x > 0.5) {
                    float v = dot(d,vec2(cos(style.y),sin(style.y)));
                    l += 4.0 * v * v;
                }
                float falloff = style.x < .5 ? exp(-6.5*l) : 1.0-smoothstep(0.0,1.0,l);
                gl_FragColor = vec4(shade.rgb,shade.a * falloff);
            }
        """
        try {
            program = SceneProgram.link(vertex,fragment)
        } catch (error: IllegalStateException) {
            release()
            android.util.Log.w("ShanyeScene","Particle shader unavailable",error)
            return
        }
        listOf("spawn","flow","color","motion").forEachIndexed { i, name -> attributes[i] = GL.glGetAttribLocation(program,name) }
        if (emitters.any { it.style == 3 }) trails.prepare()
        audioLevel = GL.glGetUniformLocation(program,"audioLevel")
        sprite = GL.glGetUniformLocation(program,"sheet")
        cell = GL.glGetUniformLocation(program,"cell")
        playback = GL.glGetUniformLocation(program,"playback")
        offset = GL.glGetUniformLocation(program,"offset")
        glow = GL.glGetUniformLocation(program,"glow")
        animation = GL.glGetUniformLocation(program,"animation")
        physics = GL.glGetUniformLocation(program,"physics")
        clock = GL.glGetUniformLocation(program,"clock")
        viewport = GL.glGetUniformLocation(program,"viewport")
    }

    val activeEmitters get() = batches.map { it.emitter }
    var visibleBatches = 0
        private set
    fun begin(input: SpectrumBars, fresh: Boolean) {
        cursor = 0
        visibleBatches = 0
        spectrum = if (fresh) input else null
    }

    fun hasBefore(order: Int) = cursor < batches.size && batches[cursor].emitter.order < order

    fun drawBefore(order: Int, t: Float, zoom: Float, w: Int, h: Int, x: Float, y: Float, hour: Float, props: JSONObject) {
        if (!hasBefore(order)) return
        val data = buf ?: return
        GL.glUseProgram(program)
        GL.glActiveTexture(GL.GL_TEXTURE0)
        GL.glUniform1i(sprite,0)
        GL.glUniform3f(offset,x,y,0f)
        GL.glUniform3f(viewport,2f*zoom/w,2f*zoom/h,zoom)
        for (i in attributes.indices) {
            data.position(i*4)
            GL.glEnableVertexAttribArray(attributes[i])
            GL.glVertexAttribPointer(attributes[i],4,GL.GL_FLOAT,false,64,data)
        }
        while (hasBefore(order)) {
            val batch = batches[cursor++]
            val e = batch.emitter
            if (e.gates.any { !it.matches(props) } || e.alphaWindow?.active(hour) == true || e.switches.any { !props.optBoolean(it,true) }) continue
            GL.glBlendFuncSeparate(GL.GL_SRC_ALPHA,if (e.additive) GL.GL_ONE else GL.GL_ONE_MINUS_SRC_ALPHA,
                GL.GL_ONE,GL.GL_ONE_MINUS_SRC_ALPHA)
            val level = e.audioBand?.let { spectrum?.modulation(it,true) ?: 0f } ?: 1f
            if (level <= .005f) continue
            GL.glUniform1f(audioLevel,sqrt(level))
            visibleBatches++
            GL.glUniform3f(animation,e.sizeEnd,e.frequencyAlpha,e.alphaFloor)
            val g = batch.grid
            GL.glBindTexture(GL.GL_TEXTURE_2D,batch.texture)
            GL.glUniform4f(cell,g.u,g.v,g.columns.toFloat(),g.count.toFloat())
            GL.glUniform4f(physics,e.gx,e.gy,e.drag,when {
                e.bokeh -> e.alphaCeiling
                e.flight != null -> batch.pool?.glide ?: 0f
                else -> e.trail
            })
            val fps = when {
                e.randomFrame && g.count > 1 -> -1f
                g.count > 1 && e.sequenceFps > 0f -> e.sequenceFps
                else -> g.fps
            }
            if (e.burst != null) GL.glUniform3f(clock,t+e.warmUp+(e.seed and 7)*.54f,
                e.life+e.burst.life*.76f,e.life)
            else {
                val pace = when { e.bokeh -> .76f; e.style == 3 -> .64f; else -> 1f }
                val time = t*pace+e.warmUp
                batch.pool?.update(data,batch.first,time)
                if (e.style == 3) {
                    trails.draw(data,batch.first,e,time,zoom,w,h,x,y)
                    GL.glUseProgram(program)
                }
                GL.glUniform3f(clock,time,e.count/e.rate,fps)
            }
            if (e.halo != null) {
                GL.glBlendFuncSeparate(GL.GL_SRC_ALPHA,GL.GL_ONE,GL.GL_ONE,GL.GL_ONE_MINUS_SRC_ALPHA)
                drawHalo(e.halo,batch)
                for (index in e.extraHalos.indices) drawHalo(e.extraHalos[index],batch)
                if (!e.additive) GL.glBlendFuncSeparate(GL.GL_SRC_ALPHA,GL.GL_ONE_MINUS_SRC_ALPHA,
                    GL.GL_ONE,GL.GL_ONE_MINUS_SRC_ALPHA)
            }
            GL.glUniform4f(glow,0f,0f,1f,0f)
            GL.glUniform3f(playback,if (batch.texture == 0) 0f else 1f,
                maxOf(g.aspect,1f),maxOf(1f/g.aspect,1f)*(if (e.flip) -1f else 1f))
            GL.glDrawArrays(GL.GL_POINTS,batch.first,batch.size)
        }
        GL.glBindTexture(GL.GL_TEXTURE_2D,0)
        for (i in attributes) GL.glDisableVertexAttribArray(i)
    }

    private fun drawHalo(h: Halo, batch: Batch) {
        GL.glUniform3f(playback,if (h.shine) -2f else -1f,1f,1f)
        GL.glUniform4f(glow,h.radius,h.opacity,h.life,when { !h.follow -> 0f; h.shine -> 2f; else -> 1f })
        GL.glDrawArrays(GL.GL_POINTS,batch.first,batch.size)
    }

    fun release() {
        trails.release()
        spectrum = null
        if (program != 0) GL.glDeleteProgram(program)
        program = 0
        batches.clear()
        buf = null
        count = 0
    }

    companion object {
        // Bounded, non-recursive child passes share the parent birth and position.
        fun halos(particle: JSONObject, pack: SceneArchive): List<Halo> {
            val children = particle.optJSONArray("children") ?: return emptyList()
            val result = mutableListOf<Halo>()
            for (i in 0 until minOf(8,children.length())) {
                val child = children.optJSONObject(i) ?: continue
                val path = SceneArchive.normal(child.optString("name"))
                val type = child.optString("type")
                if (!path.startsWith("particles/") || !path.endsWith(".json") ||
                    ("glow" !in path && "halo" !in path && "shine" !in path) || (type != "eventfollow" && type != "eventspawn")) continue
                val data = runCatching { pack.json(path) }.getOrNull() ?: continue
                val init = data.optJSONArray("initializer") ?: continue
                var radius = 0f
                var alpha = .5f
                var life = 1f
                for (j in 0 until minOf(32,init.length())) {
                    val range = init.optJSONObject(j) ?: continue
                    val value = range.optDouble("max").toFloat().takeIf { it.isFinite() } ?: continue
                    when (range.optString("name")) {
                        "sizerandom" -> radius = value.coerceIn(0f,512f)
                        "alpharandom" -> alpha = value.coerceIn(0f,1f)
                        "lifetimerandom" -> life = value.coerceIn(.1f,60f)
                    }
                }
                if (radius > 0f && child.optDouble("probability",1.0) > 0) {
                    val scale = child.optString("scale").substringBefore(' ').toFloatOrNull()
                        ?.takeIf { it.isFinite() }?.let { abs(it).coerceAtMost(4f) } ?: 1f
                    if (scale > 0f) result += Halo(min(512f,radius*scale),alpha,life,type == "eventfollow","shine" in path)
                    if (result.size >= 3) break
                }
            }
            return result
        }

        // Only one generation is read. Event chains in an archive cannot recursively spawn work.
        fun burst(particle: JSONObject, pack: SceneArchive): Burst? {
            val children = particle.optJSONArray("children") ?: return null
            for (i in 0 until minOf(8,children.length())) {
                val child = children.optJSONObject(i) ?: continue
                if (child.optString("type") != "eventdeath" || child.optDouble("probability",1.0) <= 0) continue
                val src = pack.json(child.optString("name")) ?: continue
                val launch = src.optJSONArray("emitter")?.optJSONObject(0) ?: continue
                val count = launch.optInt("instantaneous")
                if (count < 2 || launch.optString("name") != "sphererandom") continue
                fun config(array: String, key: String): JSONObject {
                    val list = src.optJSONArray(array)
                    for (j in 0 until minOf(32,list?.length() ?: 0)) {
                        val obj = list?.optJSONObject(j) ?: continue
                        if (obj.optString("name") == key) return obj
                    }
                    return JSONObject()
                }
                fun JSONObject.f(k: String, d: Float) = optString(k).toFloatOrNull()?.takeIf { it.isFinite() } ?: d
                val motion = config("operator","movement")
                val gravity = motion.optString("gravity").split(' ',limit=3).getOrNull(1)?.toFloatOrNull()
                return Burst(count.coerceAtMost(384),launch.f("speedmax",500f).coerceIn(1f,3000f),
                    (gravity?.takeIf { it.isFinite() } ?: -100f).coerceIn(-2000f,2000f),
                    motion.f("drag",1f).coerceIn(.1f,10f),config("initializer","lifetimerandom").f("max",2f).coerceIn(.4f,4f))
            }
            return null
        }
        fun parse(node: JSONObject, particle: JSONObject, index: Int = 0, sheet: String? = null,
                  order: Int = 0, additive: Boolean = false, halos: List<Halo> = emptyList(),
                  switches: List<String> = emptyList(), burst: Burst? = null): Emitter? {
            val name = (node.optString("particle")+" "+particle.optString("material")+" "+sheet.orEmpty()).lowercase()
            val leaf = "leav" in name || "leaf" in name
            val bird = "bird" in name || "鸟" in name
            val butterfly = "butterfl" in name && sheet != null
            val smoke = "smoke" in name
            if (burst == null && !smoke && !bird && !leaf && !butterfly && listOf("halo","star","spark","dust","firefl","glow","snow","meteor","shooting").none { it in name }) return null
            val shooting = "shooting" in name || "meteor" in name ||
                particle.optJSONArray("renderer")?.optJSONObject(0)?.optString("name") == "ropetrail" && "star" in name
            val emitter = particle.optJSONArray("emitter")?.optJSONObject(index) ?: return null
            val over = node.optJSONObject("instanceoverride") ?: JSONObject()
            val options = mutableMapOf<String,JSONObject>()
            val array = particle.optJSONArray("initializer")
            for (i in 0 until minOf(32,array?.length() ?: 0)) {
                val opt = array?.optJSONObject(i) ?: continue
                options[opt.optString("name")] = opt
            }
            fun JSONObject.number(k: String, d: Float) = (optJSONObject(k)?.opt("value") ?: opt(k))
                ?.toString()?.toFloatOrNull()?.takeIf { it.isFinite() } ?: d
            fun JSONObject.vec(k: String, d: Float): FloatArray {
                val v = (optJSONObject(k)?.optString("value") ?: optString(k)).trim().split(' ',limit=4)
                return FloatArray(3) { v.getOrNull(it)?.toFloatOrNull()?.takeIf { n -> n.isFinite() } ?: d }
            }
            val operators = particle.optJSONArray("operator")
            for (i in 0 until minOf(32,operators?.length() ?: 0)) {
                val op = operators?.optJSONObject(i) ?: continue
                options[op.optString("name")] = op
            }
            val pos = node.vec("origin",0f)
            val scale = node.vec("scale",1f)
            val extent = emitter.vec("distancemax",emitter.number("distancemax",100f))
            val life = ((options["lifetimerandom"]?.number("max",4f) ?: 4f) * over.number("lifetime",1f)).coerceIn(.4f,if (bird) 180f else 60f)
            val starName = node.optString("name").lowercase()
            val bokeh = !shooting && !bird && !butterfly && !leaf && burst == null &&
                ("bokeh" in starName || "光斑" in starName || "bokeh" in name)
            // A missing meteor rate uses a sparse population. A pool limit is not an emission target.
            // Explicit rates, including zero, still take precedence.
            val fallbackRate = if (shooting && particle.has("maxcount"))
                (particle.number("maxcount",1f)/life).coerceIn(1f,2.2f) else if (bokeh) 2f else 1f
            val rate = (emitter.number("rate",fallbackRate)*over.number("rate",1f)).coerceIn(0f,2000f)
            if (rate <= 0f) return null
            val maxPoints = if (bird || butterfly || leaf || shooting) 160 else 960
            val n = minOf(ceil(rate*life),particle.number("maxcount",32f)*over.number("count",1f)).toInt()
                .coerceIn(0,maxPoints)
            val directions = emitter.vec("directions",1f)
            val window = SceneGraph.timeWindow(over.optJSONObject("alpha")?.optString("script").orEmpty())
            val velocity = options["velocityrandom"]?.vec("min",0f) ?: FloatArray(3)
            val upper = options["velocityrandom"]?.vec("max",0f) ?: velocity.copyOf()
            val speed = over.number("speed",1f).coerceIn(-10f,10f)
            val size = options["sizerandom"]?.number("max",6f) ?: 6f
            val flight = if (bird && !shooting && burst == null) {
                val impulse = emitter.number("speedmax",0f).coerceIn(0f,2000f)
                Flight(node.optString("particle")+"#"+index,abs(speed),scale[1],
                    impulse*scale[0]*directions[0],impulse*scale[1]*directions[1],
                    (size*scale[1]*directions[1]*.7f).coerceIn(-80f,80f))
            } else null
            val velocityScale = if (flight == null) speed else sign(speed)
            val offset = emitter.vec("origin",0f)
            val rgb = options["colorrandom"]?.vec("max",255f) ?: FloatArray(3) { 255f }
            for (k in rgb.indices) rgb[k] = (rgb[k]/255f).coerceIn(0f,1f)
            val fade = options["alphafade"]
            val oscillate = options["oscillateposition"]
            val style = if (burst != null) 4 else if (shooting) 3 else if (bird || butterfly) 2 else if (leaf) 1 else 0
            val randomAlpha = options["alpharandom"]
            val alphaWave = options["oscillatealpha"]
            // Keep the star treatment local to stationary sky emitters. A point texture is also
            // used by many other particles, including sparks, fireflies and lens bokeh.
            val wind = options["turbulence"]
            val wander = if (style == 0 && ("firefl" in starName || "萤火" in starName || "firefl" in name))
                ((wind?.number("speedmax",0f) ?: 0f)*.30f*abs(scale[0])).coerceIn(0f,160f) else 0f
            val twinkle = !bokeh && wander == 0f && style == 0 && alphaWave != null && "velocityrandom" !in options &&
                "oscillateposition" !in options && "turbulentvelocityrandom" !in options &&
                ("star" in starName || "星" in starName || "star" in name && "firefl" !in starName)
            val gravity = options["movement"]?.vec("gravity",0f) ?: FloatArray(3)
            val renderer = particle.optJSONArray("renderer")?.optJSONObject(0)
            val tint = if (over.has("colorn")) over.vec("colorn",1f) else if (bird && sheet == null) FloatArray(3) { .1f } else rgb
            val angle = node.vec("angles",0f)[2]
            val co = cos(angle)
            val si = sin(angle)
            val ox = offset[0]*scale[0]
            val oy = offset[1]*scale[1]
            val gx = gravity[0]*scale[0]
            val gy = gravity[1]*scale[1]
            val minLife = options["lifetimerandom"]?.number("min",Float.NaN)?.takeIf { it.isFinite() }
                ?.times(over.number("lifetime",1f))
                ?.coerceIn(.4f,life) ?: life
            val soft = if (bird && fade == null) .005f else .15f
            val haloSize = (abs(scale[0])*over.number("size",1f)*.46f).coerceIn(.01f,1.5f)
            val turbulence = options["turbulentvelocityrandom"]
            if (smoke && turbulence != null && "velocityrandom" !in options) {
                val drift = turbulence.number("speedmax",50f).coerceIn(1f,500f)
                velocity[0] = -drift*.12f
                velocity[1] = drift*.35f
                upper[0] = drift*.12f
                upper[1] = drift*.55f
            }
            val lights = halos.map { h ->
                val strength = when {
                    h.shine -> .43f
                    h.follow && (shooting || wander > 0f) -> .32f
                    h.follow -> .19f
                    else -> .37f
                }
                h.copy(radius=h.radius*haloSize,opacity=h.opacity*strength)
            }
            val audioBand = if (emitter.optInt("audioprocessingmode") == 3) {
                val bounds = emitter.vec("audioprocessingbounds",0f)
                val low = emitter.optInt("audioprocessingfrequencystart",0).coerceIn(0,63)
                val high = emitter.optInt("audioprocessingfrequencyend",63).coerceIn(low,63)
                SceneEffect.Pulse(low,high,1f,emitter.number("audioprocessingexponent",1f).coerceIn(.1f,8f),
                    bounds[0],if (emitter.has("audioprocessingbounds")) bounds[1] else 1f)
            } else null
            return Emitter(pos[0]+ox*co-oy*si,pos[1]+ox*si+oy*co,
                extent[0]*scale[0]*directions[0],extent[1]*scale[1]*directions[1],
                velocity[0]*scale[0]*velocityScale,velocity[1]*scale[1]*velocityScale,life,
                (size*abs(scale[0])*over.number("size",1f)).coerceIn(1f,if (bird || sheet != null) 512f else 24f),burst?.count ?: n,tint,
                over.number("alpha",1f).coerceIn(0f,if (additive) 1.6f else 1f),style,node.optInt("id")+index,
                upper[0]*scale[0]*velocityScale,upper[1]*scale[1]*velocityScale,
                fade?.number("fadeintime",.15f)?.coerceIn(.001f,.5f) ?: soft,
                fade?.number("fadeouttime",.85f)?.coerceIn(.5f,.999f) ?: (1f-soft),
                oscillate?.number("frequencymax",0f)?.coerceIn(0f,10f) ?: 0f,
                oscillate?.number("scalemax",0f)?.coerceIn(-200f,200f) ?: 0f,
                rate.coerceAtLeast(.001f),particle.number("starttime",0f).coerceIn(0f,120f),window,
                if (burst != null) null else sheet,scale[0] < 0f,
                // Meteor launch direction is local, its subsequent gravity vector is in world space.
                if (shooting) gravity[0] else gx*co-gy*si,if (shooting) gravity[1] else gx*si+gy*co,
                options["movement"]?.number("drag",0f)?.coerceIn(0f,10f) ?: 0f,
                renderer?.number("length",.3f)?.coerceIn(.05f,6f) ?: .3f,order,additive,
                options["sizechange"]?.number("endvalue",1f)?.coerceIn(0f,4f) ?: 1f,
                randomAlpha?.number("min",1f)?.coerceIn(0f,1f) ?: 1f,
                randomAlpha?.number("max",1f)?.coerceIn(0f,1f) ?: 1f,
                alphaWave?.number("frequencymax",0f)?.coerceIn(0f,30f) ?: 0f,
                alphaWave?.number("scalemin",0f)?.coerceIn(0f,1f) ?: 0f,
                ((options["sizerandom"]?.number("min",size) ?: size)/size.coerceAtLeast(.001f)).coerceIn(0f,1f),
                angle,minLife,lights.firstOrNull(),
                if (particle.optString("animationmode") == "sequence")
                    particle.number("sequencemultiplier",0f).coerceIn(0f,120f) else 0f,emitter.optString("name")=="sphererandom",switches,burst=burst,
                extraHalos=lights.drop(1),audioBand=audioBand,randomFrame=particle.optString("animationmode")=="randomframe",
                twinkle=twinkle,minHz=alphaWave?.number("frequencymin",0f)?.coerceIn(0f,30f) ?: 0f,
                wander=wander,wanderRate=wind?.number("timescale",1f)?.coerceIn(0f,4f) ?: 1f,
                flight=flight,bokeh=bokeh,alphaCeiling=alphaWave?.number("scalemax",1f)?.coerceIn(0f,1f) ?: 1f)
        }
    }
}
