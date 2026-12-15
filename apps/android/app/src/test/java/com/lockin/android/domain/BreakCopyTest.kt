package com.lockin.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 0.6 says "break" wherever 0.5 said "bail out". Only the words changed: stored keys and reasons ("bailed-out",
 * "bailoutEnd", the bailout_used_* prefs), identifiers and log lines keep their names.
 */
class BreakCopyTest {

    @Test fun `the fuse and its refusals speak of a break`() {
        assertEquals("Your other device started this break. It ends on both at the same time.", SessionText.FUSE_SHARED_BY_OTHER)
        assertEquals("Your other device is taking a break with you. A break on both can't be undone.", SessionText.FUSE_SHARED_MINE)
        assertEquals("You've used today's break. This one runs to the end.", SessionText.BAIL_REFUSED)
    }

    @Test fun `one story about undoing a break, wherever it is told`() {
        assertEquals("Keep going keeps your break for later. Once you take it, it can't be undone.", SessionText.BREAK_RULES)
        assertEquals("It uses today's break on all your devices.", SessionText.BAIL_SHARED_WARNING)
        // A break on the account has no keep going, so the bar and the widget don't offer it.
        assertEquals("Ending in 0:42 on all your devices", SessionText.fuseBar(42_000, shared = true))
        assertEquals("Ends on all your devices", WidgetModel.session(listOf("YouTube"), "3:40 pm", fuse = true, fuseShared = true).endsAt)
    }

    @Test fun `stored values keep their old names`() {
        assertEquals("bailed-out", Status.BAILED_OUT)
    }

    /**
     * No user-facing string in the app says "bail out", "bailing out", "bailed out" or "bail-out(s)". Only string
     * literals in Kotlin and the text left in XML once comments are gone are checked; a literal on a Log line is not
     * user-facing, and neither is [LOG_ONLY].
     */
    @Test fun `no user-facing string says bail out`() {
        val root = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val literal = Regex("\"((?:[^\"\\\\\\n]|\\\\.)*)\"")
        val words = Regex("\\b[Bb]ail(?:ing|ed)? out\\b|\\b[Bb]ail-outs?\\b")
        val xmlComment = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
        val found = mutableListOf<String>()
        root.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "xml") }.forEach { f ->
            val text = f.readText(Charsets.UTF_8)
            if (f.extension == "xml") {
                if (words.containsMatchIn(xmlComment.replace(text, ""))) found += f.name
                return@forEach
            }
            text.lines().forEachIndexed { i, line ->
                val code = line.trimStart()
                if (code.startsWith("//") || code.startsWith("*") || code.startsWith("/*")) return@forEachIndexed
                if (code.startsWith("Log.") || code.contains(" Log.")) return@forEachIndexed
                for (m in literal.findAll(line)) {
                    if (words.containsMatchIn(m.groupValues[1]) && "${f.name}: ${m.value}" !in LOG_ONLY) found += "${f.name}:${i + 1}: ${m.value}"
                }
            }
        }
        assertTrue("still says bail out:\n" + found.joinToString("\n"), found.isEmpty())
    }

    private companion object {
        /** BlockerService.finish's reason: it only goes to Log.i ("service finish: bailed out"). */
        val LOG_ONLY = setOf("BlockerService.kt: \"bailed out\"")
    }
}
