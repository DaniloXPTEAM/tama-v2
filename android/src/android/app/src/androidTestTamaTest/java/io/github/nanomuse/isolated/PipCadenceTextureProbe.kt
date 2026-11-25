// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import android.graphics.Bitmap
import android.opengl.EGL14 as E
import android.opengl.EGLConfig
import android.opengl.GLES20 as G
import android.os.SystemClock
import java.nio.ByteBuffer

/** Explicit texture update control. Neither View/HWUI rendering nor a display swap runs here. */
internal fun probeCadenceTextureTransfer(frames: List<Bitmap>): String {
    val size = frames.first().width
    check(frames.all { it.width == size && it.height == size && it.rowBytes == size * 4 })
    val data = frames.map { frame ->
        ByteBuffer.allocateDirect(frame.byteCount).apply { frame.copyPixelsToBuffer(this); rewind() }
    }
    val display = E.eglGetDisplay(E.EGL_DEFAULT_DISPLAY)
    val version = IntArray(2)
    check(display != E.EGL_NO_DISPLAY && E.eglInitialize(display, version, 0, version, 1))
    try {
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val attrs = intArrayOf(
            E.EGL_SURFACE_TYPE, E.EGL_PBUFFER_BIT, E.EGL_RENDERABLE_TYPE, E.EGL_OPENGL_ES2_BIT,
            E.EGL_RED_SIZE, 8, E.EGL_GREEN_SIZE, 8, E.EGL_BLUE_SIZE, 8, E.EGL_ALPHA_SIZE, 8, E.EGL_NONE,
        )
        check(E.eglChooseConfig(display, attrs, 0, configs, 0, 1, count, 0) && count[0] == 1)
        val config = checkNotNull(configs[0])
        val context = E.eglCreateContext(display, config, E.EGL_NO_CONTEXT,
            intArrayOf(E.EGL_CONTEXT_CLIENT_VERSION, 2, E.EGL_NONE), 0)
        check(context != E.EGL_NO_CONTEXT)
        try {
            val surface = E.eglCreatePbufferSurface(display, config,
                intArrayOf(E.EGL_WIDTH, 1, E.EGL_HEIGHT, 1, E.EGL_NONE), 0)
            check(surface != E.EGL_NO_SURFACE)
            try {
                check(E.eglMakeCurrent(display, surface, surface, context))
                return measureCadenceTextureTransfers(data, size)
            } finally {
                E.eglMakeCurrent(display, E.EGL_NO_SURFACE, E.EGL_NO_SURFACE, E.EGL_NO_CONTEXT)
                E.eglDestroySurface(display, surface)
            }
        } finally {
            E.eglDestroyContext(display, context)
        }
    } finally {
        E.eglTerminate(display)
        E.eglReleaseThread()
    }
}

private fun measureCadenceTextureTransfers(data: List<ByteBuffer>, size: Int): String {
    // 45 resident textures and one already allocated destination for replacement. No allocation,
    // PNG decode, or direct-buffer creation during the timed transfer/bind/read steps.
    val textures = IntArray(data.size + 1)
    val fbo = IntArray(1)
    G.glGenTextures(textures.size, textures, 0)
    G.glGenFramebuffers(1, fbo, 0)
    try {
        for ((i, texture) in textures.withIndex()) {
            G.glBindTexture(G.GL_TEXTURE_2D, texture)
            G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_MIN_FILTER, G.GL_NEAREST)
            G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_MAG_FILTER, G.GL_NEAREST)
            G.glTexImage2D(G.GL_TEXTURE_2D, 0, G.GL_RGBA, size, size, 0, G.GL_RGBA, G.GL_UNSIGNED_BYTE, data.getOrNull(i))
        }
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, fbo[0])
        val pixel = ByteBuffer.allocateDirect(4)
        val expected = IntArray(data.size)
        val calls = Array(2) { mutableListOf<Long>() }
        val waits = Array(2) { mutableListOf<Long>() }
        val totals = Array(2) { mutableListOf<Long>() }
        fun apply(i: Int, upload: Boolean, collect: Boolean): Int {
            val tex = if (upload) textures.last() else textures[i]
            val started = SystemClock.elapsedRealtimeNanos()
            G.glBindTexture(G.GL_TEXTURE_2D, tex)
            if (upload) G.glTexSubImage2D(G.GL_TEXTURE_2D, 0, 0, 0, size, size, G.GL_RGBA, G.GL_UNSIGNED_BYTE, data[i])
            val issued = SystemClock.elapsedRealtimeNanos()
            G.glFramebufferTexture2D(G.GL_FRAMEBUFFER, G.GL_COLOR_ATTACHMENT0, G.GL_TEXTURE_2D, tex, 0)
            // Tiny identical read forces completion even on a backend that defers the upload.
            // FBO attach, read and driver synchronization remain in both control costs.
            G.glReadPixels(size / 2, 2 * size / 3, 1, 1, G.GL_RGBA, G.GL_UNSIGNED_BYTE, pixel)
            val ready = SystemClock.elapsedRealtimeNanos()
            check(G.glGetError() == G.GL_NO_ERROR)
            if (collect) {
                val mode = if (upload) 1 else 0
                calls[mode] += issued - started
                waits[mode] += ready - issued
                totals[mode] += ready - started
            }
            return pixel.getInt(0)
        }
        for (i in data.indices) expected[i] = apply(i, upload = false, collect = false)
        for (i in data.indices) check(apply(i, upload = true, collect = false) == expected[i])
        repeat(2) { round ->
            for (i in data.indices) for (upload in listOf(round != 0, round == 0)) {
                check(apply(i, upload, collect = true) == expected[i])
            }
        }
        return buildString {
            appendLine("\n[offscreen_gl_texture_no_swap]")
            appendLine("rgba_bytes=${size * size * 4} warm_read_matches=${data.size}")
            for ((i, name) in listOf("bind_resident", "subimage").withIndex()) {
                appendLine(stats("${name}_api", calls[i]))
                appendLine(stats("${name}_wait_read", waits[i]))
                appendLine(stats("${name}_total", totals[i]))
            }
        }
    } finally {
        G.glDeleteFramebuffers(1, fbo, 0)
        G.glDeleteTextures(textures.size, textures, 0)
    }
}
