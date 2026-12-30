package com.hereliesaz.graffitixr

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** The rotation axis is read out in one place only, so two copies cannot overprint each other. */
class RotationReadoutSourceTest {
    private fun sources(): List<File> {
        val root = if (File("../feature/editor").exists()) File("..") else File(".")
        return listOf("app", "feature/editor", "core/design")
            .flatMap { File(root, "$it/src/main/java").walk().filter { f -> f.extension == "kt" }.toList() }
    }

    private fun calls(name: String) =
        sources().sumOf { Regex("""(?<!fun )\b$name\(""").findAll(it.readText()).count() }

    @Test
    fun `one read-out, mounted once`() {
        assertEquals(1, calls("RotationAxisFeedback"))
        assertEquals(1, calls("GestureFeedback"))
    }
}
