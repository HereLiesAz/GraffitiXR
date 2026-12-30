package com.hereliesaz.graffitixr.feature.editor

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.hereliesaz.graffitixr.common.util.LineArt
import com.hereliesaz.graffitixr.common.util.LineDrawing
import com.hereliesaz.graffitixr.common.util.LineLayers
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
 * A picture's line drawing: the Informative Drawings networks ([LineModel]) through OpenCV DNN, shown as they
 * come out. Two passes: the opensketch style, whose long strokes are the construction, then the anime style for
 * what it adds; the view is the two laid over each other. A network whose model is not there drops its pass.
 * [StrokeTracer] finds the strokes under the drawing only when they are wanted. The networks run one after the
 * other and are released between, so only one is in memory. On the device, off the main thread, offline once
 * the models are there.
 */
@Singleton
class LineArtExtractor @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    // Lazy: a ViewModel is built where there is no files directory yet (tests).
    private val models by lazy {
        val dir = File(context.noBackupFilesDir, "models")
        listOf(
            LineModel(File(dir, "informative_drawings_opensketch.onnx")),
            LineModel(
                File(dir, "informative_drawings_anime.onnx"),
                url = LineModel.ANIME_URL,
                bytes = LineModel.ANIME_BYTES,
                sha256 = LineModel.ANIME_SHA256,
            ),
        )
    }
    private val lock = Any()

    /** A network's drawing at the size it was read: 0 is paper, 1 is ink. */
    private class InkMap(val ink: FloatArray, val width: Int, val height: Int)

    // The last picture's maps and strokes: re-running the effects over an unchanged picture costs nothing.
    private var cachedFor = WeakReference<Bitmap>(null)
    private var cachedPresent: List<Boolean> = emptyList()
    private var cachedMaps: List<InkMap> = emptyList()
    private var cachedArt: LineArt? = null

    /** Every model is there: there is nothing to ask the artist to download. */
    val isModelReady: Boolean get() = models.all { it.isPresent }

    /** At least one pass can be drawn. */
    val hasModel: Boolean get() = models.any { it.isPresent }

    /** What a download would fetch, in MB. */
    val missingMegabytes: Int get() = (models.filterNot { it.isPresent }.sumOf { it.bytes } / 1_000_000L).toInt()

    /** Fetches the missing models. Call only with the artist's consent. A failed one leaves the others. */
    suspend fun download(): Result<Unit> = withContext(Dispatchers.IO) {
        var failure: Throwable? = null
        for (model in models) runCatching { model.download() }.onFailure { failure = it }
        failure?.let { Result.failure(it) } ?: Result.success(Unit)
    }

    /**
     * [bitmap]'s line drawing in [color] on transparency, at its size. Null when there is no model or
     * none can run (the caller keeps its fallback).
     */
    suspend fun sketch(bitmap: Bitmap, color: Int = Color.WHITE): Bitmap? =
        guarded { inkMaps(bitmap)?.let { render(layered(it), color, bitmap.width, bitmap.height) } }

    /** [sketch] with the strokes under it, for going through it stroke by stroke. */
    suspend fun drawing(bitmap: Bitmap, color: Int = Color.WHITE): LineDrawing? = guarded {
        val maps = inkMaps(bitmap) ?: return@guarded null
        val art = cachedArt ?: strokes(maps, bitmap.width, bitmap.height).also { cachedArt = it }
        LineDrawing(render(layered(maps), color, bitmap.width, bitmap.height), art)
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

    /** The darkest ink of every pass at every pixel. The maps of one picture are one size. */
    private fun layered(maps: List<InkMap>): InkMap {
        if (maps.size == 1) return maps[0]
        val ink = maps[0].ink.copyOf()
        for (map in maps.drop(1)) for (i in ink.indices) ink[i] = max(ink[i], map.ink[i])
        return InkMap(ink, maps[0].width, maps[0].height)
    }

    /** One map per model that is there, in pass order; null when none is. */
    private fun inkMaps(bitmap: Bitmap): List<InkMap>? {
        val present = models.map { it.isPresent }
        if (cachedFor.get() === bitmap && cachedPresent == present) return cachedMaps
        val maps = models.mapNotNull { model ->
            val file = model.verifiedFile() ?: return@mapNotNull null
            NativeLibLoader.loadAll()
            // Held only for this run: the next model is read after this one can be collected.
            val network = Dnn.readNetFromONNX(file.absolutePath)
            check(!network.empty()) { "empty network" }
            read(network, bitmap)
        }
        if (maps.isEmpty()) return null
        cachedFor = WeakReference(bitmap)
        cachedPresent = present
        cachedMaps = maps
        cachedArt = null
        return maps
    }

    /** The longer side the picture is read at: finer shows more, and takes memory with its square. */
    private fun readingSide(): Int {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
        return if (manager.isLowRamDevice || memory.totalMem < 4_000_000_000L) SMALL_SIDE else FULL_SIDE
    }

    private fun read(network: Net, bitmap: Bitmap): InkMap {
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
            return InkMap(ink, w, h)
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
     * Strokes are traced on a smaller, slightly blurred copy of each pass: the sketch's doubled and searching
     * lines merge into one, so each stroke is worth drawing. The first pass gives its long strokes, each
     * later one only what is new ([LineLayers]).
     */
    private fun strokes(maps: List<InkMap>, width: Int, height: Int): LineArt {
        val (w, h) = mapSize(maps[0].width, maps[0].height, TRACE_SIDE)
        val passes = ArrayList<List<FloatArray>>()
        for (map in maps) {
            val traced = trace(map, w, h)
            val long = max(w, h)
            passes.add(
                if (passes.isEmpty()) LineLayers.structural(traced, long)
                else LineLayers.additions(traced, passes.flatten(), long),
            )
        }
        return LineArt.fromMap(passes.filter { it.isNotEmpty() }, w, h, width, height)
    }

    private fun trace(map: InkMap, w: Int, h: Int): List<FloatArray> {
        val full = Mat(map.height, map.width, CvType.CV_32F)
        val small = Mat()
        try {
            full.put(0, 0, map.ink)
            Imgproc.resize(full, small, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            Imgproc.GaussianBlur(small, small, Size(0.0, 0.0), TRACE_BLUR)
            val ink = FloatArray(w * h)
            small.get(0, 0, ink)
            return StrokeTracer.trace(ink, w, h)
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
