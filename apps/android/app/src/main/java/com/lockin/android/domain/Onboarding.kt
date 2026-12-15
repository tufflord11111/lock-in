package com.lockin.android.domain

import java.util.Locale
import kotlin.math.roundToLong

/** The first-run question: how much of a normal day the phone takes. Stored as hours. */
enum class BaselineOption(val label: String, val hours: Double) {
    UnderOne("Under 1 hour", 0.5),
    OneToTwo("1–2 hours", 1.5),
    TwoToFour("2–4 hours", 3.0),
    OverFour("More than 4 hours", 5.0),
    ;

    companion object {
        fun forHours(hours: Double?): BaselineOption? = entries.firstOrNull { it.hours == hours }
    }
}

/**
 * "what would you do with even half of that back?" Up to 3 picks (WhyAnswer), kept on the phone. 0.6 shows them as
 * [chip06] in [ORDER_06] and says them back as [phrase06] ("About 17 h back for training").
 */
enum class Why(val label: String, val chip06: String, val phrase06: String) {
    Study("study", "Study", "study"),
    Build("build my thing", "Work", "work"),
    Sleep("sleep", "Sleep", "sleep"),
    Train("train", "Training", "training"),
    People("people I love", "Family", "family"),
    Other("something else", "Something else", "something else"),
    ;

    companion object {
        /** 0.6's chips: Study, Work, Training, Family, Sleep, Something else. */
        val ORDER_06 = listOf(Study, Build, Train, People, Sleep, Other)
    }
}

/** The weekly goal on the deal screen. No default: the user has to choose one. */
enum class WeeklyGoal(val sessions: Int, val label: String) {
    Easy(3, "Easy start"),
    Weekdays(5, "Weekdays"),
    Daily(7, "Every day"),
    ;

    companion object {
        fun forSessions(n: Int?): WeeklyGoal? = entries.firstOrNull { it.sessions == n }
    }
}

object DealCopy {
    /** How long "Hold to commit" is held. */
    const val HOLD_MS = 1_500L
}

object PickerCopy {
    fun button(count: Int): String = when (count) {
        0 -> "Pick at least one app"
        1 -> "Block 1 app"
        else -> "Block $count apps"
    }
}
