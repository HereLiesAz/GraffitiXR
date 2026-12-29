package com.hereliesaz.graffitixr

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CrashReportFilesTest {

    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `a report survives until the dialog is answered`() {
        val dir = folder.root
        File(dir, "last_crash.txt").writeText("boom")

        val first = CrashReportFiles.load(dir)
        assertTrue(first!!.contains("boom"))
        // Moved aside, so the next start's upload queue does not stage it again.
        assertFalse(File(dir, "last_crash.txt").exists())
        // A recreation or a killed process finds it again.
        assertEquals(first, CrashReportFiles.load(dir))

        CrashReportFiles.discard(dir)
        assertNull(CrashReportFiles.load(dir))
    }

    @Test
    fun `a release build does not report a probe or recovered report as a crash`() {
        val dir = folder.root
        File(dir, "last_native_crash_probe.txt").writeText("probe")
        File(dir, "last_crash_probe.txt").writeText("FATAL: true\nprobe")
        File(dir, "last_crash.txt").writeText("FATAL: false\nrecovered")

        assertNull(CrashReportFiles.load(dir, developer = false))
        assertNull(CrashReportFiles.load(dir, developer = true))
    }

    @Test
    fun `a benign report neither hides nor replaces a real one`() {
        val dir = folder.root
        File(dir, "last_crash.txt").writeText("FATAL: true\nreal")
        File(dir, "last_native_crash_probe.txt").writeText("probe")
        val first = CrashReportFiles.load(dir, developer = false)!!
        assertTrue(first.contains("real"))
        assertFalse(first.contains("probe"))

        File(dir, "last_crash.txt").writeText("FATAL: false\nrecovered")
        assertEquals(first, CrashReportFiles.load(dir, developer = false))
    }

    @Test
    fun `a developer build sees the probe report`() {
        File(folder.root, "last_native_crash_probe.txt").writeText("probe")
        assertTrue(CrashReportFiles.load(folder.root, developer = true)!!.contains("ISOLATED"))
    }
}
