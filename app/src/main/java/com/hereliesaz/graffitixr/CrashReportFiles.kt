package com.hereliesaz.graffitixr

import java.io.File

/**
 * The crash dumps the previous run left in the cache directory, held for the launch dialog until the
 * user has answered it. [load] moves each dump aside, so the start-up upload queue does not see it
 * a second time; only [discard] deletes it, so a recreation or a killed process does not lose it.
 */
internal object CrashReportFiles {
    private const val HELD = ".unseen"

    private val sources = listOf(
        "last_native_crash.txt" to "native crash",
        // The hardware-stereo/depth probe runs in the isolated ":probe" process; a native crash
        // there is expected on devices with a broken depth graph and is benign (the probe times
        // out and AR falls back to mono). Surface it for debugging, but framed so it is not
        // mistaken for an app crash.
        "last_native_crash_probe.txt" to "probe-process native crash — ISOLATED, not an app crash (AR fell back to mono)",
        "last_crash.txt" to "JVM crash",
    )

    /** Every unanswered report joined, or null when there is none. */
    fun load(dir: File): String? {
        val parts = sources.mapNotNull { (name, label) ->
            val held = File(dir, name + HELD)
            val fresh = File(dir, name)
            if (fresh.exists()) runCatching { fresh.renameTo(held) }
            if (!held.exists()) return@mapNotNull null
            runCatching { "=== $label ($name) ===\n" + held.readText() }.getOrNull()
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n\n")
    }

    /** The user has seen the dialog: forget the reports. */
    fun discard(dir: File) {
        sources.forEach { (name, _) -> runCatching { File(dir, name + HELD).delete() } }
    }
}
