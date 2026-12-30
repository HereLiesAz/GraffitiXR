// FILE: feature/editor/src/main/java/com/hereliesaz/graffitixr/feature/editor/StepRenderer.kt
package com.hereliesaz.graffitixr.feature.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import com.hereliesaz.graffitixr.common.model.Layer
import com.hereliesaz.graffitixr.common.model.StencilSheetSource
import com.hereliesaz.graffitixr.common.model.StepPlan
import com.hereliesaz.graffitixr.common.model.StepSource
import com.hereliesaz.graffitixr.common.util.StencilTones
import com.hereliesaz.graffitixr.common.util.StepMasks
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.ByteBuffer

/**
 * The step highlight on the wall: neon green, the app's "all is well" colour. Hot pink marks controls and
 * cyan marks AR guides, so green cannot be read as either.
 */
internal const val STEP_HIGHLIGHT = 0xFF39FF14.toInt()

/** Long side of a mask. The highlight is scaled up from it to the picture's size. */
private const val MASK_DIMENSION = 1024

/**
 * [swatches]: one ARGB per coat in paint order. [layer]: the highlight, or null on the whole-picture step.
 *
 * [judge]: an 8-bit mask, at mask size, of where the current coat's colour is the picture's final colour:
 * its own area less what later coats go over, whatever the highlight shows. It is all the camera can
 * compare with the finished picture.
 */
internal class StepRender(val swatches: List<Long>, val layer: Bitmap?, val judge: Bitmap? = null)

/**
 * Cuts the current coat out of the picture and draws it as a highlight the size of the picture. It only
 * reads the design bitmap: that one is registered for tracking and painting progress. One mask is built at a
 * time; call it off the main thread.
 */
internal class StepRenderer(private val loadSheet: suspend (StencilSheetSource, Int) -> Bitmap?) {
    private val mutex = Mutex()
    private var toneKey: List<Any?>? = null
    private var tones: StepMasks.Tones? = null

    /** Null when the picture holds nothing to paint or a sheet cannot be read. */
    suspend fun render(design: Layer, plan: StepPlan, wallWidthMeters: Float?): StepRender? = mutex.withLock {
        val bitmap = design.bitmap ?: return@withLock null
        val scale = minOf(1f, MASK_DIMENSION.toFloat() / maxOf(bitmap.width, bitmap.height))
        val width = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val height = (bitmap.height * scale).toInt().coerceAtLeast(1)
        if (plan.source == StepSource.SHEETS) {
            sheets(design, bitmap, plan, width, height)
        } else {
            toneRender(design, bitmap, plan, width, height, wallWidthMeters)
        }
    }

    fun clear() {
        toneKey = null
        tones = null
    }

    private suspend fun toneRender(
        design: Layer,
        bitmap: Bitmap,
        plan: StepPlan,
        width: Int,
        height: Int,
        wallWidthMeters: Float?,
    ): StepRender? {
        val key = listOf(
            bitmap, plan.tones, design.brightness, design.contrast, design.saturation,
            design.colorBalanceR, design.colorBalanceG, design.colorBalanceB, design.isInverted, wallWidthMeters,
        )
        val cut = tones?.takeIf { key == toneKey } ?: run {
            val cut = StepMasks.tones(luma(design, bitmap, width, height), plan.tones)
            currentCoroutineContext().ensureActive()
            val smoothed = StepMasks.smooth(cut.labels, width, height)
            val clean = StepMasks.dropSpecks(smoothed, width, height, StepMasks.minSpeckArea(width, wallWidthMeters))
            currentCoroutineContext().ensureActive()
            StepMasks.Tones(clean, cut.tones).also {
                tones = it
                toneKey = key
            }
        }
        val coats = cut.tones.size
        if (coats == 0) return null
        val swatches = cut.tones.map { 0xFF000000L or (it.toLong() * 0x010101L) }
        if (plan.current >= coats) return StepRender(swatches, null)
        val shown = mask8(StepMasks.mask(cut.labels, plan.current, plan.coverUnder), width, height)
        val judge = mask8(StepMasks.mask(cut.labels, plan.current, coverUnder = false), width, height)
        return StepRender(swatches, highlight(shown, bitmap), judge)
    }

    private fun mask8(mask: ByteArray, width: Int, height: Int): Bitmap {
        val alpha = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
        // ALPHA_8 rows can be padded past the width.
        val stride = alpha.rowBytes.coerceAtLeast(width)
        val bytes = ByteArray(stride * height)
        for (y in 0 until height) mask.copyInto(bytes, y * stride, y * width, (y + 1) * width)
        alpha.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
        return alpha
    }

    /** Luminance of the picture as its colour adjustments show it, -1 where it is transparent. */
    private fun luma(design: Layer, bitmap: Bitmap, width: Int, height: Int): IntArray {
        val small = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val matrix = android.graphics.ColorMatrix(
            createColorMatrix(
                saturation = design.saturation,
                contrast = design.contrast,
                brightness = design.brightness,
                colorBalanceR = design.colorBalanceR,
                colorBalanceG = design.colorBalanceG,
                colorBalanceB = design.colorBalanceB,
                isInverted = design.isInverted,
            ).values
        )
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = android.graphics.ColorMatrixColorFilter(matrix)
        }
        Canvas(small).drawBitmap(bitmap, null, Rect(0, 0, width, height), paint)
        val pixels = IntArray(width * height)
        small.getPixels(pixels, 0, width, 0, 0, width, height)
        small.recycle()
        return IntArray(pixels.size) { i ->
            val p = pixels[i]
            if ((p ushr 24) < 128) -1
            else (StencilTones.luma((p shr 16) and 0xFF, (p shr 8) and 0xFF, p and 0xFF) * 255.0).toInt().coerceIn(0, 255)
        }
    }

    /**
     * Sheets are the artist's own coats, so their edges are left exactly as drawn. With Cover under, the
     * later sheets are drawn into the same mask, one decode at a time.
     */
    private suspend fun sheets(design: Layer, bitmap: Bitmap, plan: StepPlan, width: Int, height: Int): StepRender? {
        val coats = design.stencilSheets.filter { it.visible }
        if (coats.isEmpty()) return null
        val swatches = coats.map { it.color }
        if (plan.current >= coats.size) return StepRender(swatches, null)
        val alpha = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
        val canvas = Canvas(alpha)
        var judge: Bitmap? = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
        val whole = Rect(0, 0, width, height)
        val draw = Paint(Paint.FILTER_BITMAP_FLAG)
        val cutAway = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
        }
        for (index in plan.current..coats.lastIndex) {
            currentCoroutineContext().ensureActive()
            val sheet = loadSheet(coats[index], MASK_DIMENSION)
            if (sheet == null) {
                // Needed for the highlight: nothing to show. Needed only to judge: nothing is judged.
                if (index == plan.current || plan.coverUnder) return null
                judge = null
                break
            }
            if (index == plan.current || plan.coverUnder) canvas.drawBitmap(sheet, null, whole, draw)
            judge?.let { Canvas(it).drawBitmap(sheet, null, whole, if (index == plan.current) draw else cutAway) }
        }
        // A cut-out picture shows only the subject, so only the subject is painted.
        if (design.isSubjectIsolated) {
            val keep = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
            }
            canvas.drawBitmap(bitmap, null, whole, keep)
            judge?.let { Canvas(it).drawBitmap(bitmap, null, whole, keep) }
        }
        return StepRender(swatches, highlight(alpha, bitmap), judge)
    }

    /** [mask] in the highlight colour, the size of the picture so it sits exactly where the picture does. */
    private fun highlight(mask: Bitmap, picture: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { color = STEP_HIGHLIGHT }
        Canvas(out).drawBitmap(mask, null, Rect(0, 0, picture.width, picture.height), paint)
        mask.recycle()
        return out
    }
}
