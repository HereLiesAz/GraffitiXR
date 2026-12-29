package com.hereliesaz.graffitixr

import java.io.File

/**
 * The crash dumps the previous run left in the cache directory, held for the launch dialog until the
 * user has answered it. [load] moves each dump aside, so the start-up upload queue does not see it
 * a second time; only [discard] deletes it, so a recreation or a killed process does not lose it.
 *
 * The dialog says the app closed unexpectedly, so a release build reports only what closed it. A
 * developer build also gets the benign reports: the isolated ":probe" process dying (expected on
 * devices with a broken depth graph; AR falls back to mono) and exceptions the app recovered from.
 */
internal object CrashReportFiles {
    private const val HELD = ".unseen"

    private class Source(val file: String, val label: String, val isProbe: Boolean = false)

    private val sources = listOf(
        Source("last_native_crash.txt", "native crash"),
        Source("last_native_crash_probe.txt", "probe-process native crash — ISOLATED, not an app crash (AR fell back to mono)", isProbe = true),
        Source("last_crash.txt", "JVM crash"),
        Source("last_crash_probe.txt", "probe-process JVM crash — ISOLATED, not an app crash", isProbe = true),
    )

    /** CrashReporter's first line for an exception it swallowed. */
    private fun isRecovered(report: File) =
        runCatching { report.useLines { it.firstOrNull() } }.getOrNull() == "FATAL: false"

    /** Every unanswered report joined, or null when there is none. */
    fun load(dir: File, developer: Boolean = BuildConfig.DEBUG): String? {
        val parts = sources.mapNotNull { source ->
            val held = File(dir, source.file + HELD)
            val fresh = File(dir, source.file)
            // Dropped before the rename, so a benign report cannot replace an unanswered real one.
            if (!developer && fresh.exists() && (source.isProbe || isRecovered(fresh))) runCatching { fresh.delete() }
            if (fresh.exists()) runCatching { fresh.renameTo(held) }
            if (!held.exists() || (!developer && (source.isProbe || isRecovered(held)))) return@mapNotNull null
            runCatching { "=== ${source.label} (${source.file}) ===\n" + held.readText() }.getOrNull()
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n\n")
    }

    /** The user has seen the dialog: forget the reports. */
    fun discard(dir: File) {
        sources.forEach { runCatching { File(dir, it.file + HELD).delete() } }
    }
}
