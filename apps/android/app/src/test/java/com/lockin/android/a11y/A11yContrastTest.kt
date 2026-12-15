package com.lockin.android.a11y

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.NotebookText
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WCAG contrast for the text colours the 0.6 screens use, on the fills they sit on: 4.5:1 for body text, 3:1 for
 * text of 24 sp and up. Ink.primary, Ink.red and Ink.orange are fills and rings only (never text), so they're not here.
 */
class A11yContrastTest {
    private fun ratio(fg: Color, bg: Color): Double {
        val a = fg.luminance() + 0.05
        val b = bg.luminance() + 0.05
        return maxOf(a, b).toDouble() / minOf(a, b).toDouble()
    }

    private fun check(name: String, fg: Color, bg: Color, min: Double) {
        val r = ratio(fg, bg)
        assertTrue("$name: ${"%.2f".format(r)}:1 < $min:1", r >= min)
    }

    @Test fun `body text is at least 4_5 to 1 on every fill it sits on`() {
        for ((bgName, bg) in listOf("paper" to Ink.paper, "card" to Ink.card)) {
            check("ink on $bgName", Ink.ink, bg, 4.5)
            check("secondary on $bgName", Ink.secondary, bg, 4.5)
            check("label on $bgName", Ink.label, bg, 4.5)
        }
        check("onPrimary on the primary button", Ink.onPrimary, Ink.primary, 4.5)
        check("ink on a picked (accent) tile", Ink.ink, Ink.accent, 4.5)
        check("ink on a pink sticker", Ink.ink, Ink.pink, 4.5)
    }

    @Test fun `the text styles use those colours`() {
        assertTrue(NotebookText.body.color == Ink.ink)
        assertTrue(NotebookText.h1.color == Ink.ink)
        assertTrue(NotebookText.secondary.color == Ink.secondary)
        assertTrue(NotebookText.label.color == Ink.label)
    }
}
