package com.hereliesaz.graffitixr.feature.ar.anchor

import com.hereliesaz.graffitixr.domain.repository.ProjectRepository
import timber.log.Timber

/** Writes a finished surface outline to the project it was drawn in. */
object SurfaceOutlinePersistence {
    /**
     * Set [points] (flat x/y, metres, overlay base frame) as project [projectId]'s surface outline, with
     * [earthFrame] (an [EdgeFrame.earthFrameRecord], or null when no compass attitude was available) so the
     * edges can relocate a later session.
     * An empty array clears it. Refuses anything [SurfaceOutline.validate] rejects (an empty array
     * is the one exception). True only when that project was the one written; false when the write
     * threw, a different project was current by the time the transform ran, or [isCurrent] went
     * false (the session was cancelled or restarted) — the caller keeps the shape and tells the artist.
     * [expectedOutline], when given, makes the write conditional on the project still holding exactly that
     * outline: a heal rewrites only the earth-frame record and must not land on top of edges the artist
     * has since redrawn.
     * The outline's cloud anchor ([EdgeCloudAnchor]) describes the frame of the outline being replaced, so it is
     * cleared with it, unless [keepCloudAnchor] (the heal rewrites only the earth-frame record of the same edges).
     */
    suspend fun save(
        repository: ProjectRepository,
        projectId: String,
        points: FloatArray,
        earthFrame: FloatArray? = null,
        expectedOutline: List<Float>? = null,
        keepCloudAnchor: Boolean = false,
        // Last, so a trailing lambda binds to it.
        isCurrent: () -> Boolean = { true },
    ): Boolean {
        if (points.isNotEmpty() && SurfaceOutline.validate(points) != SurfaceOutline.Validity.OK) return false
        val list = points.toList()
        // The earth-frame record rides with the outline it describes (see GraffitiProject.surfaceOutlineEarthFrame):
        // written together, replaced together, cleared together. An unusable or missing one is stored as none.
        val frame: List<Float> = if (points.isEmpty()) emptyList() else earthFrame?.toList()
            ?.takeIf { EdgeFrame.isUsableRecord(it) } ?: emptyList()
        var applied = false
        return try {
            repository.updateProject {
                if (it.id == projectId && isCurrent() && (expectedOutline == null || it.surfaceOutline == expectedOutline)) {
                    applied = true
                    val kept = keepCloudAnchor && points.isNotEmpty()
                    it.copy(
                        surfaceOutline = list,
                        surfaceOutlineEarthFrame = frame,
                        surfaceOutlineCloudAnchorId = if (kept) it.surfaceOutlineCloudAnchorId else null,
                        surfaceOutlineCloudHostedAtMillis = if (kept) it.surfaceOutlineCloudHostedAtMillis else 0L,
                        surfaceOutlineCloudTtlDays = if (kept) it.surfaceOutlineCloudTtlDays else 0,
                    )
                } else {
                    applied = false
                    it
                }
            }
            applied
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Timber.e(e, "Surface outline save failed")
            false
        }
    }

    /**
     * Store [record] (the cloud anchor just hosted at the outline's frame) with the outline [expectedOutline] it was
     * hosted for. Refuses, writing nothing, when the project no longer holds exactly that outline (the edges were
     * redrawn or deleted while the host was in flight: the anchor describes a frame that is gone), when a different
     * project is current, or when [isCurrent] went false. True only when written.
     */
    suspend fun saveCloudAnchor(
        repository: ProjectRepository,
        projectId: String,
        record: EdgeCloudAnchor.Record,
        expectedOutline: List<Float>,
        isCurrent: () -> Boolean = { true },
    ): Boolean {
        if (expectedOutline.isEmpty() || record.id.isBlank() || record.ttlDays <= 0) return false
        var applied = false
        return try {
            repository.updateProject {
                if (it.id == projectId && isCurrent() && it.surfaceOutline == expectedOutline) {
                    applied = true
                    it.copy(
                        surfaceOutlineCloudAnchorId = record.id,
                        surfaceOutlineCloudHostedAtMillis = record.hostedAtMillis,
                        surfaceOutlineCloudTtlDays = record.ttlDays,
                    )
                } else {
                    applied = false
                    it
                }
            }
            applied
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Timber.e(e, "Cloud anchor save failed")
            false
        }
    }

    /** The project's stored cloud anchor, or null when none / unusable. */
    fun storedCloudAnchor(project: com.hereliesaz.graffitixr.common.model.GraffitiProject?): EdgeCloudAnchor.Record? =
        project?.takeIf { it.surfaceOutline.isNotEmpty() }?.let {
            EdgeCloudAnchor.recordOf(it.surfaceOutlineCloudAnchorId, it.surfaceOutlineCloudHostedAtMillis, it.surfaceOutlineCloudTtlDays)
        }
}
