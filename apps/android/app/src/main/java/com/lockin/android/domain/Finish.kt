package com.lockin.android.domain

import java.net.URLEncoder
import java.time.ZoneId

/** What the finish screen shows for a session that just ended. */
sealed interface FinishKind {
    /** Ran to the end: "locked in." and the minutes. */
    data object Completed : FinishKind

    /** Bailed out (never earns minutes), or stopped with nothing counted. */
    data object NotCounted : FinishKind

    /** Stopped early (killed, restarted, a permission turned off, never a bail-out) with some minutes still counted. */
    data class StoppedEarly(val countedMinutes: Long) : FinishKind
}

/**
 * The finish screen, shown once after every session, then Home. Completed sessions celebrate; anything else is calm
 * and never shames. All of it is local: the block-screen count never leaves the phone.
 */
object FinishCopy {
    const val DONE = "Done"

    fun kind(e: SessionEntry): FinishKind = when (e.status) {
        Status.COMPLETED -> FinishKind.Completed
        // Bail-outs never earn minutes (desktop's rule too: bailedOut means 0), so never "still count".
        Status.BAILED_OUT -> FinishKind.NotCounted
        else -> if (e.countedMin > 0) FinishKind.StoppedEarly(e.countedMin) else FinishKind.NotCounted
    }



    /** "2 of 5 this week"; past the goal, "6 sessions this week · goal met ✓" rather than "6 of 5". */
    fun week(done: Int, goal: Int?): String = when {
        WeekGoal.met(done, goal) -> WeekGoal.metLine(done)
        goal != null -> "$done of $goal this week"
        else -> "$done this week"
    }
}

/** The weekly-goal screen: after the finish screen of the session that reaches the goal, once per week. */
object GoalCelebration {

    fun copy(sessions: Int): String = "Goal done: $sessions sessions this week."

    /**
     * The week (its Monday 00:00, local) to celebrate if [entry] is the completed session that reached [goal] this
     * week and that week hasn't been celebrated yet ([celebratedWeek]); else null.
     */
    fun due(entry: SessionEntry, log: List<SessionEntry>, goal: Int?, celebratedWeek: Long?, zone: ZoneId): Long? {
        if (goal == null || entry.scheduled || entry.status != Status.COMPLETED) return null
        val week = Progress.weekStart(entry.endedAt, zone)
        if (celebratedWeek == week) return null
        val done = log.count { !it.scheduled && it.status == Status.COMPLETED && it.endedAt in week..entry.endedAt }
        return if (done == goal) week else null
    }
}

/**
 * When the finish screen may ask Google Play for its review card. Play decides whether it actually shows (quota), so
 * nothing here ever shows a question, a button or anything else of our own.
 */
object ReviewRules {
    private const val DAY_MS = 24L * 60 * 60 * 1000
    /** After Play actually returned a review flow. */
    const val COOLDOWN_MS = 30 * DAY_MS
    /** After any request of ours, whether Play answered or not. */
    const val ASK_COOLDOWN_MS = 7 * DAY_MS
    /** After the finish screen's entry animation. */
    const val DELAY_MS = 1_500L

    /**
     * [lastLaunchWall]: when Play last returned a flow we launched. [lastAskWall]: when we last called
     * requestReviewFlow, success or failure.
     */
    fun eligible(
        status: String,
        completedSessions: Int,
        lastLaunchWall: Long?,
        now: Long,
        sessionRunning: Boolean,
        lastAskWall: Long? = null,
    ): Boolean {
        if (status != Status.COMPLETED || sessionRunning || completedSessions < 2) return false
        return waited(lastLaunchWall, now, COOLDOWN_MS) && waited(lastAskWall, now, ASK_COOLDOWN_MS)
    }

    // A stored time far in the future (the clock was wrong then) mustn't block it for good.
    private fun waited(last: Long?, now: Long, cooldown: Long): Boolean =
        last == null || now - last >= cooldown || last - now >= cooldown
}

/** Settings' "send feedback": an email with the app and Android version, nothing else. */
object FeedbackMail {
    const val TO = "support@lockinme.com"
    const val SUBJECT = "Lock-In feedback"

    fun body(appVersion: String, androidRelease: String, sdk: Int): String =
        "\n\n—\nLock-In $appVersion\nAndroid $androidRelease (API $sdk)"

    fun uri(appVersion: String, androidRelease: String, sdk: Int): String =
        "mailto:$TO?subject=${enc(SUBJECT)}&body=${enc(body(appVersion, androidRelease, sdk))}"

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
