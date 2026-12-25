package com.hereliesaz.graffitixr.feature.ar.eval

enum class Verdict { KEEP, DROP }

/** Aggregated metrics for one mechanism across a session/playback run. */
data class MechanismRun(
    val id: MechanismId,
    val errMm: Float,
    val jitterMm: Float,
    val availability: Float,
    val recoveryMs: Long?,
    val stageMs: Float,
    val uniqueCoverage: Boolean, // does it cover a failure mode no kept mechanism does?
)

data class MechanismVerdict(val id: MechanismId, val verdict: Verdict, val rationale: String)

/**
 * Accuracy-paramount rubric (spec "Guiding principle"): a mechanism is KEPT if it is effective OR
 * provides unique failure-mode coverage. It is DROPPED only when it is BOTH redundant (no unique
 * coverage) AND not meaningfully more accurate than the survivors. Cost is reported but never flips
 * an accurate or uniquely-covering mechanism to DROP.
 */
object EvalDecision {
    private const val GOOD_ERR_MM = 10f // <=1 cm error is "effective" at mural scale
    private const val MEANINGFUL_MM = 10f // how much better than every survivor counts as more accurate

    private fun measured(r: MechanismRun) = r.errMm >= 0f && r.availability > 0f

    fun decide(runs: List<MechanismRun>): List<MechanismVerdict> {
        fun stands(r: MechanismRun) = r.uniqueCoverage || (measured(r) && r.errMm <= GOOD_ERR_MM)
        return runs.map { r ->
            // The survivors are the runs kept on their own merit; with none, the other runs.
            val others = runs.filter { it !== r }
            val rivals = others.filter(::stands).ifEmpty { others }.filter(::measured)
            val moreAccurate = measured(r) && rivals.isNotEmpty() &&
                rivals.all { r.errMm + MEANINGFUL_MM < it.errMm }
            val keep = stands(r) || moreAccurate
            MechanismVerdict(
                id = r.id,
                verdict = if (keep) Verdict.KEEP else Verdict.DROP,
                rationale = buildString {
                    append("err=${r.errMm}mm jitter=${r.jitterMm}mm avail=${r.availability} ")
                    append("recovery=${r.recoveryMs ?: "n/a"}ms cost=${r.stageMs}ms ")
                    append(if (r.uniqueCoverage) "uniqueCoverage " else "redundant ")
                    append(if (keep) "-> KEEP" else "-> DROP (redundant & not more accurate)")
                },
            )
        }
    }
}
