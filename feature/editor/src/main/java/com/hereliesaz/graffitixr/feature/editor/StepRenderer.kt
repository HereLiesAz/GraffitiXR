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
 *
 * [shares]: each coat's share of the picture's area as it is painted. [colourful]: the picture has colour.
 */
internal class StepRender(
    val swatches: List<Long>,
    val layer: Bitmap?,
    val judge: Bitmap? = null,
    val shares: List<Float> = emptyList(),
    val colourful: Boolean = false,
)

/**
 * Cuts the current coat out of the picture and draws it as a highlight the size of the picture. It only
 * reads the design bitmap: that one is registered for tracking and painting progress. One mask is built at a
 * time; call it off the main thread.
 */
internal class StepRenderer(private val loadSheet: suspend (StencilSheetSource, Int) -> Bitmap?) {
    private val mutex = Mutex()
    private var toneKey: List<Any?>? = null
    private var tones: Cut? = null
    private var sheetKey: List<Any?>? = null
    private var sheetAreas: SheetAreas? = null

    /** The picture split into coats, in the order they are painted. */
    private class Cut(val labels: ByteArray, val swatches: List<Long>, val colourful: Boolean)

    /** Pixels per sheet, in sheet order: all it covers, what stays visible, and it with all later ones. */
    private class SheetAreas(val drawn: IntArray, val visible: IntArray, val andLater: IntArray)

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
        sheetKey = null
        sheetAreas = null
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
            bitmap, plan.tones, plan.colours, plan.keepDoodle, design.brightness, design.contrast,
            design.saturation, design.colorBalanceR, design.colorBalanceG, design.colorBalanceB, design.isInverted,
            wallWidthMeters,
        )
        val cut = tones?.takeIf { key == toneKey } ?: run {
            val cut = cut(design, bitmap, plan, width, height, wallWidthMeters)
            tones = cut
            toneKey = key
            cut
        }
        val coats = cut.swatches.size
        if (coats == 0) return null
        val pixels = (width * height).toFloat()
        val areas = StepMasks.areas(cut.labels, coats)
        val shares = List(coats) { step ->
            (if (plan.paintsUnder) (step until coats).sumOf { areas[it] } else areas[step]) / pixels
        }
        if (plan.current >= coats) return StepRender(cut.swatches, null, shares = shares, colourful = cut.colourful)
        val shown = mask8(StepMasks.mask(cut.labels, plan.current, plan.paintsUnder), width, height)
        val judge = mask8(StepMasks.mask(cut.labels, plan.current, coverUnder = false), width, height)
        return StepRender(cut.swatches, highlight(shown, bitmap), judge, shares, cut.colourful)
    }

    private suspend fun cut(
        design: Layer,
        bitmap: Bitmap,
        plan: StepPlan,
        width: Int,
        height: Int,
        wallWidthMeters: Float?,
    ): Cut {
        val rgb = pixels(design, bitmap, width, height)
        val labels: ByteArray
        val swatches: List<Long>
        if (plan.colours) {
            val split = StepMasks.colours(rgb, plan.tones)
            labels = split.labels
            swatches = split.colours.map { 0xFF000000L or it.toLong() }
        } else {
            val luma = IntArray(rgb.size) { i ->
                val p = rgb[i]
                if (p < 0) -1
                else (StencilTones.luma(p shr 16 and 0xFF, p shr 8 and 0xFF, p and 0xFF) * 255.0).toInt().coerceIn(0, 255)
            }
            val split = StepMasks.tones(luma, plan.tones)
            labels = split.labels
            swatches = split.tones.map { 0xFF000000L or (it.toLong() * 0x010101L) }
        }
        currentCoroutineContext().ensureActive()
        // Ordered before the specks go, which depends on the size on the wall: two phones must agree.
        val order = if (plan.keepDoodle) StepMasks.smallestFirst(StepMasks.areas(labels, swatches.size)) else null
        val smoothed = StepMasks.smooth(labels, width, height)
        val clean = StepMasks.dropSpecks(smoothed, width, height, StepMasks.minSpeckArea(width, wallWidthMeters))
        currentCoroutineContext().ensureActive()
        return Cut(
            labels = if (order == null) clean else StepMasks.reorder(clean, order),
            swatches = order?.map { swatches[it] } ?: swatches,
            colourful = StepMasks.colourful(rgb),
        )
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

    /** The picture as its colour adjustments show it: 0xRRGGBB, or -1 where it is transparent. */
    private fun pixels(design: Layer, bitmap: Bitmap, width: Int, height: Int): IntArray {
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
        for (i in pixels.indices) pixels[i] = if ((pixels[i] ushr 24) < 128) -1 else pixels[i] and 0xFFFFFF
        return pixels
    }

    /**
     * Sheets are the artist's own coats, so their edges are left exactly as drawn. With Cover under, the
     * later sheets are drawn into the same mask, one decode at a time. Keeping the Doodle, each coat is only
     * what stays visible of its sheet, so they overlap nowhere and can go smallest first.
     */
    private suspend fun sheets(design: Layer, bitmap: Bitmap, plan: StepPlan, width: Int, height: Int): StepRender? {
        val coats = design.stencilSheets.filter { it.visible }
        if (coats.isEmpty()) return null
        val areas = sheetAreas(design, bitmap, coats, width, height)
        // Without every sheet there is no order to paint smallest first, and no amounts.
        if (areas == null && plan.keepDoodle) return null
        val order = if (plan.keepDoodle && areas != null) StepMasks.smallestFirst(areas.visible) else
            IntArray(coats.size) { it }
        val swatches = order.map { coats[it].color }
        val pixels = (width * height).toFloat()
        val shares = areas?.let { a ->
            val painted = when {
                plan.keepDoodle -> a.visible
                plan.coverUnder -> a.andLater
                else -> a.drawn
            }
            order.map { painted[it] / pixels }
        }.orEmpty()
        if (plan.current >= coats.size) return StepRender(swatches, null, shares = shares)
        val current = order[plan.current]
        val alpha = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
        val canvas = Canvas(alpha)
        var judge: Bitmap? = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
        val whole = Rect(0, 0, width, height)
        val draw = Paint(Paint.FILTER_BITMAP_FLAG)
        val cutAway = cutAwayPaint()
        for (index in current..coats.lastIndex) {
            currentCoroutineContext().ensureActive()
            val sheet = loadSheet(coats[index], MASK_DIMENSION)
            if (sheet == null) {
                // Needed for the highlight: nothing to show. Needed only to judge: nothing is judged.
                if (index == current || plan.paintsUnder || plan.keepDoodle) return null
                judge = null
                break
            }
            if (index == current || plan.paintsUnder) canvas.drawBitmap(sheet, null, whole, draw)
            judge?.let { Canvas(it).drawBitmap(sheet, null, whole, if (index == current) draw else cutAway) }
        }
        // A cut-out picture shows only the subject, so only the subject is painted.
        if (design.isSubjectIsolated) {
            val keep = keepPaint()
            canvas.drawBitmap(bitmap, null, whole, keep)
            judge?.let { Canvas(it).drawBitmap(bitmap, null, whole, keep) }
        }
        val shown = if (plan.keepDoodle) judge?.copy(Bitmap.Config.ALPHA_8, false) ?: return null else alpha
        return StepRender(swatches, highlight(shown, bitmap), judge, shares)
    }

    /** Null when a sheet cannot be read. */
    private suspend fun sheetAreas(
        design: Layer,
        bitmap: Bitmap,
        coats: List<StencilSheetSource>,
        width: Int,
        height: Int,
    ): SheetAreas? {
        val key = listOf(coats, design.isSubjectIsolated, bitmap, width, height)
        sheetAreas?.takeIf { key == sheetKey }?.let { return it }
        val areas = SheetAreas(IntArray(coats.size), IntArray(coats.size), IntArray(coats.size))
        val whole = Rect(0, 0, width, height)
        val draw = Paint(Paint.FILTER_BITMAP_FLAG)
        val later = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
        val one = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
        fun count(mask: Bitmap): Int {
            if (design.isSubjectIsolated) Canvas(mask).drawBitmap(bitmap, null, whole, keepPaint())
            val bytes = ByteArray(mask.rowBytes * height)
            mask.copyPixelsToBuffer(ByteBuffer.wrap(bytes))
            var n = 0
            for (y in 0 until height) for (x in 0 until width) if (bytes[y * mask.rowBytes + x] < 0) n++
            return n
        }
        for (index in coats.lastIndex downTo 0) {
            currentCoroutineContext().ensureActive()
            val sheet = loadSheet(coats[index], MASK_DIMENSION) ?: return null
            one.eraseColor(0)
            Canvas(one).drawBitmap(sheet, null, whole, draw)
            areas.drawn[index] = count(one)
            Canvas(one).drawBitmap(later, 0f, 0f, cutAwayPaint())
            areas.visible[index] = count(one)
            Canvas(later).drawBitmap(sheet, null, whole, draw)
            one.eraseColor(0)
            Canvas(one).drawBitmap(later, 0f, 0f, draw)
            areas.andLater[index] = count(one)
        }
        one.recycle()
        later.recycle()
        sheetKey = key
        sheetAreas = areas
        return areas
    }

    private fun cutAwayPaint() = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
    }

    private fun keepPaint() = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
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
