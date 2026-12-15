package com.lockin.android.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The free-week reminder's notice period, in Singapore working days (Mon-Fri, minus gazetted public holidays):
 * at least 3 and at most 14 before the end. Preferred: trial start + 2 days (5 calendar days before the end).
 */
class TrialReminderTest {
    private val sg = ZoneId.of("Asia/Singapore")
    private val day = TrialReminder.DAY_MS

    private fun at(y: Int, m: Int, d: Int, h: Int = 10) = ZonedDateTime.of(y, m, d, h, 0, 0, 0, sg).toInstant().toEpochMilli()
    private fun date(ms: Long) = SgWorkingDays.date(ms)

    @Test fun `a trial ending on a Monday - start + 2 leaves only Thu and Fri, so the reminder moves to Tuesday`() {
        // Starts Mon 7 Dec 2026 10:00, ends Mon 14 Dec 2026 10:00 (no holiday that week).
        val end = at(2026, 12, 14)
        val start = end - 7 * day
        assertEquals("Start + 2 (Wed 9 Dec) leaves Thu 10, Fri 11", 2, SgWorkingDays.between(start + 2 * day, end))
        val due = TrialReminder.due(end)
        assertEquals(LocalDate.of(2026, 12, 8), date(due))
        assertEquals("the same time of day", at(2026, 12, 8), due)
        assertEquals("Wed 9, Thu 10, Fri 11", 3, SgWorkingDays.between(due, end))
        assertTrue(TrialReminder.inWindow(due, end))
    }

    @Test fun `a public holiday in the window - Deepavali's Monday in lieu moves the reminder to the trial start`() {
        // Starts Thu 5 Nov 2026, ends Thu 12 Nov 2026. Mon 9 Nov is Deepavali's day in lieu (8 Nov was a Sunday).
        val end = at(2026, 11, 12)
        val start = end - 7 * day
        assertFalse(SgWorkingDays.isWorkingDay(LocalDate.of(2026, 11, 9)))
        assertEquals("Start + 2 (Sat 7 Nov) leaves Tue 10, Wed 11", 2, SgWorkingDays.between(start + 2 * day, end))
        assertEquals("Fri 6 Nov leaves the same two", 2, SgWorkingDays.between(start + day, end))
        val due = TrialReminder.due(end)
        assertEquals("Thu 5 Nov: Fri 6, Tue 10, Wed 11", start, due)
        assertEquals(3, SgWorkingDays.between(due, end))
        assertTrue(TrialReminder.inWindow(due, end))
    }

    @Test fun `without the holiday the same week keeps start + 2`() {
        // The same weekdays a week later: starts Thu 12 Nov, ends Thu 19 Nov 2026, no holiday.
        val end = at(2026, 11, 19)
        assertEquals(end - 5 * day, TrialReminder.due(end))
        assertEquals("Mon 16, Tue 17, Wed 18", 3, SgWorkingDays.between(TrialReminder.due(end), end))
    }

    @Test fun `every trial ending in 2026 and 2027 - in the window whenever the week allows it, else at the start`() {
        var t = at(2026, 1, 8, 0)
        val last = at(2027, 12, 31, 23)
        var short = 0
        while (t <= last) {
            val start = t - 7 * day
            val due = TrialReminder.due(t)
            assertTrue("never before the trial starts", due >= start)
            assertTrue("never after start + 2", due <= start + 2 * day)
            assertTrue("at most 14 working days", SgWorkingDays.between(due, t) <= TrialReminder.MAX_WORKING_DAYS)
            if (SgWorkingDays.between(start, t) >= TrialReminder.MIN_WORKING_DAYS) {
                assertTrue("${date(t)}: in the window", TrialReminder.inWindow(due, t))
                // The latest such moment: one day later would leave too few (or be later than start + 2).
                val later = due + day
                assertTrue("${date(t)}: as late as allowed", later > start + 2 * day || SgWorkingDays.between(later, t) < 3)
            } else {
                assertEquals("${date(t)}: the week can't give 3; the earliest there is", start, due)
                short++
            }
            t += 60 * 60_000L
        }
        // Only weeks with two weekday holidays, e.g. Chinese New Year 2026 (Tue 17, Wed 18 Feb).
        assertTrue(short > 0)
    }

    @Test fun `Chinese New Year 2026 - a week ending Mon 23 Feb has only Thu and Fri, so the reminder comes at the start`() {
        val end = at(2026, 2, 23)
        assertEquals(2, SgWorkingDays.between(end - 7 * day, end))
        assertEquals(end - 7 * day, TrialReminder.due(end))
    }

    @Test fun `working days - weekends and the gazetted holidays are not, the day itself never counts`() {
        assertFalse(SgWorkingDays.isWorkingDay(LocalDate.of(2026, 12, 12))) // Saturday
        assertFalse(SgWorkingDays.isWorkingDay(LocalDate.of(2026, 12, 25))) // Christmas
        assertFalse(SgWorkingDays.isWorkingDay(LocalDate.of(2027, 2, 8))) // CNY Monday in lieu
        assertTrue(SgWorkingDays.isWorkingDay(LocalDate.of(2026, 12, 14))) // Monday
        assertEquals(0, SgWorkingDays.between(at(2026, 12, 14, 1), at(2026, 12, 14, 23)))
        assertEquals("Tue 15 only", 1, SgWorkingDays.between(at(2026, 12, 14, 23), at(2026, 12, 16, 1)))
        assertEquals(setOf(2026, 2027), SgWorkingDays.YEARS)
    }

}
