package com.hereliesaz.graffitixr

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * No control goes without help. The app's buttons, chips, Tools entries, popups and settings rows take a
 * HelpTopic as a required argument, so the compiler checks them; this checks the hand-built controls, that
 * every topic has a line in every locale, and that the thing painted on the wall is called "Doodle".
 */
class HelpCoverageTest {

    private val root = File("..")

    private val locales: List<File> = File(root, "core/design/src/main/res").listFiles()!!
        .filter { it.name.startsWith("values") && File(it, "strings.xml").exists() }

    private fun strings(dir: File): Map<String, String> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File(dir, "strings.xml")).getElementsByTagName("string")
        return (0 until nodes.length).map { nodes.item(it) as Element }
            .associate { it.getAttribute("name") to it.textContent }
    }

    @Test
    fun `every help topic and instruction has a line in all 15 locales`() {
        assertEquals(15, locales.size)
        val topics = File(root, "core/design/src/main/java/com/hereliesaz/graffitixr/design/help/HelpTopic.kt")
            .readText()
        val keys = Regex("""\(R\.string\.(\w+)""").findAll(topics).map { it.groupValues[1] }.toList() +
            listOf("tip_button", "hint_recapture", "hint_practice", "hint_unread") +
            listOf("hint_place", "hint_paint", "hint_cover_doodles", "hint_steps", "steps_warning")
        assertTrue("HelpTopic has changed shape", keys.size > 80)
        for (dir in locales) {
            val have = strings(dir)
            assertEquals(dir.name, emptyList<String>(), keys.filter { have[it].isNullOrBlank() })
        }
    }

    @Test
    fun `no hand-built control is left without help`() {
        val control = Regex(
            """\.clickable\b\s*[({]|\.toggleable\(|\.selectable\(|\.combinedClickable|""" +
                """\bdetectTapGestures\b\s*[({]|(?<![A-Za-z])(ConveyChip|ConveyScrubField|ConveySwitch|""" +
                """ConveySlider|ConveyHold|ConveyMenu|ConveyField|OutlinedTextField|IconButton|TextButton|Button)\("""
        )
        // `{ }`: swallows touches, does nothing.
        val blocker = Regex("""\{\s*\}[\s}]*(//.*)?$""")
        // The toggle itself; the camera view (helped on the modifier chain far above its tap detector);
        // and ToolsSheet, which nothing shows.
        val exempt = setOf("Help.kt", "MainScreen.kt", "ToolsSheet.kt")
        val bare = listOf("app", "core", "feature").asSequence()
            .flatMap { File(root, it).walkTopDown() }
            .filter { it.extension == "kt" && "src/main/" in it.invariantSeparatorsPath && it.name !in exempt }
            .flatMap { file ->
                val lines = file.readLines()
                lines.indices.filter { i ->
                    val line = lines[i].trim()
                    val declaration = listOf("import", "//", "*", "fun ", "private fun ").any(line::startsWith)
                    if (declaration || !control.containsMatchIn(line) || blocker.containsMatchIn(line)) {
                        false
                    } else {
                        val near = lines.subList(maxOf(0, i - 25), minOf(lines.size, i + 13)).joinToString("\n")
                        listOf("helped(", "HelpTopic", "help = help").none(near::contains)
                    }
                }.map { "${file.name}:${it + 1}" }.asSequence()
            }.toList()
        assertEquals("controls with no help", emptyList<String>(), bare)
    }

    @Test
    fun `the camera view is helped`() {
        val screen = File("src/main/java/com/hereliesaz/graffitixr/MainScreen.kt").readText()
        assertTrue(screen.contains("HelpTopic.CANVAS_PAINT"))
    }

    @Test
    fun `the thing on the wall is a Doodle, never marks`() {
        // Verbs ("mark the surface's edges") are fine; the noun is not.
        val noun = Regex("""\b(marks|(a|the|your|bold|reference|painted) mark)\b""", RegexOption.IGNORE_CASE)
        val english = locales.first { it.name == "values" }
        assertEquals(emptyList<String>(), strings(english).filterValues(noun::containsMatchIn).keys.toList())
    }
}
