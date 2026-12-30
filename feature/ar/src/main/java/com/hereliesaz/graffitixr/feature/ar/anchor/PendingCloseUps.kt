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
)

/**
 * A capture's unfinished close-ups as kept on disk: which Doodle they belong to ([baseRows] and
 * [baseHash] of its descriptors), what is left, and what was found so far.
 */
internal data class CloseUpJob(
    val baseRows: Int,
    val baseHash: Int,
    val work: DeferredCloseUps,
    /** The index in [DeferredCloseUps.views] of the next crop to detect. */
    val next: Int = 0,
    val found: DetectedFeatures? = null,
) {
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
        // A partition cannot cover rows it never saw: they read BAND, and the unknown extents make the
        // next placement partition the whole Doodle again.
        val partitioned = doodle.regions.isNotEmpty()
        val regions = if (!partitioned) doodle.regions else
            doodle.regions.copyOf(doodle.regions.size + res.count).also {
                it.fill(Footprint.Region.BAND.ordinal.toByte(), doodle.regions.size)
            }
        val pins = if (doodle.pinned.isEmpty()) doodle.pinned else
            doodle.pinned.copyOf(doodle.pinned.size + res.count).also {
                if (pinned) it.fill(1, doodle.pinned.size)
            }
        return doodle.copy(
            keypoints = keypoints,
            points3d = points,
            descriptorsData = descriptors,
            descriptorsRows = doodle.descriptorsRows + res.count,
            regions = regions,
            captureHalfW = if (partitioned) -1f else doodle.captureHalfW,
            captureHalfH = if (partitioned) -1f else doodle.captureHalfH,
            pinned = pins,
        )
    }

    /** True when [newer] is [older] with rows added behind it: the same capture, grown. */
    fun isExtension(older: Doodle, newer: Doodle): Boolean =
        older.descriptorsRows > 0 && newer.descriptorsRows > older.descriptorsRows &&
            older.captureAnchorCam == newer.captureAnchorCam &&
            older.descriptorsCols == newer.descriptorsCols && older.descriptorsType == newer.descriptorsType &&
            newer.points3d.size >= older.points3d.size &&
            newer.points3d.subList(0, older.points3d.size) == older.points3d &&
            newer.descriptorsData.size > older.descriptorsData.size &&
            newer.descriptorsData.copyOf(older.descriptorsData.size).contentEquals(older.descriptorsData)
}

/**
 * The one unfinished close-up job of each project, in the project's folder, so a build cut short by a
 * project switch or a killed app finishes the next time the project is open. Files named
 * `closeups_…` are device-local: project archives leave them out.
 */
internal object PendingCloseUps {
    private const val VERSION = 1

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
                if (input.readInt() != VERSION) return@use null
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
                val work = DeferredCloseUps(views, perView, superPoint, viewSide, floats(), floats(), floats(), floats())
                val rows = input.readInt()
                val found = if (rows <= 0) null else {
                    val cols = input.readInt()
                    val type = input.readInt()
                    val positions = floats()
                    val descriptors = ByteArray(input.readInt()).also { input.readFully(it) }
                    DetectedFeatures(positions, descriptors, rows, cols, type)
                }
                CloseUpJob(baseRows, baseHash, work, next, found)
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
            val found = job.found
            out.writeInt(found?.rows ?: 0)
            if (found != null && found.rows > 0) {
                out.writeInt(found.cols)
                out.writeInt(found.type)
                floats(found.positions)
                out.writeInt(found.descriptorsData.size)
                out.write(found.descriptorsData)
            }
        }
        Files.move(tmp.toPath(), jobFile(dir).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
