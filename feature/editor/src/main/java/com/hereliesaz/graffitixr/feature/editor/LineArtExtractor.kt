package com.hereliesaz.graffitixr.feature.editor

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.hereliesaz.graffitixr.common.util.LineArt
import com.hereliesaz.graffitixr.common.util.LineDrawing
import com.hereliesaz.graffitixr.common.util.NativeLibLoader
import com.hereliesaz.graffitixr.common.util.StrokeTracer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.opencv.android.Utils
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.dnn.Dnn
import org.opencv.dnn.Net
import org.opencv.imgproc.Imgproc
import java.io.File
import java.lang.ref.WeakReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A picture's line drawing: the Informative Drawings network ([LineModel], opensketch style) through
 * OpenCV DNN, shown as it comes out; [StrokeTracer] finds the strokes under it only when they are
 * wanted. On the device, off the main thread, offline once the model is there.
 */
@Singleton
class LineArtExtractor @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    // Lazy: a ViewModel is built where there is no files directory yet (tests).
    private val model by lazy { LineModel(File(context.noBackupFilesDir, "models/informative_drawings_opensketch.onnx")) }
    private val lock = Any()
    private var net: Net? = null

    /** The network's drawing at the size it was read: 0 is paper, 1 is ink. */
    private class InkMap(val ink: FloatArray, val width: Int, val height: Int)

    // The last picture's map and strokes: re-running the effects over an unchanged picture costs nothing.
    private var cachedFor = WeakReference<Bitmap>(null)
    private var cachedInk: InkMap? = null
    private var cachedArt: LineArt? = null

    val isModelReady: Boolean get() = model.isPresent

    /** Fetches the model. Call only with the artist's consent. */
    suspend fun download(): Result<Unit> = withContext(Dispatchers.IO) { runCatching { model.download() } }

    /**
     * [bitmap]'s line drawing in [color] on transparency, at its size. Null when there is no model or
     * it cannot run (the caller keeps its fallback).
     */
    suspend fun sketch(bitmap: Bitmap, color: Int = Color.WHITE): Bitmap? =
        guarded { inkMap(bitmap)?.let { render(it, color, bitmap.width, bitmap.height) } }

    /** [sketch] with the strokes under it, for going through it stroke by stroke. */
    suspend fun drawing(bitmap: Bitmap, color: Int = Color.WHITE): LineDrawing? = guarded {
        val map = inkMap(bitmap) ?: return@guarded null
        val art = cachedArt ?: strokes(map, bitmap.width, bitmap.height).also { cachedArt = it }
        LineDrawing(render(map, color, bitmap.width, bitmap.height), art)
    }

    private suspend fun <T> guarded(work: () -> T?): T? = withContext(Dispatchers.Default) {
        synchronized(lock) {
            try {
                work()
            } catch (e: Exception) {
                android.util.Log.e(TAG, "line drawing failed", e)
                null
            } catch (e: OutOfMemoryError) {
                android.util.Log.e(TAG, "out of memory", e)
                null
            }
        }
    }

    private fun network(): Net? {
        net?.let { return it }
        val file = model.verifiedFile() ?: return null
        NativeLibLoader.loadAll()
        return Dnn.readNetFromONNX(file.absolutePath).also {
            check(!it.empty()) { "empty network" }
            net = it
        }
    }

    /** The longer side the picture is read at: finer shows more, and takes memory with its square. */
    private fun readingSide(): Int {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
        return if (manager.isLowRamDevice || memory.totalMem < 4_000_000_000L) SMALL_SIDE else FULL_SIDE
    }

    private fun inkMap(bitmap: Bitmap): InkMap? {
        if (cachedFor.get() === bitmap) return cachedInk
        val network = network() ?: return null
        val side = readingSide()
        val (w, h) = mapSize(bitmap.width, bitmap.height, side)
        // Transparency (an isolated subject) is paper to the network, not black.
        val flat = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        Canvas(flat).apply { drawColor(Color.WHITE); drawBitmap(bitmap, 0f, 0f, null) }
        val rgba = Mat()
        val rgb = Mat()
        var blob: Mat? = null
        var output: Mat? = null
        var plane: Mat? = null
        try {
            Utils.bitmapToMat(flat, rgba)
            flat.recycle()
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            val shrinking = max(bitmap.width, bitmap.height) > side
            Imgproc.resize(
                rgb, rgb, Size(w.toDouble(), h.toDouble()), 0.0, 0.0,
                if (shrinking) Imgproc.INTER_AREA else Imgproc.INTER_CUBIC,
            )
            blob = Dnn.blobFromImage(rgb, 1.0 / 255.0, Size(w.toDouble(), h.toDouble()), Scalar(0.0, 0.0, 0.0), false, false)
            network.setInput(blob)
            output = network.forward()
            plane = output.reshape(1, h)
            val ink = FloatArray(w * h)
            plane.get(0, 0, ink)
            // The network answers with paper at 1 and lines at 0.
            for (i in ink.indices) ink[i] = (1f - ink[i]).coerceIn(0f, 1f)
            return InkMap(ink, w, h).also {
                cachedFor = WeakReference(bitmap)
                cachedInk = it
                cachedArt = null
            }
        } finally {
            rgba.release(); rgb.release(); blob?.release(); plane?.release(); output?.release()
        }
    }

    /** The drawing as it is: each pixel's ink is its opacity. */
    private fun render(map: InkMap, color: Int, width: Int, height: Int): Bitmap {
        val rgb = color and 0x00FFFFFF
        val pixels = IntArray(map.ink.size) { ((map.ink[it] * 255f).roundToInt() shl 24) or rgb }
        val small = Bitmap.createBitmap(pixels, map.width, map.height, Bitmap.Config.ARGB_8888)
        return Bitmap.createScaledBitmap(small, width, height, true)
    }

    /**
     * Strokes are traced on a smaller, slightly blurred copy: the sketch's doubled and searching
     * lines merge into one, so each stroke is worth drawing.
     */
    private fun strokes(map: InkMap, width: Int, height: Int): LineArt {
        val (w, h) = mapSize(map.width, map.height, TRACE_SIDE)
        val full = Mat(map.height, map.width, CvType.CV_32F)
        val small = Mat()
        try {
            full.put(0, 0, map.ink)
            Imgproc.resize(full, small, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            Imgproc.GaussianBlur(small, small, Size(0.0, 0.0), TRACE_BLUR)
            val ink = FloatArray(w * h)
            small.get(0, 0, ink)
            return LineArt.fromMap(StrokeTracer.trace(ink, w, h), w, h, width, height)
        } finally {
            full.release(); small.release()
        }
    }

    internal companion object {
        private const val TAG = "LineArtExtractor"
        private const val FULL_SIDE = 768
        /** On phones under 4 GB: under half the memory, rougher faces. */
        private const val SMALL_SIDE = 512
        private const val TRACE_SIDE = 512
        private const val TRACE_BLUR = 1.0

        /** The network halves its input twice; sides are multiples of 8, the longer one [side]. */
        fun mapSize(width: Int, height: Int, side: Int): Pair<Int, Int> {
            val scale = side.toFloat() / max(width, height)
            fun fit(v: Int) = max(16, (v * scale / 8f).roundToInt() * 8)
            return fit(width) to fit(height)
        }
    }
}
