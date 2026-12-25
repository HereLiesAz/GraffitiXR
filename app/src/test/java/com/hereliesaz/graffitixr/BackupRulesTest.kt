package com.hereliesaz.graffitixr

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

/** Excluding the "root" domain does not cover files/, databases or preferences: each must be named. */
class BackupRulesTest {

    private val domains = setOf(
        "root", "file", "database", "sharedpref", "external",
        "device_root", "device_file", "device_database", "device_sharedpref",
    )

    private fun excludedIn(file: String, section: String): Set<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/xml/$file"))
        val nodes = (doc.getElementsByTagName(section).item(0) as Element).getElementsByTagName("exclude")
        return (0 until nodes.length).map { nodes.item(it) as Element }
            .filter { it.getAttribute("path") == "." }
            .map { it.getAttribute("domain") }.toSet()
    }

    @Test
    fun `nothing is backed up to the cloud`() {
        assertEquals(domains, excludedIn("backup_rules.xml", "full-backup-content"))
        assertEquals(domains, excludedIn("data_extraction_rules.xml", "cloud-backup"))
    }
}
