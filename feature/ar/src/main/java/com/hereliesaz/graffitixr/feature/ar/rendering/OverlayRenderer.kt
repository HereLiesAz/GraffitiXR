package com.hereliesaz.graffitixr.feature.ar.rendering

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLUtils
import android.opengl.Matrix
import com.hereliesaz.graffitixr.common.util.LineHit
import com.hereliesaz.graffitixr.common.util.GlReleasable
import com.hereliesaz.graffitixr.design.rendering.ShaderUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer

/**
 * Renders the editor layer composite as a warped grid mesh locked to the AR anchor.
 * Supports both flat-quad and dense-mesh (Twindo-style) rendering.
 */
class OverlayRenderer(private val context: Context) : GlReleasable {

    private var program = 0
    private var positionHandle = 0
    private var texCoordHandle = 0
    private var weightHandle = 0
    private var mvpMatrixHandle = 0
    private var contentRotationHandle = 0
    private var textureHandle = 0

    private var borderProgram = 0
    private var borderPositionHandle = 0
    private var borderMvpMatrixHandle = 0
    private var borderVboId = 0

    private val textureIds = IntArray(1)
    var hasTexture = false
        private set

    private var vboId = 0
    private var iboId = 0
    private var indexCount = 0

    @Volatile private var halfW = QUAD_HALF_EXTENT
    @Volatile private var halfH = QUAD_HALF_EXTENT
    @Volatile private var meshDirty = true

    @Volatile private var borderHalfW = 0.5f
    @Volatile private var borderHalfH = 0.5f
    @Volatile private var borderDirty = true

    private val mvpMatrix = FloatArray(16)

    // Reusable buffers for dynamic mesh updates
    private var vertexBuffer: FloatBuffer? = null

    /**
     * Forget every GL object name WITHOUT deleting it. Called when the EGL context that owned them is
     * gone (GLSurfaceView recreates the context after `onPause`): the old names are meaningless in the
     * new context — deleting them could delete an unrelated object that reused the name — and
     * [hasTexture] must drop so [draw] does not sample an empty texture as "the artwork" (black quad).
     * The owner re-uploads the bitmap after [createOnGlThread].
     */
    fun onGlContextLost() {
        program = 0
        borderProgram = 0
        textureIds[0] = 0
        vboId = 0
        iboId = 0
        borderVboId = 0
        vertexBuffer = null
        hasTexture = false
        meshDirty = true
        borderDirty = true
    }

    private var localToBaseHandle = 0
    private var clipCountHandle = 0
    private var clipPolyHandle = 0
    private var clipPoly = FloatArray(0)
    private val clipLocalToBase = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

    /**
     * Clips the artwork to the artist's surface outline: [polyXY] is the outline's x/y pairs in the overlay
     * base frame, [localToBase] the placement (pan, rotation, scale) from the artwork's own frame into it.
     * Fewer than three corners, or more than [OutlineClip.MAX_VERTICES], draws unclipped.
     */
    fun setClip(polyXY: FloatArray?, localToBase: FloatArray) {
        val n = (polyXY?.size ?: 0) / 2
        clipPoly = if (polyXY != null && n in 3..OutlineClip.MAX_VERTICES) polyXY.copyOf(n * 2) else FloatArray(0)
        System.arraycopy(localToBase, 0, clipLocalToBase, 0, 16)
    }

    private var curtainHandle = 0
    private var curtainRange = CurtainMask.NONE_BOX

    /**
     * Hides a box of the screen (the Paint stage's curtain): [rangePx] is `[xlo, xhi, ylo, yhi)` in
     * framebuffer pixels from [CurtainMask.hiddenBoxPx]; the empty box draws everything.
     */
    fun setCurtain(rangePx: FloatArray) {
        curtainRange = rangePx
    }

    fun createOnGlThread() {
        // A (re)created surface means a fresh EGL context; any names still held belong to a dead one.
        onGlContextLost()
        val vs = ShaderUtil.loadGLShader(TAG, context, GLES30.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fs = ShaderUtil.loadGLShader(TAG, context, GLES30.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)

        program = GLES30.glCreateProgram().also {
            GLES30.glAttachShader(it, vs)
            GLES30.glAttachShader(it, fs)
            GLES30.glLinkProgram(it)
        }

        positionHandle = GLES30.glGetAttribLocation(program, "a_Position")
        texCoordHandle = GLES30.glGetAttribLocation(program, "a_TexCoord")
        weightHandle = GLES30.glGetAttribLocation(program, "a_Weight")
        mvpMatrixHandle = GLES30.glGetUniformLocation(program, "u_MvpMatrix")
        contentRotationHandle = GLES30.glGetUniformLocation(program, "u_ContentRotation")
        textureHandle = GLES30.glGetUniformLocation(program, "u_Texture")
        localToBaseHandle = GLES30.glGetUniformLocation(program, "u_LocalToBase")
        clipCountHandle = GLES30.glGetUniformLocation(program, "u_ClipCount")
        clipPolyHandle = GLES30.glGetUniformLocation(program, "u_ClipPoly")
        curtainHandle = GLES30.glGetUniformLocation(program, "u_CurtainBox")

        GLES30.glGenTextures(1, textureIds, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureIds[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)

        val bufs = IntArray(2)
        GLES30.glGenBuffers(2, bufs, 0)
        vboId = bufs[0]
        iboId = bufs[1]
        
        buildInitialMesh()

        val borderVs = ShaderUtil.loadGLShader(TAG, context, GLES30.GL_VERTEX_SHADER, BORDER_VERTEX_SHADER)
        val borderFs = ShaderUtil.loadGLShader(TAG, context, GLES30.GL_FRAGMENT_SHADER, BORDER_FRAGMENT_SHADER)
        borderProgram = GLES30.glCreateProgram().also {
            GLES30.glAttachShader(it, borderVs)
            GLES30.glAttachShader(it, borderFs)
            GLES30.glLinkProgram(it)
        }
        borderPositionHandle = GLES30.glGetAttribLocation(borderProgram, "a_Position")
        borderMvpMatrixHandle = GLES30.glGetUniformLocation(borderProgram, "u_MvpMatrix")
        val borderBuf = IntArray(1)
        GLES30.glGenBuffers(1, borderBuf, 0)
        borderVboId = borderBuf[0]
        buildBorderQuad()
    }

    /**
     * Deletes every GL object this renderer owns. Idempotent — safe to call when
     * nothing has been created yet, and safe to call more than once. Must run on
     * the GL thread.
     */
    override fun release() {
        if (program != 0) { GLES30.glDeleteProgram(program); program = 0 }
        if (borderProgram != 0) { GLES30.glDeleteProgram(borderProgram); borderProgram = 0 }
        if (textureIds[0] != 0) { GLES30.glDeleteTextures(1, textureIds, 0); textureIds[0] = 0 }
        val bufs = intArrayOf(vboId, iboId, borderVboId).filter { it != 0 }.toIntArray()
        if (bufs.isNotEmpty()) GLES30.glDeleteBuffers(bufs.size, bufs, 0)
        vboId = 0; iboId = 0; borderVboId = 0
        vertexBuffer = null
        hasTexture = false
    }

    fun clearTexture() {
        hasTexture = false
    }

    fun updateTexture(bitmap: Bitmap) {
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureIds[0])
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        // A full-resolution design is drawn far smaller than it is and would shimmer without mipmaps.
        val large = maxOf(bitmap.width, bitmap.height) > MIPMAP_ABOVE
        if (large) GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER,
            if (large) GLES30.GL_LINEAR_MIPMAP_LINEAR else GLES30.GL_LINEAR,
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        hasTexture = true
    }

    /**
     * The artwork quad's current half-extents in metres, before the user's `overlayScale`.
     *
     * Exposed for the Phase-2 partition, which needs the design's real size on the wall to ask
     * whether a feature sits under it. Read-only on purpose: neither [setExtent] call site is
     * user-driven — the user's resize is `overlayScale`, which lives in the model matrix.
     *
     * The two writers are **ordered**, and the order is the trap. `ArRenderer.updateOverlayExtent`
     * writes a fixed [QUAD_HALF_EXTENT] placeholder and can run at any time; the screen-fit that
     * writes a real size is one-shot. So the placeholder can land *after* the fit and, unless the
     * fit is re-armed, stick — which is exactly what `updateOverlayExtent` now does.
     */
    val extentHalfW: Float get() = halfW
    val extentHalfH: Float get() = halfH

    fun setExtent(halfW: Float, halfH: Float) {
        if (this.halfW != halfW || this.halfH != halfH) {
            this.halfW = halfW
            this.halfH = halfH
            meshDirty = true
        }
    }

    fun setBorderExtent(halfW: Float, halfH: Float) {
        this.borderHalfW = halfW
        this.borderHalfH = halfH
        borderDirty = true
    }

    fun drawAnchorBorder(viewMatrix: FloatArray, projMatrix: FloatArray, anchorMatrix: FloatArray) {
        if (borderProgram == 0 || borderVboId == 0) return
        if (borderDirty) {
            buildBorderQuad()
            borderDirty = false
        }

        Matrix.multiplyMM(mvpMatrix, 0, viewMatrix, 0, anchorMatrix, 0)
        Matrix.multiplyMM(mvpMatrix, 0, projMatrix, 0, mvpMatrix, 0)

        GLES30.glUseProgram(borderProgram)
        GLES30.glUniformMatrix4fv(borderMvpMatrixHandle, 1, false, mvpMatrix, 0)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, borderVboId)
        GLES30.glEnableVertexAttribArray(borderPositionHandle)
        GLES30.glVertexAttribPointer(borderPositionHandle, 3, GLES30.GL_FLOAT, false, 12, 0)

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glLineWidth(4.0f)
        GLES30.glDrawArrays(GLES30.GL_LINE_LOOP, 0, 4)
        GLES30.glDisable(GLES30.GL_BLEND)

        GLES30.glDisableVertexAttribArray(borderPositionHandle)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    /**
     * @param meshVertices Optional warped vertices (x,y,z) from SlamManager. Null = flat quad.
     * @param meshWeights Optional vertex confidence weights (0..1).
     * @param contentRotation 4x4 column-major matrix for 2D perspective rotation of the overlay
     *   content (matching Compose's graphicsLayer rotationX/Y). Null = identity (no rotation).
     */
    fun draw(viewMatrix: FloatArray, projMatrix: FloatArray, anchorMatrix: FloatArray,
             meshVertices: FloatArray? = null, meshWeights: FloatArray? = null,
             contentRotation: FloatArray? = null) {
        if (!hasTexture || program == 0 || vboId == 0) return

        if (meshDirty || meshVertices != null) {
            updateMeshBuffers(meshVertices, meshWeights)
            meshDirty = false
        }

        Matrix.multiplyMM(mvpMatrix, 0, viewMatrix, 0, anchorMatrix, 0)
        Matrix.multiplyMM(mvpMatrix, 0, projMatrix, 0, mvpMatrix, 0)
        ScreenQuad.publish(mvpMatrix, halfW, halfH)

        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(mvpMatrixHandle, 1, false, mvpMatrix, 0)
        GLES30.glUniformMatrix4fv(contentRotationHandle, 1, false,
            contentRotation ?: IDENTITY_MATRIX, 0)
        GLES30.glUniformMatrix4fv(localToBaseHandle, 1, false, clipLocalToBase, 0)
        GLES30.glUniform1i(clipCountHandle, clipPoly.size / 2)
        if (clipPoly.isNotEmpty()) GLES30.glUniform2fv(clipPolyHandle, clipPoly.size / 2, clipPoly, 0)
        GLES30.glUniform4f(curtainHandle, curtainRange[0], curtainRange[1], curtainRange[2], curtainRange[3])

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textureIds[0])
        GLES30.glUniform1i(textureHandle, 0)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboId)
        val stride = 6 * 4 // x,y,z, u,v, weight
        GLES30.glEnableVertexAttribArray(positionHandle)
        GLES30.glVertexAttribPointer(positionHandle, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(texCoordHandle)
        GLES30.glVertexAttribPointer(texCoordHandle, 2, GLES30.GL_FLOAT, false, stride, 3 * 4)
        GLES30.glEnableVertexAttribArray(weightHandle)
        GLES30.glVertexAttribPointer(weightHandle, 1, GLES30.GL_FLOAT, false, stride, 5 * 4)

        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, iboId)
        GLES30.glEnable(GLES30.GL_BLEND)
        // Android bitmaps upload premultiplied, so the source factor is ONE, not SRC_ALPHA.
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_INT, 0)
        
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisableVertexAttribArray(positionHandle)
        GLES30.glDisableVertexAttribArray(texCoordHandle)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    private fun buildInitialMesh() {
        val vertices = FloatArray(MESH_DIM * MESH_DIM * 6)
        val indices = IntArray((MESH_DIM - 1) * (MESH_DIM - 1) * 6)
        
        var vIdx = 0
        for (i in 0 until MESH_DIM) {
            val v = i.toFloat() / (MESH_DIM - 1)
            val y = -halfH + v * (halfH * 2)
            for (j in 0 until MESH_DIM) {
                val u = j.toFloat() / (MESH_DIM - 1)
                val x = -halfW + u * (halfW * 2)
                
                vertices[vIdx++] = x
                vertices[vIdx++] = y
                vertices[vIdx++] = 0f
                vertices[vIdx++] = u
                vertices[vIdx++] = 1.0f - v // Flip V
                vertices[vIdx++] = 1.0f // Initial weight
            }
        }

        var iIdx = 0
        for (i in 0 until MESH_DIM - 1) {
            for (j in 0 until MESH_DIM - 1) {
                val bl = i * MESH_DIM + j
                val br = bl + 1
                val tl = (i + 1) * MESH_DIM + j
                val tr = tl + 1
                
                indices[iIdx++] = bl
                indices[iIdx++] = br
                indices[iIdx++] = tl
                indices[iIdx++] = br
                indices[iIdx++] = tr
                indices[iIdx++] = tl
            }
        }

        indexCount = indices.size
        
        val vBuf = ByteBuffer.allocateDirect(vertices.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(vertices)
        vBuf.position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboId)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vertices.size * 4, vBuf, GLES30.GL_DYNAMIC_DRAW)

        val iBuf = ByteBuffer.allocateDirect(indices.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer().put(indices)
        iBuf.position(0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, iboId)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, indices.size * 4, iBuf, GLES30.GL_STATIC_DRAW)
    }

    private fun updateMeshBuffers(warpedVertices: FloatArray?, warpedWeights: FloatArray?) {
        val totalVertices = MESH_DIM * MESH_DIM
        if (vertexBuffer == null) {
            vertexBuffer = ByteBuffer.allocateDirect(totalVertices * 6 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        }
        val buf = vertexBuffer!!
        buf.position(0)

        for (i in 0 until MESH_DIM) {
            val v = i.toFloat() / (MESH_DIM - 1)
            val y = -halfH + v * (halfH * 2)
            for (j in 0 until MESH_DIM) {
                val u = j.toFloat() / (MESH_DIM - 1)
                val x = -halfW + u * (halfW * 2)
                
                val idx = i * MESH_DIM + j
                if (warpedVertices != null && idx * 3 + 2 < warpedVertices.size) {
                    buf.put(warpedVertices[idx * 3])
                    buf.put(warpedVertices[idx * 3 + 1])
                    buf.put(warpedVertices[idx * 3 + 2])
                } else {
                    buf.put(x)
                    buf.put(y)
                    buf.put(0f)
                }
                buf.put(u)
                buf.put(1.0f - v)
                buf.put(warpedWeights?.getOrNull(idx) ?: 1.0f)
            }
        }
        buf.position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboId)
        GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, totalVertices * 6 * 4, buf)
    }

    private fun buildBorderQuad() {
        val w = borderHalfW
        val h = borderHalfH
        val data = floatArrayOf(
            -w, -h, 0f,   // BL
             w, -h, 0f,   // BR
             w,  h, 0f,   // TR
            -w,  h, 0f,   // TL
        )
        val buf = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(data)
        buf.position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, borderVboId)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, buf, GLES30.GL_DYNAMIC_DRAW)
    }

    companion object {
        private const val MIPMAP_ABOVE = 2048
        private const val TAG = "OverlayRenderer"
        private const val MESH_DIM = 32 // Sufficient for smooth warping
        const val QUAD_HALF_EXTENT = 5.0f

        private const val BORDER_VERTEX_SHADER = """#version 300 es
            uniform mat4 u_MvpMatrix;
            in vec3 a_Position;
            void main() {
                gl_Position = u_MvpMatrix * vec4(a_Position, 1.0);
            }
        """

        private const val BORDER_FRAGMENT_SHADER = """#version 300 es
            precision mediump float;
            out vec4 FragColor;
            void main() {
                FragColor = vec4(1.0, 0.55, 0.0, 0.85);
            }
        """

        private val IDENTITY_MATRIX = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

        private const val VERTEX_SHADER = """#version 300 es
            uniform mat4 u_MvpMatrix;
            uniform mat4 u_ContentRotation;
            uniform mat4 u_LocalToBase;
            in vec3 a_Position;
            in vec2 a_TexCoord;
            in float a_Weight;
            out vec2 v_TexCoord;
            out float v_Weight;
            out vec2 v_BaseXY;
            void main() {
                // Apply 2D perspective rotation to the content (matching Compose's
                // graphicsLayer rotationX/Y), then normalize W so the MVP pipeline
                // sees standard W=1 vertices. The quad stays flat on the wall while
                // the content appears perspectively tilted.
                vec4 rotated = u_ContentRotation * vec4(a_Position, 1.0);
                rotated.xyz /= rotated.w;
                rotated.w = 1.0;
                gl_Position = u_MvpMatrix * rotated;
                v_BaseXY = (u_LocalToBase * rotated).xy;
                v_TexCoord = a_TexCoord;
                v_Weight = a_Weight;
            }
        """

        private const val FRAGMENT_SHADER = """#version 300 es
            precision mediump float;
            uniform sampler2D u_Texture;
            in vec2 v_TexCoord;
            in float v_Weight;
            in vec2 v_BaseXY;
            uniform int u_ClipCount;
            uniform vec2 u_ClipPoly[64];
            uniform vec4 u_CurtainBox;
            out vec4 FragColor;
            void main() {
                // Paint-stage curtain: the hidden screen box (xlo, xhi, ylo, yhi) in framebuffer pixels (CurtainMask).
                if (u_CurtainBox.y > u_CurtainBox.x && gl_FragCoord.x >= u_CurtainBox.x && gl_FragCoord.x < u_CurtainBox.y
                    && gl_FragCoord.y >= u_CurtainBox.z && gl_FragCoord.y < u_CurtainBox.w) discard;
                // Even-odd point-in-polygon against the surface outline (same rule as OutlineClip.contains).
                if (u_ClipCount >= 3) {
                    bool inside = false;
                    int j = u_ClipCount - 1;
                    for (int i = 0; i < u_ClipCount; i++) {
                        vec2 a = u_ClipPoly[i];
                        vec2 b = u_ClipPoly[j];
                        if ((a.y > v_BaseXY.y) != (b.y > v_BaseXY.y) &&
                            v_BaseXY.x < (b.x - a.x) * (v_BaseXY.y - a.y) / (b.y - a.y) + a.x) {
                            inside = !inside;
                        }
                        j = i;
                    }
                    if (!inside) discard;
                }
                vec4 tex = texture(u_Texture, v_TexCoord);
                // Modulate by weight to show "uncertain" areas as faded. The texture is premultiplied,
                // so colour fades with alpha.
                FragColor = tex * v_Weight;
            }
        """
    }
}

/** Where the design's quad was last drawn, so a tap on the wall can be placed on the picture. */
object ScreenQuad {
    private const val STALE_NANOS = 500_000_000L
    private val mvp = FloatArray(16)
    private var halfW = 0f
    private var halfH = 0f
    private var drawnAt = 0L
    private var drawn = false

    @Synchronized
    internal fun publish(matrix: FloatArray, halfW: Float, halfH: Float) {
        matrix.copyInto(mvp, 0, 0, 16)
        this.halfW = halfW
        this.halfH = halfH
        drawnAt = System.nanoTime()
        drawn = true
    }

    /**
     * The point of the design under normalised device coordinates ([ndcX], [ndcY]), as 0..1 across and down
     * its texture; null when the design has not just been drawn or the ray misses its plane.
     */
    @Synchronized
    fun textureAt(ndcX: Float, ndcY: Float): Pair<Float, Float>? =
        if (!drawn || System.nanoTime() - drawnAt > STALE_NANOS) null
        else LineHit.onPlane(mvp, halfW, halfH, ndcX, ndcY)
}
