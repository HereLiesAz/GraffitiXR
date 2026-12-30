package com.hereliesaz.graffitixr.common.util

import android.opengl.EGL14
import android.opengl.GLES20

/** What the device's GPU can hold. */
object GpuLimits {
    /**
     * The longest texture side, asked once on a throwaway context (call off the main thread, not a GL
     * thread). 2048, which every device manages, when it cannot be asked.
     */
    val maxTextureSize: Int by lazy { runCatching { query() }.getOrNull()?.takeIf { it > 0 } ?: FALLBACK }

    private const val FALLBACK = 2048

    private fun query(): Int {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) return FALLBACK
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val count = IntArray(1)
        val wanted = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE,
        )
        if (!EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, count, 0) || count[0] == 0) return FALLBACK
        val context = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
        )
        val surface = EGL14.eglCreatePbufferSurface(
            display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0,
        )
        return try {
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return FALLBACK
            val size = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, size, 0)
            size[0]
        } finally {
            // The display is shared with the app's renderers, so it is not terminated.
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
        }
    }
}
