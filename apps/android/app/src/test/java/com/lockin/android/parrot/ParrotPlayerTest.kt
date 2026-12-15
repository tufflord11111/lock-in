package com.lockin.android.parrot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** The player against the real manifest: speeds from parrot@2x.json, pet once per tap, intro rows before base. */
class ParrotPlayerTest {
    private val sheet = ParrotSheet.parse(File("src/main/assets/parrot/parrot@2x.json").readText())

    @Test fun `rows and speeds come from the manifest`() {
        for (row in listOf("idle", "idle_blink", "idle_preen", "peck", "wake", "happy", "pet")) assertTrue(row, sheet.has(row))
        assertEquals(6.0, sheet.row("idle").fps, 0.0)
        assertEquals(10.0, sheet.row("peck").fps, 0.0)
        assertEquals(10.0, sheet.row("happy").fps, 0.0)
    }

    @Test fun `a tap while it is petting changes nothing`() {
        val p = ParrotPlayer(sheet, "idle")
        p.start(0)
        p.pet(100)
        val mid = p.at(400)
        p.pet(400) // a second tap mid-pet
        assertEquals(mid, p.at(400))
        assertEquals("pet", p.at(900).row)
        // Played once, then back to idle.
        val petMs = (1000 * 8 / sheet.row("pet").fps).toLong() // 6 frames with the 2-frame loop stretch twice
        assertEquals("idle", p.at(100 + petMs + 50).row)
    }

    @Test fun `wake plays once, then the happy hop`() {
        val p = ParrotPlayer(sheet, "happy", intro = listOf("wake"))
        p.start(0)
        assertEquals("wake", p.at(0).row)
        val wakeMs = (1000 * sheet.row("wake").rects.size / sheet.row("wake").fps).toLong()
        assertEquals("wake", p.at(wakeMs - 10).row)
        assertEquals("happy", p.at(wakeMs + 10).row)
        // The intro never comes back: happy repeats after its rest.
        assertEquals("happy", p.at(wakeMs + 10_000).row)
    }

    @Test fun `idle fidgets include a peck`() {
        val seen = mutableSetOf<String>()
        val p = ParrotPlayer(sheet, "idle", listOf("idle_blink", "idle_preen", "peck"), Random(7), fidgetEveryMs = 1_000L..1_000L)
        p.start(0)
        var t = 0L
        while (t < 60_000) {
            seen += p.at(t).row
            t += 33
        }
        assertTrue(seen.toString(), seen.containsAll(listOf("idle", "idle_blink", "idle_preen", "peck")))
    }

    @Test fun `with animations off it holds frame 0`() {
        assertEquals(Pick("idle", 0), ParrotPlayer(sheet, "idle").still())
        assertEquals(Pick("happy", 0), ParrotPlayer(sheet, "happy", intro = listOf("wake")).still())
    }
}
