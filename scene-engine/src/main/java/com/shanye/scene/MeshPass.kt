package com.shanye.scene

import android.opengl.GLES30 as GL
import android.opengl.Matrix
import org.json.JSONObject

/** A separate depth attachment works even when the host wallpaper EGL config has no depth bits. */
internal class MeshPass(private val scene: SceneMesh, texture: (String?) -> Int) {
    private val maps = scene.parts.map { texture(it.map) }
    private val program = SceneProgram.link(VERTEX,FRAGMENT)
    private val buffers = IntArray(2)
    private val target = IntArray(1)
    private val output = IntArray(1)
    private val priorRead = IntArray(1)
    private val area = IntArray(4)
    private var width = 0
    private var height = 0
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)
    private val matrix = FloatArray(16)
    private val duration = scene.camera.sumOf { it.length.toDouble() }.toFloat()
    private fun loc(key: String) = GL.glGetUniformLocation(program,key)
    private val camera = loc("camera")
    private val world = loc("world")
    private val shading = loc("style")
    private val palette = loc("palette[0]")
    private val viewer = loc("viewer")
    private val sky = scene.parts.any { it.shader == "neongrid" }
    private val bones = loc("bones[0]")
    private val skin = loc("skin")
    val bytes get() = width*height*6

    private fun resize(w: Int,h: Int) {
        if (target[0] == 0) {
            GL.glGenFramebuffers(1,target,0)
            GL.glGenRenderbuffers(2,buffers,0)
        }
        GL.glBindFramebuffer(GL.GL_FRAMEBUFFER,target[0])
        if (width == w && height == h) return
        for (i in 0..1) {
            GL.glBindRenderbuffer(GL.GL_RENDERBUFFER,buffers[i])
            GL.glRenderbufferStorage(GL.GL_RENDERBUFFER,if (i==0) GL.GL_RGBA8 else GL.GL_DEPTH_COMPONENT16,w,h)
            GL.glFramebufferRenderbuffer(GL.GL_FRAMEBUFFER,if (i==0) GL.GL_COLOR_ATTACHMENT0 else GL.GL_DEPTH_ATTACHMENT,
                GL.GL_RENDERBUFFER,buffers[i])
        }
        GL.glBindRenderbuffer(GL.GL_RENDERBUFFER,0)
        check(GL.glCheckFramebufferStatus(GL.GL_FRAMEBUFFER) == GL.GL_FRAMEBUFFER_COMPLETE)
        width = w
        height = h
    }

    private fun transform(pose: SceneMesh.Pose) {
        pose.parent?.let { transform(it) }
        val p = pose.origin
        val s = pose.scale
        Matrix.translateM(matrix,0,p[0],p[1],p[2])
        val a = pose.angles
        Matrix.rotateM(matrix,0,a[2]*57.29578f,0f,0f,1f)
        Matrix.rotateM(matrix,0,a[1]*57.29578f,0f,1f,0f)
        Matrix.rotateM(matrix,0,a[0]*57.29578f,1f,0f,0f)
        Matrix.scaleM(matrix,0,s[0],s[1],s[2])
    }

    private fun project(time: Float, aspect: Float, dx: Float, dy: Float) {
        var local = time%duration
        var shot = scene.camera.last()
        for (s in scene.camera) {
            if (local < s.length) { shot = s; break }
            local -= s.length
        }
        val a = shot.keys.lastOrNull { it.time <= local } ?: shot.keys.first()
        val b = shot.keys.firstOrNull { it.time > local } ?: a
        val u = if (b.time <= a.time) 0f else ((local-a.time)/(b.time-a.time)).coerceIn(0f,1f)
        fun value(x: Float,y: Float) = x+(y-x)*u
        fun eye(k: Int) = value(a.eye[k],b.eye[k])
        fun target(k: Int) = value(a.center[k],b.center[k])
        fun up(k: Int) = value(a.up[k],b.up[k])
        Matrix.setLookAtM(view,0,eye(0)+dx,eye(1)+dy,eye(2),target(0),target(1),target(2),up(0),up(1),up(2))
        if (!view.all { it.isFinite() }) Matrix.setLookAtM(view,0,0f,0f,3f,0f,0f,0f,0f,1f,0f)
        GL.glUniform3f(viewer,eye(0)+dx,eye(1)+dy,eye(2))
        Matrix.perspectiveM(projection,0,52f,aspect,.02f,500f)
        Matrix.multiplyMM(vp,0,projection,0,view,0)
    }

    fun draw(w: Int,h: Int,t: Float,dx: Float,dy: Float,properties: JSONObject) {
        GL.glGetIntegerv(GL.GL_DRAW_FRAMEBUFFER_BINDING,output,0)
        GL.glGetIntegerv(GL.GL_READ_FRAMEBUFFER_BINDING,priorRead,0)
        GL.glGetIntegerv(GL.GL_VIEWPORT,area,0)
        try {
            val ratio = minOf(1f,2048f/maxOf(w,h))
            resize(maxOf(1,(w*ratio).toInt()),maxOf(1,(h*ratio).toInt()))
            GL.glViewport(0,0,width,height)
            GL.glDepthMask(true)
            GL.glEnable(GL.GL_DEPTH_TEST)
            GL.glDepthFunc(GL.GL_LEQUAL)
            GL.glClear(GL.GL_COLOR_BUFFER_BIT or GL.GL_DEPTH_BUFFER_BIT)
            GL.glUseProgram(program)
            GL.glActiveTexture(GL.GL_TEXTURE0)
            GL.glBindBuffer(GL.GL_ELEMENT_ARRAY_BUFFER,0)
            GL.glBlendFuncSeparate(GL.GL_SRC_ALPHA,GL.GL_ONE_MINUS_SRC_ALPHA,GL.GL_ONE,GL.GL_ONE_MINUS_SRC_ALPHA)
            project(t,w.toFloat()/h,dx*.09f,dy*.09f)
            GL.glUniformMatrix4fv(camera,1,false,vp,0)
            GL.glUniform3fv(palette,9,scene.palette,0)
            if (sky) {
                GL.glUniform3f(shading,8f,0f,t)
                GL.glDepthMask(false)
                GL.glDrawArrays(GL.GL_TRIANGLES,0,3)
            }
            for (i in 0..2) GL.glEnableVertexAttribArray(i)
            scene.parts.forEachIndexed { i,part ->
                if (part.gates.any { !it.matches(properties) }) return@forEachIndexed
                Matrix.setIdentityM(matrix,0)
                transform(part.pose)
                GL.glUniformMatrix4fv(world,1,false,matrix,0)
                val rig = part.rig
                GL.glUniform1i(skin,if (rig == null) 0 else 1)
                if (rig != null) {
                    val sampled = rig.sample(t)
                    GL.glUniformMatrix4fv(bones,sampled.size/16,false,sampled,0)
                    GL.glEnableVertexAttribArray(3)
                    GL.glVertexAttribPointer(3,3,GL.GL_FLOAT,false,12,rig.weights)
                } else GL.glDisableVertexAttribArray(3)
                val type = when (part.shader) {
                    "neonsun" -> 1f
                    "neongrid" -> 2f
                    "dome" -> 3f
                    "grid" -> 4f
                    "shadow" -> 5f
                    "glass" -> 6f
                    "paint" -> 7f
                    else -> 0f
                }
                GL.glUniform3f(shading,type,if (maps[i] == 0) 0f else 1f,t)
                GL.glBindTexture(GL.GL_TEXTURE_2D,maps[i])
                GL.glDepthMask(type != 3f && type != 5f && type != 6f)
                for (k in 0..2) {
                    part.data.position(k*3)
                    GL.glVertexAttribPointer(k,if (k == 2) 2 else 3,GL.GL_FLOAT,false,32,part.data)
                }
                GL.glDrawElements(GL.GL_TRIANGLES,part.indices.limit(),GL.GL_UNSIGNED_SHORT,part.indices)
            }
            GL.glBindFramebuffer(GL.GL_DRAW_FRAMEBUFFER,output[0])
            GL.glBlitFramebuffer(0,0,width,height,area[0],area[1],area[0]+w,area[1]+h,GL.GL_COLOR_BUFFER_BIT,GL.GL_LINEAR)
        } finally {
            for (i in 0..3) GL.glDisableVertexAttribArray(i)
            GL.glDepthMask(true)
            GL.glDisable(GL.GL_DEPTH_TEST)
            GL.glBindFramebuffer(GL.GL_READ_FRAMEBUFFER,priorRead[0])
            GL.glBindFramebuffer(GL.GL_DRAW_FRAMEBUFFER,output[0])
            GL.glViewport(area[0],area[1],area[2],area[3])
        }
    }

    fun release() {
        GL.glDeleteRenderbuffers(2,buffers,0)
        GL.glDeleteFramebuffers(1,target,0)
        GL.glDeleteProgram(program)
    }

    companion object {
        private const val VERTEX = """#version 300 es
        layout(location=0) in vec3 position;
        layout(location=1) in vec3 normal;
        layout(location=2) in vec2 uv;
        layout(location=3) in vec3 joints;
        uniform mat4 camera,world,bones[24];
        uniform bool skin;
        out vec2 st;
        out vec3 n,positionWorld;
        uniform vec3 style;
        void main() {
            if (style.x==8.) {
                st=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));
                gl_Position=vec4(2.*st-1.,.999,1.);
                n=positionWorld=vec3(0.,1.,0.);
                return;
            }
            mat4 model=world;
            if(skin) model=world*(bones[int(joints.x)]*joints.z + bones[int(joints.y)]*(1.-joints.z));
            vec4 p=model*vec4(position,1.);
            n=normalize(mat3(model)*normal+vec3(.00001));
            st=uv;
            positionWorld=p.xyz;
            gl_Position=camera*p;
        }
        """
        private const val FRAGMENT = """#version 300 es
        precision highp float;
        uniform vec3 style;
        uniform sampler2D diffuse;
        in vec2 st;
        in vec3 n,positionWorld;
        uniform vec3 palette[9],viewer;
        out vec4 color;
        void main(){
            vec4 base=style.y>.5 ? texture(diffuse,clamp(st,0.,1.)) : vec4(.60,.72,.86,1.);
            float light=.38+.68*max(0.,dot(normalize(n),normalize(vec3(.4,1.,.65))));
            color=vec4(base.rgb*light,base.a);
            if(style.x==8.) {
                float lobe=exp(-5.5*abs(st.y-.43));
                float haze=exp(-6.*distance(st*vec2(1.8,1.),vec2(.9,.65)));
                color=vec4(palette[2]*.45+palette[5]*lobe+palette[1]*haze*.75,1.);
            }else if(style.x==1.){
                float r=length(st-.5);
                if(r>.5 || (st.y>.53 && fract(st.y*15.)<(st.y-.53)*.95)) discard;
                color=vec4(mix(palette[0],palette[1],st.y),1.);
            }else if(style.x==2. || style.x==4.){
                vec2 q=st*vec2(16.,22.);
                if(style.x==2.) q.y+=style.z*.8;
                vec2 distanceToLine=abs(fract(q+.5)-.5)/max(fwidth(q),vec2(.0001));
                float v=1.-smoothstep(.0,1.45,min(distanceToLine.x,distanceToLine.y));
                if(style.x==2.) {
                    float fog=smoothstep(.65,2.35,-positionWorld.z);
                    vec3 grid=mix(palette[3],palette[4],fog);
                    color=vec4(mix(mix(palette[2],grid,v),palette[5],fog*.82),1.);
                }else{
                    float fade=1.-smoothstep(2.1,3.,length(positionWorld.xz));
                    color=vec4(palette[8]*(.16+.085*v),fade);
                }
            }else if(style.x==3.) {
                float f=clamp(.48+.66*normalize(positionWorld-viewer).y,0.,1.);
                color=vec4(palette[8]*(.12+.82*f),1.);
            }else if(style.x==5.) color=vec4(0.,0.,0.,.36);
            else if(style.x==6. || style.x==7.) {
                vec3 eye=normalize(viewer-positionWorld);
                vec3 norm=normalize(n);
                float facing=abs(dot(eye,norm));
                float rim=pow(1.-clamp(facing,0.,1.),3.);
                vec3 env=reflect(-eye,norm);
                float sky=.5+.5*env.y;
                float strip=pow(max(0.,1.-abs(env.y-.76)),19.);
                if (style.x==6.) color=vec4(palette[8]*(.09+sky*sky*.49+rim*.18+strip*.42),.92);
                else {
                    float stripe=smoothstep(.18,.91,base.r);
                    vec3 paint=mix(palette[6],palette[7],stripe)*max(base.g,base.b);
                    color=vec4(paint*(.68*light+.16)+palette[8]*(.09*sky+.38*rim+.5*strip),1.);
                }
            }
            if(color.a<.015) discard;
        }
        """
    }
}
