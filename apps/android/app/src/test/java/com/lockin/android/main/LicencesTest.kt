package com.lockin.android.main

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The Licences screen names every library the app is built with, and ships the licence texts it promises. */
class LicencesTest {
    private val app = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "app/build.gradle.kts").exists() || File(it, "build.gradle.kts").exists() && File(it, "src/main").exists() }
        .let { if (File(it, "app/build.gradle.kts").exists()) File(it, "app") else it }

    /** Each library alias in build.gradle.kts, and words the Licences list must hold for it. */
    private val names = mapOf(
        "androidx.core.ktx" to "Core", "androidx.lifecycle.runtime.ktx" to "Lifecycle", "androidx.lifecycle.runtime.compose" to "Lifecycle",
        "androidx.activity.compose" to "Activity", "androidx.compose.bom" to "Compose UI", "androidx.ui" to "Compose UI",
        "androidx.material3" to "Material 3", "androidx.datastore.preferences" to "DataStore",
        "kotlinx.coroutines.android" to "kotlinx.coroutines", "kotlinx.serialization.json" to "kotlinx.serialization",
        "firebase.bom" to "Firebase", "firebase.auth" to "Firebase Authentication", "firebase.database" to "Realtime Database",
        "firebase.messaging" to "Cloud Messaging", "androidx.work.runtime.ktx" to "WorkManager",
        "kotlinx.coroutines.play.services" to "kotlinx.coroutines", "play.review.ktx" to "In-App Review",
        "play.billing.ktx" to "Google Play Billing Library", "firebase.functions" to "Cloud Functions",
        "androidx.credentials" to "Credential Manager", "androidx.credentials.play" to "Credential Manager", "googleid" to "Sign in with Google",
    )

    @Test fun `licence texts are reflowed - no hard wraps or indents, paragraphs kept`() {
        for ((_, path) in LicencesCopy.TEXTS) {
            val raw = File("src/main/assets/$path").readText()
            val shown = LicencesCopy.reflow(raw)
            val lines = shown.lines()
            assertTrue("$path: an indented line", lines.none { it.startsWith(" ") || it.startsWith("\t") })
            // A paragraph is one line now, so no line ends mid-sentence the way the 70-column file does.
            val rawParas = raw.replace("\r\n", "\n").split(Regex("\n[ \t]*\n+")).count { it.isNotBlank() }
            val shownParas = shown.split("\n\n").size
            assertTrue("$path: paragraphs $rawParas -> $shownParas", shownParas == rawParas)
            assertTrue("$path: still hard-wrapped", lines.count { it.isNotBlank() } <= rawParas + raw.lines().count { l -> l.trim().isNotEmpty() && l.trim().all { it == '-' } })
            // Nothing lost: the same words in the same order.
            assertTrue("$path: words changed", raw.split(Regex("\\s+")).filter { it.isNotEmpty() } == shown.split(Regex("\\s+")).filter { it.isNotEmpty() })
        }
        assertTrue(LicencesCopy.reflow("   Apache License\n   Version 2.0,\n   January 2004\n\n  1. Definitions.") == "Apache License Version 2.0, January 2004\n\n1. Definitions.")
    }

    @Test fun `every library in build_gradle_kts is on the Licences screen`() {
        val aliases = Regex("""^\s*implementation\((?:platform\()?libs\.([a-z0-9.]+)\)""", RegexOption.MULTILINE)
            .findAll(File(app, "build.gradle.kts").readText()).map { it.groupValues[1] }.toSet()
        val listed = LicencesCopy.LIBRARIES.flatMap { it.second }.joinToString("\n")
        val unknown = aliases - names.keys
        assertTrue("build.gradle.kts has libraries the Licences screen doesn't know: $unknown (add them to LicencesCopy and here)", unknown.isEmpty())
        val missing = aliases.filter { names.getValue(it) !in listed }
        assertTrue("Licences is missing: $missing", missing.isEmpty())
        assertTrue(aliases.size >= 20)
    }

    @Test fun `the licence texts it shows are in the app`() {
        for ((_, path) in LicencesCopy.TEXTS) {
            val f = File(app, "src/main/assets/$path")
            assertTrue("$path missing", f.exists() && f.length() > 1000)
        }
        val apache = File(app, "src/main/assets/licenses/Apache-2.0.txt").readText()
        assertTrue(apache.contains("Version 2.0, January 2004") && apache.contains("END OF TERMS AND CONDITIONS"))
        for (ofl in listOf("OFL-PatrickHand.txt", "OFL-Nunito.txt")) {
            assertTrue(File(app, "src/main/assets/licenses/$ofl").readText().contains("SIL OPEN FONT LICENSE Version 1.1"))
        }
    }
}
