package com.lockin.android.parrot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** Which state plays what, against the real manifest (parrot@2x.json): order, rows, and the still frames. */
class ChoreoTest {
    private val sheet = ParrotSheet.parse(File("src/main/assets/parrot/parrot@2x.json").readText())
    private fun ms(row: String) = (1000 * sheet.row(row).rects.size / sheet.row(row).fps).toLong()

    @Test fun `every state maps to its rows`() {
        val table = mapOf(
            ParrotMoment.SessionStart to Act("sleep", listOf("wake", "takeoff", "fly", "land", "yawn")),
            ParrotMoment.Session to Act("sleep"),
            ParrotMoment.CameBack to Act("sleep", listOf("happy"), still = "happy"),
            ParrotMoment.Block to Act("talk"),
            ParrotMoment.BailSheet to Act("sad"),
            ParrotMoment.Fuse to Act("droopy_idle"),
            ParrotMoment.Finish to Act("idle", listOf("wake", "happy", "takeoff", "fly", "land"), still = "happy"),
            ParrotMoment.Agreed to Act("idle", listOf("happy"), still = "happy"),
            // 0.6
            ParrotMoment.RingStart to Act("sleep", listOf("takeoff", "fly", "land")),
            ParrotMoment.AfterBreak to Act("droopy_idle"),
        )
        assertEquals(ParrotMoment.entries.toSet(), table.keys)
        for ((moment, act) in table) assertEquals(moment.name, act, Choreo.act(moment))
    }

    @Test fun `every row it names is in the manifest`() {
        for (m in ParrotMoment.entries) {
            val a = Choreo.act(m)
            for (row in a.intro + a.fidgets + a.base + a.still) assertTrue("$m: $row", sheet.has(row))
        }
    }

    /** Plays [p] from 0 and returns the rows in the order they showed, each once. */
    private fun rows(p: ParrotPlayer, untilMs: Long): List<String> {
        p.start(0)
        val seen = mutableListOf<String>()
        var t = 0L
        while (t <= untilMs) {
            val r = p.at(t).row
            if (seen.lastOrNull() != r) seen += r
            t += 10
        }
        return seen
    }

    @Test fun `session start - wake, takeoff, fly, land, yawn once each, then sleep`() {
        val p = ParrotPlayer.of(sheet, Choreo.act(ParrotMoment.SessionStart), Random(1))
        val intro = listOf("wake", "takeoff", "fly", "land", "yawn").sumOf { ms(it) }
        // Long enough to see the whole intro and some sleep, short of the first blink.
        assertEquals(listOf("wake", "takeoff", "fly", "land", "yawn", "sleep"), rows(p, intro + 5_000))
    }

    @Test fun `during a session it only sleeps - no blink, ever`() {
        val p = ParrotPlayer.of(sheet, Choreo.act(ParrotMoment.Session), Random(7))
        assertEquals(listOf("sleep"), rows(p, 10 * 60_000))
        // And after the start sequence and the come-back hop, sleep is all that follows.
        assertEquals("sleep", rows(ParrotPlayer.of(sheet, Choreo.act(ParrotMoment.SessionStart), Random(3)), 10 * 60_000).last())
        assertTrue(Choreo.act(ParrotMoment.CameBack).fidgets.isEmpty())
    }

    @Test fun `keep going - one happy hop, then asleep`() {
        val p = ParrotPlayer.of(sheet, Choreo.act(ParrotMoment.CameBack), Random(1))
        assertEquals(listOf("happy", "sleep"), rows(p, ms("happy") + 5_000))
    }

    @Test fun `finish - wake, happy, then flies back and sits`() {
        val p = ParrotPlayer.of(sheet, Choreo.act(ParrotMoment.Finish), Random(1))
        val intro = listOf("wake", "happy", "takeoff", "fly", "land").sumOf { ms(it) }
        assertEquals(listOf("wake", "happy", "takeoff", "fly", "land", "idle"), rows(p, intro + 3_000))
    }

    @Test fun `block, sheet and fuse hold their one row`() {
        for ((m, row) in listOf(ParrotMoment.Block to "talk", ParrotMoment.BailSheet to "sad", ParrotMoment.Fuse to "droopy_idle")) {
            assertEquals(m.name, listOf(row), rows(ParrotPlayer.of(sheet, Choreo.act(m)), 20_000))
        }
    }

    @Test fun `with animations removed - frame 0 of each state, no sequence`() {
        val still = mapOf(
            ParrotMoment.SessionStart to "sleep", ParrotMoment.Session to "sleep", ParrotMoment.CameBack to "happy",
            ParrotMoment.Block to "talk", ParrotMoment.BailSheet to "sad", ParrotMoment.Fuse to "droopy_idle",
            ParrotMoment.Finish to "happy", ParrotMoment.Agreed to "happy",
        )
        for ((m, row) in still) assertEquals(m.name, Pick(row, 0), ParrotPlayer.of(sheet, Choreo.act(m)).still())
    }

    @Test fun `agreeing to the rules - one happy hop, then it sits`() {
        val p = ParrotPlayer.of(sheet, Choreo.act(ParrotMoment.Agreed), Random(1))
        assertEquals(listOf("happy", "idle"), rows(p, ms("happy") + 2_000))
        assertEquals(ms("happy"), Choreo.introMs(sheet, Choreo.act(ParrotMoment.Agreed)))
    }

    @Test fun `the session screen starts the sequence only when fresh`() {
        assertEquals(ParrotMoment.SessionStart, Choreo.session(sinceStartMs = 500, sinceKeepGoingMs = null))
        assertEquals(ParrotMoment.Session, Choreo.session(sinceStartMs = Choreo.JUST_MS, sinceKeepGoingMs = null))
        assertEquals(ParrotMoment.Session, Choreo.session(sinceStartMs = null, sinceKeepGoingMs = null))
        assertEquals(ParrotMoment.Session, Choreo.session(sinceStartMs = -1, sinceKeepGoingMs = null))
        // Back from the fuse: the hop wins, and goes stale like the start does.
        assertEquals(ParrotMoment.CameBack, Choreo.session(sinceStartMs = 500, sinceKeepGoingMs = 300))
        assertEquals(ParrotMoment.Session, Choreo.session(sinceStartMs = 60_000, sinceKeepGoingMs = 9_000))
    }
}
