package com.hereliesaz.graffitixr.feature.ar.rendering

import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.nio.FloatBuffer
import org.junit.Test

class BackgroundRendererRetryTest {

    @Test
    fun `a transform rejected after an earlier success is retried on the next frame`() {
        val renderer = BackgroundRenderer()
        // What createOnGlThread would leave behind, without a GL context.
        fun field(name: String) = BackgroundRenderer::class.java.getDeclaredField(name).apply { isAccessible = true }
        field("backgroundProgram").setInt(renderer, 1)
        for (name in listOf("quadVertices", "quadTexCoordTransformed")) {
            field(name).set(renderer, java.nio.ByteBuffer.allocateDirect(32).asFloatBuffer())
        }
        var sane = true
        var changed = false
        val frame = mockk<Frame>(relaxed = true) {
            every { hasDisplayGeometryChanged() } answers { changed }
            every {
                transformCoordinates2d(any<Coordinates2d>(), any<FloatBuffer>(), any<Coordinates2d>(), any<FloatBuffer>())
            } answers {
                val out = arg<FloatBuffer>(3)
                val uv = if (sane) floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f) else FloatArray(8)
                for (i in 0 until 8) out.put(i, uv[i])
            }
        }
        renderer.draw(frame) // accepted
        changed = true
        sane = false
        renderer.draw(frame) // a rotation whose transform is rejected
        changed = false
        renderer.draw(frame) // must try again

        verify(exactly = 3) {
            frame.transformCoordinates2d(any<Coordinates2d>(), any<FloatBuffer>(), any<Coordinates2d>(), any<FloatBuffer>())
        }
    }
}
