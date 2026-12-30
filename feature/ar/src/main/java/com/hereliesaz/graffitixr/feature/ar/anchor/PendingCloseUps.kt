package com.hereliesaz.graffitixr.feature.ar.anchor

import android.graphics.Bitmap
import com.hereliesaz.graffitixr.common.model.Doodle
import com.hereliesaz.graffitixr.feature.ar.anchor.StandaloneFingerprintBuilder.DetectedFeatures
import com.hereliesaz.sphereslam.reloc.MetricMarks
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.opencv.core.KeyPoint

/**
 * The close-ups a capture left for later: the crops ([views]) and everything needed to detect them and
 * place what is found on the wall, all from the capture instant.
 */
internal data class DeferredCloseUps(
    val views: List<CloseUpFeatures.View>,
    /** Features kept per crop, see [CloseUpFeatures.perViewBudget]. */
    val perView: Int,
    val superPoint: Boolean,
    /** The crop's long side, see [CloseUpFeatures.outputSize]. */
    val viewSide: Int,
    /** The capture's CV world-to-camera view (column-major 4x4). */
    val cvView: FloatArray,
    val intr: FloatArray,
    val planePoint: FloatArray,
    val planeNormal: FloatArray,
    /** The views from the sides and above and below, detected after [views]. */
    val tilts: List<TiltedViews.Tilt> = emptyList(),
    /** Features kept per tilted view, see [TiltedViews.perViewBudget]. */
    val perTilt: Int = 0,
)

/**
 * A capture's unfinished close-ups as kept on disk: which Doodle they belong to ([baseRows] and
 * [baseHash] of its descriptors), what is left, and what was found so far.
 */
internal data class CloseUpJob(
    val baseRows: Int,
    val baseHash: Int,
    val work: DeferredCloseUps,
    /** The next to detect: an index into [DeferredCloseUps.views], then on into its tilts. */
    val next: Int = 0,
    val found: DetectedFeatures? = null,
    /** What the tilted views found, kept apart: it is merged by its own rule ([CloseUpAppend.appendTilted]). */
    val tilted: DetectedFeatures? = null,
) {
    val steps: Int get() = work.views.size + work.tilts.size

    /** True only for the very Doodle these were cut for, before anything was added to it. */
    fun belongsTo(doodle: Doodle?): Boolean =
        doodle != null && doodle.descriptorsRows == baseRows && doodle.descriptorsData.contentHashCode() == baseHash

    fun sameCapture(other: CloseUpJob): Boolean = baseRows == other.baseRows && baseHash == other.baseHash
}

/** A capture's close-ups still to be made, as [MetricDoodleBuilder.buildSingle] hands them to its caller. */
class DeferredBuild internal constructor(internal val job: CloseUpJob) {

    /**
     * Keeps them for [CloseUpBackgroundBuilder], with the capture [photo] and the artist's selection
     * [mask] (the ones the build was given). Call once the Doodle is saved into project [projectId].
     */
    fun store(filesDir: File, projectId: String, photo: Bitmap, mask: Bitmap?) {
        PendingCloseUps.replace(PendingCloseUps.projectDir(filesDir, projectId), job) { photoFile, maskFile ->
            fun png(bitmap: Bitmap, file: File) = file.outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "could not write ${file.name}" }
            }
            png(photo, photoFile)
            if (mask != null) png(mask, maskFile)
        }
    }
}

/** Adding close-up features to a saved Doodle. Pure, so it can be tested without a device. */
internal object CloseUpAppend {

    /**
     * [doodle] followed by those of [found] (positions in the capture photo's pixels) that land on the
     * capture's wall plane. [pinned] marks them as tapped reference marks (the capture was masked).
     * The existing rows stay first and unchanged, which is what lets native keep what it grew behind
     * them. Returns [doodle] itself when nothing can be added.
     */
    fun append(doodle: Doodle, found: DetectedFeatures, work: DeferredCloseUps, pinned: Boolean): Doodle {
        if (found.rows == 0 || doodle.descriptorsRows == 0 ||
            found.cols != doodle.descriptorsCols || found.type != doodle.descriptorsType
        ) return doodle
        val rowBytes = doodle.descriptorsData.size / doodle.descriptorsRows
        if (found.descriptorsData.size != found.rows * rowBytes) return doodle
        val res = MetricMarks.backProjectToPlane(
            found.positions, work.cvView, work.planePoint, work.planeNormal,
            work.intr[0], work.intr[1], work.intr[2], work.intr[3],
        )
        if (res.count == 0) return doodle
        val descriptors = doodle.descriptorsData.copyOf(doodle.descriptorsData.size + res.count * rowBytes)
        val keypoints = ArrayList(doodle.keypoints)
        val points = ArrayList(doodle.points3d)
        for (i in 0 until res.count) {
            val src = res.kept[i]
            found.descriptorsData.copyInto(
                descriptors, doodle.descriptorsData.size + i * rowBytes, src * rowBytes, (src + 1) * rowBytes,
            )
            keypoints.add(KeyPoint(found.positions[src * 2], found.positions[src * 2 + 1], 7f))
            points.add(res.points[i * 3]); points.add(res.points[i * 3 + 1]); points.add(res.points[i * 3 + 2])
        }
        return grown(doodle, keypoints, points, descriptors, doodle.descriptorsRows + res.count, pinned)
    }

    /** [doodle] with its rows replaced by the longer lists given. */
    private fun grown(
        doodle: Doodle, keypoints: List<KeyPoint>, points: List<Float>, descriptors: ByteArray, rows: Int, pinned: Boolean,
    ): Doodle {
        // A partition cannot cover rows it never saw: they read BAND, and the unknown extents make the
        // next placement partition the whole Doodle again.
        val partitioned = doodle.regions.isNotEmpty()
        val regions = if (!partitioned) doodle.regions else
            doodle.regions.copyOf(rows).also {
                it.fill(Footprint.Region.BAND.ordinal.toByte(), doodle.regions.size)
            }
        val pins = if (doodle.pinned.isEmpty()) doodle.pinned else
            doodle.pinned.copyOf(rows).also {
                if (pinned) it.fill(1, doodle.pinned.size)
            }
        return doodle.copy(
            keypoints = keypoints,
            points3d = points,
            descriptorsData = descriptors,
            descriptorsRows = rows,
            regions = regions,
            captureHalfW = if (partitioned) -1f else doodle.captureHalfW,
            captureHalfH = if (partitioned) -1f else doodle.captureHalfH,
            pinned = pins,
        )
    }

    /** A new row this near (photo pixels) an existing one is taken for the same spot on the wall. */
    const val SAME_PX = 4f

    /** Descriptors this close say the same thing: the new row is dropped. SuperPoint L2, ORB Hamming. */
    const val SAME_L2 = 0.5
    const val SAME_HAMMING = 32

    /**
     * [append] for the tilted views' features. One that looks like a row already at its spot adds
     * nothing and is dropped. One that looks different there is the same wall point seen from
     * another side, and takes that row's exact 3D point: that is how native knows the rows are one
     * point, so they neither defeat each other's ratio test nor count twice (`MobileGS.cpp`).
     */
    fun appendTilted(doodle: Doodle, found: DetectedFeatures, work: DeferredCloseUps, pinned: Boolean): Doodle {
        val rows = doodle.descriptorsRows
        if (found.rows == 0 || rows == 0 || doodle.keypoints.size != rows || doodle.points3d.size != rows * 3 ||
            found.cols != doodle.descriptorsCols || found.type != doodle.descriptorsType
        ) return doodle
        val rowBytes = doodle.descriptorsData.size / rows
        if (found.descriptorsData.size != found.rows * rowBytes) return doodle
        val res = MetricMarks.backProjectToPlane(
            found.positions, work.cvView, work.planePoint, work.planeNormal,
            work.intr[0], work.intr[1], work.intr[2], work.intr[3],
        )
        if (res.count == 0) return doodle

        // Rows (the Doodle's, then those kept here) by the SAME_PX cell of their photo position.
        val cells = HashMap<Long, MutableList<Int>>()
        fun cell(x: Int, y: Int) = (x.toLong() shl 32) or (y.toLong() and 0xffffffffL)
        val xs = ArrayList<Float>(rows)
        val ys = ArrayList<Float>(rows)
        fun index(x: Float, y: Float) {
            cells.getOrPut(cell((x / SAME_PX).toInt(), (y / SAME_PX).toInt())) { ArrayList(2) }.add(xs.size)
            xs.add(x); ys.add(y)
        }
        for (kp in doodle.keypoints) index(kp.pt.x.toFloat(), kp.pt.y.toFloat())

        val data = doodle.descriptorsData.copyOf(doodle.descriptorsData.size + res.count * rowBytes)
        val keypoints = ArrayList(doodle.keypoints)
        val points = ArrayList(doodle.points3d)
        var total = rows
        for (i in 0 until res.count) {
            val src = res.kept[i]
            val u = found.positions[src * 2]
            val v = found.positions[src * 2 + 1]
            var nearest = -1
            var nearestSq = SAME_PX * SAME_PX
            var copy = false
            val gx = (u / SAME_PX).toInt()
            val gy = (v / SAME_PX).toInt()
            for (x in gx - 1..gx + 1) for (y in gy - 1..gy + 1) for (row in cells[cell(x, y)].orEmpty()) {
                val sq = (xs[row] - u) * (xs[row] - u) + (ys[row] - v) * (ys[row] - v)
                if (sq > SAME_PX * SAME_PX) continue
                if (alike(data, row * rowBytes, found.descriptorsData, src * rowBytes, rowBytes, found.type)) copy = true
                if (sq <= nearestSq) { nearestSq = sq; nearest = row }
            }
            if (copy) continue
            found.descriptorsData.copyInto(data, total * rowBytes, src * rowBytes, (src + 1) * rowBytes)
            if (nearest >= 0) {
                keypoints.add(KeyPoint(xs[nearest], ys[nearest], 7f))
                for (a in 0 until 3) points.add(points[nearest * 3 + a])
                index(xs[nearest], ys[nearest])
            } else {
                keypoints.add(KeyPoint(u, v, 7f))
                for (a in 0 until 3) points.add(res.points[i * 3 + a])
                index(u, v)
            }
            total++
        }
        if (total == rows) return doodle
        return grown(doodle, keypoints, points, data.copyOf(total * rowBytes), total, pinned)
    }

    private fun alike(a: ByteArray, aAt: Int, b: ByteArray, bAt: Int, length: Int, type: Int): Boolean {
        if (type == org.opencv.core.CvType.CV_32F) {
            val x = java.nio.ByteBuffer.wrap(a, aAt, length).order(java.nio.ByteOrder.nativeOrder())
            val y = java.nio.ByteBuffer.wrap(b, bAt, length).order(java.nio.ByteOrder.nativeOrder())
            var sum = 0.0
            repeat(length / 4) {
                val d = (x.float - y.float).toDouble()
                sum += d * d
            }
            return sum < SAME_L2 * SAME_L2
        }
        var bits = 0
        for (k in 0 until length) bits += Integer.bitCount((a[aAt + k].toInt() xor b[bAt + k].toInt()) and 0xff)
        return bits < SAME_HAMMING
    }

    /** True when [newer] is [older] with rows added behind it: the same capture, grown. */
    fun isExtension(older: Doodle, newer: Doodle): Boolean = older.isExtendedBy(newer)
}

/**
 * The one unfinished close-up job of each project, in the project's folder, so a build cut short by a
 * project switch or a killed app finishes the next time the project is open. Files named
 * `closeups_…` are device-local: project archives leave them out.
 */
internal object PendingCloseUps {
    /** 2 added the tilted views; a version 1 job still reads. */
    private const val VERSION = 2

    private val _saved = MutableStateFlow(0)

    /** Ticks when a new job is stored, so the background builder looks again. */
    val saved: StateFlow<Int> = _saved.asStateFlow()

    fun jobFile(dir: File): File = File(dir, "closeups_job.bin")
    fun photoFile(dir: File): File = File(dir, "closeups_photo.png")
    fun maskFile(dir: File): File = File(dir, "closeups_mask.png")

    fun projectDir(filesDir: File, projectId: String): File = File(filesDir, "projects/$projectId")

    /**
     * Replaces whatever was pending in [dir] with [job]; [writeImages] writes [photoFile] (and
     * [maskFile]). The job file goes last, so a half-written job is never picked up. A null [job] just
     * clears. Never creates [dir]: a deleted project stays deleted.
     */
    @Synchronized
    fun replace(dir: File, job: CloseUpJob?, writeImages: (photo: File, mask: File) -> Unit = { _, _ -> }) {
        clear(dir)
        if (job == null || !dir.isDirectory) return
        writeImages(photoFile(dir), maskFile(dir))
        write(dir, job)
        _saved.value++
    }

    /** Stores [job]'s progress; false (nothing written) when another capture's job is there now. */
    @Synchronized
    fun checkpoint(dir: File, job: CloseUpJob): Boolean {
        if (load(dir)?.sameCapture(job) != true) return false
        write(dir, job)
        return true
    }

    /** Removes [job], unless another capture's job has replaced it. */
    @Synchronized
    fun finish(dir: File, job: CloseUpJob) {
        if (load(dir)?.sameCapture(job) == true) clear(dir)
    }

    @Synchronized
    fun clear(dir: File) {
        jobFile(dir).delete()
        photoFile(dir).delete()
        maskFile(dir).delete()
    }

    /** The pending job, or null when there is none or it cannot be read. */
    @Synchronized
    fun load(dir: File): CloseUpJob? {
        val file = jobFile(dir)
        if (!file.isFile) return null
        return runCatching {
            DataInputStream(file.inputStream().buffered()).use { input ->
                val version = input.readInt()
                if (version < 1 || version > VERSION) return@use null
                val baseRows = input.readInt()
                val baseHash = input.readInt()
                val next = input.readInt()
                val views = List(input.readInt()) {
                    CloseUpFeatures.View(input.readInt(), input.readInt(), input.readInt(), input.readInt(), input.readFloat())
                }
                val perView = input.readInt()
                val superPoint = input.readBoolean()
                val viewSide = input.readInt()
                fun floats() = FloatArray(input.readInt()) { input.readFloat() }
                val cvView = floats()
                val intr = floats()
                val planePoint = floats()
                val planeNormal = floats()
                fun features(): DetectedFeatures? {
                    val rows = input.readInt()
                    if (rows <= 0) return null
                    val cols = input.readInt()
                    val type = input.readInt()
                    val positions = floats()
                    val descriptors = ByteArray(input.readInt()).also { input.readFully(it) }
                    return DetectedFeatures(positions, descriptors, rows, cols, type)
                }
                val found = features()
                var tilts = emptyList<TiltedViews.Tilt>()
                var perTilt = 0
                var tilted: DetectedFeatures? = null
                if (version >= 2) {
                    tilts = List(input.readInt()) {
                        val width = input.readInt()
                        val height = input.readInt()
                        TiltedViews.Tilt(floats(), width, height)
                    }
                    perTilt = input.readInt()
                    tilted = features()
                }
                val work = DeferredCloseUps(
                    views, perView, superPoint, viewSide, cvView, intr, planePoint, planeNormal, tilts, perTilt,
                )
                CloseUpJob(baseRows, baseHash, work, next, found, tilted)
            }
        }.getOrNull()
    }

    private fun write(dir: File, job: CloseUpJob) {
        val tmp = File(dir, "closeups_job.bin.tmp")
        DataOutputStream(tmp.outputStream().buffered()).use { out ->
            out.writeInt(VERSION)
            out.writeInt(job.baseRows)
            out.writeInt(job.baseHash)
            out.writeInt(job.next)
            val w = job.work
            out.writeInt(w.views.size)
            for (v in w.views) {
                out.writeInt(v.x); out.writeInt(v.y); out.writeInt(v.w); out.writeInt(v.h); out.writeFloat(v.zoom)
            }
            out.writeInt(w.perView)
            out.writeBoolean(w.superPoint)
            out.writeInt(w.viewSide)
            fun floats(a: FloatArray) { out.writeInt(a.size); a.forEach { out.writeFloat(it) } }
            floats(w.cvView); floats(w.intr); floats(w.planePoint); floats(w.planeNormal)
            fun features(f: DetectedFeatures?) {
                out.writeInt(f?.rows ?: 0)
                if (f == null || f.rows <= 0) return
                out.writeInt(f.cols)
                out.writeInt(f.type)
                floats(f.positions)
                out.writeInt(f.descriptorsData.size)
                out.write(f.descriptorsData)
            }
            features(job.found)
            out.writeInt(w.tilts.size)
            for (t in w.tilts) {
                out.writeInt(t.width); out.writeInt(t.height); floats(t.toView)
            }
            out.writeInt(w.perTilt)
            features(job.tilted)
        }
        Files.move(tmp.toPath(), jobFile(dir).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
