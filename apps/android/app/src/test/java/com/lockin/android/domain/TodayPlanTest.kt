package com.lockin.android.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** Plan's "Today": what's on today, in order, and where each one stands. */
class TodayPlanTest {
    private val nb = '\u00A0'
    private fun at(day: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, day, h, m, 0, 0, ZoneId.of("Asia/Singapore")) // 14 Dec 2026 is a Monday
    private val night = Schedule("first-run-night", (1..7).toSet(), 22 * 60 + 30, 7 * 60)
    private val focus = Schedule("mine", setOf(1, 2), 9 * 60, 10 * 60)
    private val evening = Schedule("eve", setOf(1), 19 * 60, 20 * 60)
    private fun labels(now: ZonedDateTime) = TodayPlan.rows(listOf(evening, night, focus), now, false).map { it.time to it.label }

    @Test fun `in order, with last night's, and Earlier, Now, Next`() {
        assertEquals(
            listOf("Until 7:00 am" to "Earlier", "9–10${nb}am" to "Now", "7–8${nb}pm" to "Next", "10:30${nb}pm–7${nb}am" to null),
            labels(at(14, 9, 30)),
        )
        assertEquals(listOf("Now", "Next", null, null), labels(at(14, 6)).map { it.second })
        assertEquals("tonight's runs on past midnight", listOf("Earlier", "Earlier", "Earlier", "Now"), labels(at(14, 23)).map { it.second })
    }

    @Test fun `only today's, and only the ones that are on`() {
        assertEquals("Wednesday: the night ones", 2, labels(at(16, 12)).size)
        assertEquals(emptyList<TodayPlan.Row>(), TodayPlan.rows(listOf(focus), at(16, 12), false))
        assertEquals(emptyList<TodayPlan.Row>(), TodayPlan.rows(listOf(focus.copy(enabled = false)), at(14, 8), false))
        assertEquals("ended at midnight: not today's", 0, TodayPlan.rows(listOf(Schedule("x", setOf(7), 23 * 60, 0)), at(14, 8), false).size)
    }

    @Test fun `named like the parrot names them, in the phone's clock`() {
        assertEquals(listOf("Your schedule"), TodayPlan.rows(listOf(focus), at(14, 8), true).map { it.name })
        assertEquals("9:00–10:00", TodayPlan.rows(listOf(focus), at(14, 8), true).single().time)
    }
}
