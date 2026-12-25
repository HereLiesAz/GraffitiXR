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
}
