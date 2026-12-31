package com.shanye.scene

import android.opengl.GLES30 as GL

internal object SceneProgram {
    fun link(vertex: String, fragment: String): Int {
        val program = GL.glCreateProgram()
        check(program != 0)
        fun compile(type: Int, code: String) {
            val id = GL.glCreateShader(type)
            check(id != 0)
            try {
                GL.glShaderSource(id, code)
                GL.glCompileShader(id)
                val result = IntArray(1)
                GL.glGetShaderiv(id, GL.GL_COMPILE_STATUS, result, 0)
                check(result[0] == 1) { GL.glGetShaderInfoLog(id) }
                GL.glAttachShader(program,id)
            } finally { GL.glDeleteShader(id) }
        }
        try {
            compile(GL.GL_VERTEX_SHADER,vertex)
            compile(GL.GL_FRAGMENT_SHADER,fragment)
            GL.glLinkProgram(program)
            val status = IntArray(1)
            GL.glGetProgramiv(program,GL.GL_LINK_STATUS,status,0)
            check(status[0] == 1) { GL.glGetProgramInfoLog(program) }
            return program
        } catch (error: Throwable) {
            GL.glDeleteProgram(program)
            throw error
        }
    }
}
