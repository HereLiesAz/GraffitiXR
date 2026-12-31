package com.hereliesaz.graffitixr.feature.ar.anchor

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import com.hereliesaz.graffitixr.common.util.PinnedFile
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Depth Anything 3 Small (Apache-2.0), two views at a time: a depth map for each and the camera movement
 * between them, in one arbitrary unit. Not bundled; downloaded once. Provenance: `docs/MODELS.md`.
 */
@Singleton
class Da3Model @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val files by lazy {
        val dir = File(context.noBackupFilesDir, "models/da3")
        listOf(
            PinnedFile(File(dir, "model.onnx"), "$BASE/model.onnx", GRAPH_BYTES, GRAPH_SHA256),
            // The graph names its weights file, so this name must not change.
            PinnedFile(File(dir, "model.onnx_data"), "$BASE/model.onnx_data", WEIGHTS_BYTES, WEIGHTS_SHA256),
        )
    }
    private val graph get() = File(context.noBackupFilesDir, "models/da3/model.onnx")

    val isPresent: Boolean get() = files.all { it.isPresent }

    val downloadMegabytes: Int get() = ((GRAPH_BYTES + WEIGHTS_BYTES) / 1_000_000L).toInt()

    /** Fetches and checks the model. Blocking; call only with the artist's consent. */
    fun download() = files.forEach { it.download() }

    /**
     * Depth and camera movement for [reference] and [current]. Blocking, seconds on a phone's CPU. Null when
     * the model is missing or cannot run.
     */
    fun pair(reference: Bitmap, current: Bitmap): Da3Pair? {
        if (!isPresent || files.any { it.verifiedFile() == null }) return null
        val (width, height) = canvasSize(reference.width, reference.height)
        val views = listOf(reference, current).map { fit(it, width, height) }
        val input = ByteBuffer.allocateDirect(2 * 3 * width * height * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        views.forEach { normalize(it.pixels, width * height, input) }
        input.rewind()
        return try {
            val env = OrtEnvironment.getEnvironment()
            // The official ORT build reports to Microsoft unless told not to.
            env.setTelemetry(false)
            OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(THREADS)
                // The session is not kept: its memory is wanted back between the rare searches.
                env.createSession(graph.path, options).use { session ->
                    OnnxTensor.createTensor(env, input, longArrayOf(1, 2, 3, height.toLong(), width.toLong())).use { tensor ->
                        session.run(mapOf("pixel_values" to tensor)).use { out ->
                            fun floats(name: String): FloatArray {
                                val buffer = (out.get(name).get() as OnnxTensor).floatBuffer
                                return FloatArray(buffer.remaining()).also { buffer.get(it) }
                            }
                            Da3Pair(width, height, views[0].scale, floats("predicted_depth"), floats("extrinsics"))
                        }
                    }
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("Da3Model", "DA3 failed", e)
            null
        } catch (e: OutOfMemoryError) {
            android.util.Log.e("Da3Model", "Not enough memory for DA3", e)
            null
        }
    }

    private class View(val pixels: IntArray, val scale: Float)

    private fun fit(source: Bitmap, width: Int, height: Int): View {
        val scale = min(width.toFloat() / source.width, height.toFloat() / source.height)
        val canvas = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(canvas).apply {
            scale(scale, scale)
            drawBitmap(source, 0f, 0f, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        }
        val pixels = IntArray(width * height)
        canvas.getPixels(pixels, 0, width, 0, 0, width, height)
        canvas.recycle()
        return View(pixels, scale)
    }

    companion object {
        private const val BASE = "https://huggingface.co/onnx-community/depth-anything-v3-small/resolve/" +
            "0b6a7f3bf5595f9950b91389e0da3a0de130324c/onnx"
        const val GRAPH_BYTES = 640_691L
        const val GRAPH_SHA256 = "396008798244a074297fd88e450433b1357fc687f534939375c804ded86e7b2a"
        const val WEIGHTS_BYTES = 104_702_464L
        const val WEIGHTS_SHA256 = "802bb24741e67f5bb2b369fc64d40afe11439cc895d676d658d65cfb75c9860f"

        /** The model's side length is a multiple of its patch. */
        private const val PATCH = 14
        private const val LONG_SIDE = 392
        private const val THREADS = 4
        private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)

        /** The network's input size for a reference of this shape: long side [LONG_SIDE], both whole patches. */
        fun canvasSize(width: Int, height: Int): Pair<Int, Int> {
            val short = max(PATCH, (LONG_SIDE.toFloat() * min(width, height) / max(width, height) / PATCH).roundToInt() * PATCH)
            return if (width >= height) LONG_SIDE to short else short to LONG_SIDE
        }

        /** ARGB pixels appended to [into] as ImageNet-normalized planes R, G, B. */
        fun normalize(pixels: IntArray, count: Int, into: FloatBuffer) {
            for (channel in 0..2) {
                val shift = 16 - 8 * channel
                for (i in 0 until count) into.put((((pixels[i] shr shift) and 0xFF) / 255f - MEAN[channel]) / STD[channel])
            }
        }
    }
}
