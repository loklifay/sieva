package dev.loklifay.sieva

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class BackupRulesTest {

    private val xml = File("src/main/res/xml")

    private val everyDomain = setOf(
        "root", "file", "database", "sharedpref", "external",
        "device_root", "device_file", "device_database", "device_sharedpref",
    )

    private fun section(fileName: String, tag: String?): Element {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(xml, fileName)).documentElement
        if (tag == null) return root
        val sections = root.getElementsByTagName(tag)
        assertEquals(1, sections.length, tag)
        return sections.item(0) as Element
    }

    private fun Element.rules(kind: String): Set<Pair<String, String>> {
        val nodes = getElementsByTagName(kind)
        return (0 until nodes.length).map { nodes.item(it) as Element }
            .map { it.getAttribute("domain") to it.getAttribute("path") }
            .toSet()
    }

    private fun assertNothingBackedUp(section: Element) {
        assertEquals(emptySet<Pair<String, String>>(), section.rules("include"))
        assertEquals(everyDomain.map { it to "." }.toSet(), section.rules("exclude"))
    }

    @Test
    fun `cloud backup carries nothing`() {
        assertNothingBackedUp(section("data_extraction_rules.xml", "cloud-backup"))
    }

    @Test
    fun `a direct transfer carries only the settings`() {
        val transfer = section("data_extraction_rules.xml", "device-transfer")
        assertEquals(setOf("file" to "datastore/"), transfer.rules("include"))
        assertEquals(emptySet<Pair<String, String>>(), transfer.rules("exclude"))
    }

    @Test
    fun `backup before Android 12 carries nothing`() {
        assertNothingBackedUp(section("backup_rules.xml", null))
    }
}
