package com.lockin.android.parrot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 0.6 L.White's moves (docs/spec/PARROT.md, "L.White's moves"), against the real manifest. */
class LWhiteMovesTest {
    private val sheet = ParrotSheet.parse(File("src/main/assets/parrot/parrot@2x.json").readText())
    private fun ms(row: String) = (1000 * sheet.row(row).rects.size / sheet.row(row).fps).toLong()

    @Test fun `a tap plays the happy hop once, then back to idle`() {
        val p = ParrotPlayer(sheet, "idle")
        p.start(0)
        p.once(100, "happy")
        assertEquals("happy", p.at(110).row)
        assertEquals("idle", p.at(100 + ms("happy") + 20).row)
    }

    @Test fun `a drag holds the drag row as long as the finger is down, then it lands`() {
        val p = ParrotPlayer(sheet, "sleep")
        p.start(0)
        p.hold(100, "drag")
        // Long past the row's length: still dragging, looping.
        assertEquals("drag", p.at(100 + 20 * ms("drag")).row)
        // Taps and pets wait while it is held.
        p.once(200, "happy")
        p.pet(200)
        assertEquals("drag", p.at(300).row)
        p.release(5_000, "land")
        assertEquals("land", p.at(5_010).row)
        assertEquals("sleep", p.at(5_000 + ms("land") + 20).row)
    }

    @Test fun `RingStart takes off, flies, lands, then sleeps, and the flight is the takeoff and fly rows`() {
        val act = Choreo.act(ParrotMoment.RingStart)
        assertEquals(listOf("takeoff", "fly", "land"), act.intro)
        assertEquals("sleep", act.base)
        assertEquals(ms("takeoff") + ms("fly"), Choreo.flightMs(sheet, act))
        assertEquals("droopy_idle", Choreo.act(ParrotMoment.AfterBreak).base)
    }

    @Test fun `the 0_6 session screen flies in only right after Lock in`() {
        assertEquals(ParrotMoment.RingStart, Choreo.session06(sinceStartMs = 1_000, sinceKeepGoingMs = null))
        assertEquals(ParrotMoment.Session, Choreo.session06(sinceStartMs = 60_000, sinceKeepGoingMs = null))
        assertEquals(ParrotMoment.CameBack, Choreo.session06(sinceStartMs = 60_000, sinceKeepGoingMs = 1_000))
    }

    @Test fun `hold and rub - the pet row runs into its stretch and loops it while held, then plays out`() {
        val loop = sheet.meta.loops.getValue("pet")
        val fps = sheet.row("pet").fps
        val p = ParrotPlayer(sheet, "idle")
        p.start(0)
        p.petHold(1_000)
        assertEquals(Pick("pet", 0), p.at(1_000))
        // Long after the row would have ended: still in the stretch (eyes shut, leaning in).
        val late = p.at(1_000 + 30_000)
        assertEquals("pet", late.row)
        assertTrue(late.frame in loop.from..loop.to)
        // A drag or a tap changes nothing while it's held.
        p.once(31_100, "happy")
        assertEquals("pet", p.at(31_200).row)
        p.petRelease(40_000)
        assertEquals(Pick("pet", loop.to + 1), p.at(40_000))
        val rest = ((sheet.row("pet").rects.size - loop.to - 1) * 1000 / fps).toLong()
        assertEquals("idle", p.at(40_000 + rest + 20).row)
    }
}
