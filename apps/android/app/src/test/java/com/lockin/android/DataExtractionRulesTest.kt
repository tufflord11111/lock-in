package com.lockin.android

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** No app data in cloud backup or device transfer: allowBackup off (Android 11 and below), every domain excluded (12+). */
class DataExtractionRulesTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private val domains = setOf(
        "root", "file", "database", "sharedpref", "external",
        "device_root", "device_file", "device_database", "device_sharedpref",
    )

    @Test fun `the manifest turns backup off and points at the rules`() {
        val m = File(main, "AndroidManifest.xml").readText()
        assertTrue(m.contains("android:allowBackup=\"false\""))
        assertTrue(m.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))
    }

    @Test fun `cloud backup and device transfer each exclude every domain, include nothing`() {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(main, "res/xml/data_extraction_rules.xml"))
        for (section in listOf("cloud-backup", "device-transfer")) {
            val s = doc.getElementsByTagName(section)
            assertEquals(section, 1, s.length)
            val el = s.item(0) as org.w3c.dom.Element
            assertEquals("$section includes", 0, el.getElementsByTagName("include").length)
            val ex = el.getElementsByTagName("exclude")
            val got = (0 until ex.length).map { ex.item(it) as org.w3c.dom.Element }
            assertTrue(got.all { it.getAttribute("path") == "." })
            assertEquals(section, domains, got.map { it.getAttribute("domain") }.toSet())
        }
    }
}
