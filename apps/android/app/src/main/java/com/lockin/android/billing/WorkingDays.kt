package com.lockin.android.billing

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Singapore working days: Monday to Friday, minus the gazetted public holidays (including the Monday in lieu when one
 * falls on a Sunday). Used for the trial reminder's notice period (CPFTA opt-out rules: at least 3 and at most 14
 * working days before the free week ends).
 *
 * The dates are MOM's gazetted lists: mom.gov.sg press releases "Public holidays for 2026" (16 Jun 2025) and
 * "Public holidays for 2027" (18 Jun 2026). MOM marks Hari Raya Puasa and Hari Raya Haji 2026 "subject to
 * confirmation". Add each new year when MOM publishes it (usually in June); a year not listed here counts weekends only.
 */
object SgWorkingDays {
    val ZONE: ZoneId = ZoneId.of("Asia/Singapore")

    val HOLIDAYS: Set<LocalDate> = listOf(
        // 2026
        "2026-01-01", // New Year's Day
        "2026-02-17", "2026-02-18", // Chinese New Year
        "2026-03-21", // Hari Raya Puasa (Saturday)
        "2026-04-03", // Good Friday
        "2026-05-01", // Labour Day
        "2026-05-27", // Hari Raya Haji
        "2026-05-31", "2026-06-01", // Vesak Day (Sunday), Monday in lieu
        "2026-08-09", "2026-08-10", // National Day (Sunday), Monday in lieu
        "2026-11-08", "2026-11-09", // Deepavali (Sunday), Monday in lieu
        "2026-12-25", // Christmas Day
        // 2027
        "2027-01-01", // New Year's Day
        "2027-02-06", "2027-02-07", "2027-02-08", // Chinese New Year (Sat, Sun), Monday in lieu
        "2027-03-10", // Hari Raya Puasa
        "2027-03-26", // Good Friday
        "2027-05-01", // Labour Day (Saturday)
        "2027-05-17", // Hari Raya Haji
        "2027-05-20", // Vesak Day
        "2027-08-09", // National Day
        "2027-10-28", // Deepavali
        "2027-12-25", // Christmas Day (Saturday)
    ).map(LocalDate::parse).toSet()

    /** The years whose holidays are listed. */
    val YEARS: Set<Int> = HOLIDAYS.map { it.year }.toSet()

    fun isWorkingDay(d: LocalDate): Boolean =
        d.dayOfWeek != DayOfWeek.SATURDAY && d.dayOfWeek != DayOfWeek.SUNDAY && d !in HOLIDAYS

    fun date(epochMs: Long): LocalDate = Instant.ofEpochMilli(epochMs).atZone(ZONE).toLocalDate()

    /**
     * Whole working days between two moments, counting neither the day of [from] nor the day of [to] (Singapore
     * dates): the strict reading, so a notice sent any time on a day never counts that day.
     */
    fun between(from: Long, to: Long): Int {
        var d = date(from).plusDays(1)
        val end = date(to)
        var n = 0
        while (d.isBefore(end)) {
            if (isWorkingDay(d)) n++
            d = d.plusDays(1)
        }
        return n
    }
}
