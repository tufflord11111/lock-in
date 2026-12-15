package com.lockin.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** The home-screen widget's words and which parts show at each size. */
class WidgetModelTest {
    private val zone = ZoneId.of("Asia/Singapore")
    private fun at(day: String, hour: Int = 10, minute: Int = 0) =
        LocalDate.parse(day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
    private fun done(day: String, min: Long = 25, hour: Int = 10, minute: Int = 0) =
        SessionEntry("a-${at(day, hour, minute)}", at(day, hour, minute) + min * 60_000, at(day, hour, minute), min * 60_000, min * 60_000, "complete")
    private fun bailed(day: String) = SessionEntry("b-${at(day)}", at(day) + 180_000, at(day), 25 * 60_000, 3 * 60_000, "bailed-out")

    // Sizes and panels
    @Test fun `2x2 is small, 4x2 medium, 4x3 large`() {
        assertEquals(WidgetSize.Small, WidgetModel.sizeFor(130, 130))
        assertEquals(WidgetSize.Small, WidgetModel.sizeFor(200, 300))
        assertEquals(WidgetSize.Medium, WidgetModel.sizeFor(280, 130))
        // Pixel launcher: 4x2 is about 223dp tall, 4x3 about 335dp.
        assertEquals(WidgetSize.Medium, WidgetModel.sizeFor(380, 223))
        assertEquals(WidgetSize.Large, WidgetModel.sizeFor(380, 335))
    }

    @Test fun `small never flips, medium and large flip all three panels`() {
        assertEquals(emptyList<WidgetPanel>(), WidgetModel.panels(WidgetSize.Small))
        assertEquals(listOf(WidgetPanel.Today, WidgetPanel.Streak, WidgetPanel.Week), WidgetModel.panels(WidgetSize.Medium))
        assertEquals(listOf(WidgetPanel.Today, WidgetPanel.Streak, WidgetPanel.Week), WidgetModel.panels(WidgetSize.Large))
    }

    @Test fun `each size adds to the one below`() {
        assertFalse(WidgetModel.showsWeekLine(WidgetSize.Small))
        assertTrue(WidgetModel.showsWeekLine(WidgetSize.Medium))
        assertFalse(WidgetModel.showsBars(WidgetSize.Medium) || WidgetModel.showsLast(WidgetSize.Medium))
        assertTrue(WidgetModel.showsBars(WidgetSize.Large) && WidgetModel.showsLast(WidgetSize.Large))
    }

    @Test fun `the flip is about three minutes`() = assertEquals(180_000, WidgetModel.FLIP_MS)

    // Streak text
    @Test fun `streak and best streak`() {
        val log = listOf(done("2026-11-20"), done("2026-11-21"), done("2026-11-22"), done("2026-12-06"), done("2026-12-07"))
        val v = WidgetModel.of(log, at("2026-12-07", 20), zone, false, 5, null)
        assertEquals("2-day streak", v.streak)
        assertEquals("Best: 3 days", v.best)
        assertEquals("Best: 1 day", WidgetModel.best(1))
        assertEquals("Best: none yet", WidgetModel.best(0))
        assertEquals("No streak yet", WidgetModel.of(emptyList(), at("2026-12-07"), zone, false, 5, null).streak)
    }

    @Test fun `bail-outs don't count toward the best streak`() =
        assertEquals(1, WidgetModel.bestStreak(listOf(done("2026-12-01"), bailed("2026-12-02"), done("2026-12-03")), zone))

    // Week text
    @Test fun `past the weekly goal the widget says goal met, not 2 of 1`() {
        val log = listOf(done("2026-12-07", 25, hour = 9), done("2026-12-07", 25, hour = 14))
        assertEquals("2 sessions this week · goal met ✓", WidgetModel.of(log, at("2026-12-07", 20), zone, false, 1, null).week)
        assertEquals("This week: 2 of 2 sessions", WidgetModel.of(log, at("2026-12-07", 20), zone, false, 2, null).week)
    }

    @Test fun `week line, focused time and today`() {
        // Monday 7 Dec 2026 and Sunday 6 Dec: only Monday is this week.
        val log = listOf(done("2026-12-06", 60), done("2026-12-07", 25, hour = 9, minute = 47), done("2026-12-07", 70, hour = 14))
        val v = WidgetModel.of(log, at("2026-12-07", 20), zone, false, 5, "Tue 9:00 am")
        assertEquals("This week: 2 of 5 sessions", v.week)
        assertEquals("95 min today", v.today)
        assertEquals("1 h 35 min focused this week", v.weekFocused)
        assertEquals("Next: Tue 9:00 am", v.next)
        assertEquals("Last: 2:00 pm · 70 min · Done", v.last)
        assertEquals(7, v.bars.size)
    }

    @Test fun `focused time never says saved`() {
        assertEquals("35 min focused this week", WidgetModel.focused(35))
        assertEquals("2 h focused this week", WidgetModel.focused(120))
        assertEquals("0 min focused this week", WidgetModel.focused(0))
        assertFalse(WidgetModel.focused(95).contains("saved"))
    }

    @Test fun `last session line`() {
        val monday = at("2026-12-07", 20)
        assertEquals("9:47 am · 25 min · Done", WidgetModel.last(done("2026-12-07", 25, 9, 47), zone, false, monday))
        assertEquals("10:00 · 25 min · Took a break", WidgetModel.last(bailed("2026-12-07"), zone, true, monday))
        assertNull(WidgetModel.of(emptyList(), at("2026-12-07"), zone, false, null, null).last)
    }

    @Test fun `last session from another day names the day`() {
        val monday = at("2026-12-07", 20)
        assertEquals("Thu 9:47 am · 25 min · Done", WidgetModel.last(done("2026-12-03", 25, 9, 47), zone, false, monday))
        assertEquals("Sun 10:00 · 25 min · Took a break", WidgetModel.last(bailed("2026-12-06"), zone, true, monday))
        // Through the whole view: Thursday's session seen on Monday.
        assertEquals("Last: Thu 9:47 am · 25 min · Done", WidgetModel.of(listOf(done("2026-12-03", 25, 9, 47)), monday, zone, false, 5, null).last)
    }

    @Test fun `large bars take the height the rest of the layout leaves`() {
        assertEquals(72, WidgetModel.largeBarsDp(WidgetModel.TALL_DP))
        assertEquals(147, WidgetModel.largeBarsDp(335))
        assertEquals(44, WidgetModel.largeBarsDp(150)) // never squashed flat
    }

    // Session mode
    @Test fun `session mode names the first blocked app and counts the rest`() {
        val s = WidgetModel.session(listOf("YouTube", "Instagram", "TikTok"), "3:40 pm", fuse = false)
        assertEquals("Locked in", s.title)
        assertEquals("YouTube +2", s.blocked)
        assertEquals("Until 3:40 pm", s.endsAt)
        assertEquals("YouTube", WidgetModel.blocked(listOf("YouTube")))
        assertEquals("Nothing blocked", WidgetModel.blocked(emptyList()))
    }

    @Test fun `session mode while the fuse burns sends you to the app, with no bail-out here`() {
        val s = WidgetModel.session(listOf("YouTube"), "3:40 pm", fuse = true)
        assertEquals("Taking a break", s.title)
        assertEquals("Open Lock-In to keep going", s.endsAt)
    }
}
