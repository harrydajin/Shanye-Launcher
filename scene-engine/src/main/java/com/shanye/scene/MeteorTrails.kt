package com.shanye.scene

import android.opengl.GLES30 as GL
import java.nio.FloatBuffer

/** A narrow strip follows sampled positions along each flight. The fragment cost is
 * proportional to the visible ribbon, even when the tail spans most of the display. */
internal class MeteorTrails {
    private val vao = IntArray(1)
    private val vbo = IntArray(1)
    private var program = 0
    private var viewport = 0
    private var origin = 0
    private var physics = 0

    fun prepare() {
        try {
            program = SceneProgram.link("""#version 300 es
                layout(location=0) in vec4 spawn;
                layout(location=1) in vec4 flow;
                layout(location=2) in vec4 tint;
                layout(location=3) in vec4 motion;
                uniform vec4 viewport;
                uniform vec2 origin;
                uniform vec4 physics;
                out vec4 shade;
                out vec3 shape;
                void main() {
                    float t = viewport.w-spawn.w;
                    if (t < 0. || t >= spawn.z) {
                        gl_Position = vec4(2.,2.,0.,1.);
                        shade = vec4(0.);
                        shape = vec3(0.);
                        return;
                    }
                    float age = t/spawn.z;
                    float u = float(gl_VertexID/2)/12.;
                    float side = float(gl_VertexID%2)*2.-1.;
                    float duration = min(t,physics.w*motion.z*.68);
                    float sampleTime = t-u*duration;
                    float k = physics.z;
                    float s = k > .001 ? (1.-exp(-k*sampleTime))/k : sampleTime;
                    float fall = k > .001 ? (sampleTime-s)/k : .5*sampleTime*sampleTime;
                    vec2 pos = spawn.xy+flow.xy*s+physics.xy*fall;
                    vec2 v = flow.xy*(1.-k*s)+physics.xy*s;
                    vec2 normal = vec2(-v.y,v.x)/max(length(v),.001);
                    gl_Position = vec4((pos+origin+normal*(side*1.55/viewport.z))*viewport.xy,0.,1.);
                    float light = smoothstep(0.,motion.x,age)*(1.-smoothstep(motion.y,1.,age));
                    light *= .66+.34*sin(3.14159*pow(age,.65+motion.w));
                    float width = clamp(.26+flow.z*viewport.z*(.018+.073*motion.w),.32,.85);
                    shape = vec3(u,side*1.55,mix(width,.16,u));
                    shade = vec4(tint.rgb,tint.a*light);
                }
            ""","""#version 300 es
                precision highp float;
                in vec4 shade;
                in vec3 shape;
                out vec4 outputColor;
                void main() {
                    float core = 1.-smoothstep(0.,shape.z+.42,abs(shape.y));
                    float taper = (1.-shape.x)*(1.-shape.x*.38);
                    outputColor = vec4(shade.rgb,shade.a*core*taper);
                }
            """)
            viewport = GL.glGetUniformLocation(program,"viewport")
            origin = GL.glGetUniformLocation(program,"origin")
            physics = GL.glGetUniformLocation(program,"physics")
            GL.glGenVertexArrays(1,vao,0)
            GL.glGenBuffers(1,vbo,0)
            check(vao[0] != 0 && vbo[0] != 0)
            GL.glBindVertexArray(vao[0])
            GL.glBindBuffer(GL.GL_ARRAY_BUFFER,vbo[0])
            for (i in 0..3) {
                GL.glEnableVertexAttribArray(i)
                GL.glVertexAttribPointer(i,4,GL.GL_FLOAT,false,64,16*i)
                GL.glVertexAttribDivisor(i,1)
            }
        } catch (error: IllegalStateException) {
            release()
            android.util.Log.w("ShanyeScene","Trails unavailable",error)
        } finally {
            GL.glBindBuffer(GL.GL_ARRAY_BUFFER,0)
            GL.glBindVertexArray(0)
        }
    }

    fun draw(data: FloatBuffer, first: Int, e: SceneParticles.Emitter, time: Float,
             zoom: Float, w: Int, h: Int, x: Float, y: Float) {
        if (program == 0) return
        GL.glUseProgram(program)
        GL.glUniform4f(viewport,2f*zoom/w,2f*zoom/h,zoom,time)
        GL.glUniform2f(origin,x,y)
        GL.glUniform4f(physics,e.gx,e.gy,e.drag,e.trail)
        GL.glBindVertexArray(vao[0])
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER,vbo[0])
        data.position(first*16)
        GL.glBufferData(GL.GL_ARRAY_BUFFER,e.count*64,data,GL.GL_STREAM_DRAW)
        GL.glDrawArraysInstanced(GL.GL_TRIANGLE_STRIP,0,26,e.count)
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER,0)
        GL.glBindVertexArray(0)
    }

    fun release() {
        if (vao[0] != 0) GL.glDeleteVertexArrays(1,vao,0)
        if (vbo[0] != 0) GL.glDeleteBuffers(1,vbo,0)
        if (program != 0) GL.glDeleteProgram(program)
        vao[0] = 0
        vbo[0] = 0
        program = 0
    }
}
