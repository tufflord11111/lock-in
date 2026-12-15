package com.lockin.android.domain

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The preset lengths on Focus's start card (0.6, Focus A): 15 quick, 25, 50 flow, then the custom chip
 * (FocusLengths). DEV is for debug builds only; a release build never offers it.
 */
enum class SessionLength(val minutes: Int, val label: String, val debugOnly: Boolean = false) {
    Quick(15, "quick"),
    Classic(25, ""),
    Flow(50, "flow"),
    Dev(2, "DEV", debugOnly = true),
    ;

    val ms: Long get() = minutes * 60_000L

    companion object {
        fun choices(debug: Boolean): List<SessionLength> = entries.filter { debug || !it.debugOnly }

        fun forMinutes(minutes: Int?, debug: Boolean): SessionLength? = choices(debug).firstOrNull { it.minutes == minutes }
    }
}

/**
 * Everything a running session says about time. Remaining time comes from elapsedRealtime; the wall clock is used only
 * to say when that is, and it is read again on every tick, so "ends at" follows a clock change at once.
 */
object SessionText {

    /** When the deadline falls on the wall clock as it reads now. */
    fun endsAtWall(deadlineElapsed: Long, nowElapsed: Long, nowWall: Long): Long =
        nowWall + (deadlineElapsed - nowElapsed).coerceAtLeast(0)

    /** "3:40 pm", or "15:40" when the phone uses the 24-hour clock. */
    fun clock(wall: Long, zone: ZoneId, is24h: Boolean): String {
        val pattern = if (is24h) "H:mm" else "h:mm a"
        return DateTimeFormatter.ofPattern(pattern, Locale.US).format(Instant.ofEpochMilli(wall).atZone(zone)).lowercase(Locale.US)
    }

    /** Whole seconds left, rounded up so the ring never shows 0:00 while the session still runs. */
    private fun seconds(remainingMs: Long): Long = (remainingMs.coerceAtLeast(0) + 999) / 1000

    /** "18:42", or "1:02:03" past an hour. */
    fun countdown(remainingMs: Long): String {
        val s = seconds(remainingMs)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec) else String.format(Locale.ROOT, "%d:%02d", m, sec)
    }

    /** Whole minutes rounded up, or null at 1:00 and below ("Under a minute left"). One rule for every screen. */
    private fun minutesUp(remainingMs: Long): Long? = if (remainingMs > 60_000) (remainingMs + 59_999) / 60_000 else null

    /** The session screen and the block screen: "19 minutes left" at 18:42, then "Under a minute left". */
    fun minutesLeft(remainingMs: Long): String = minutesUp(remainingMs)?.let { "$it minutes left" } ?: "Under a minute left"

    /** The notification: same rounding, shorter words. */
    fun shortLeft(remainingMs: Long): String = minutesUp(remainingMs)?.let { "$it min left" } ?: "Under a minute left"

    fun label(lengthMinutes: Int): String = "Locked in · $lengthMinutes min"

    /** "your PC" or "your other phone", for a session another of the account's devices started ([from]: "pc"/"phone"). */
    fun source(from: String): String = if (from == "phone") "your other phone" else "your PC"

    /** "Locked in", or for a followed session "Locked in from your PC". */
    fun lockedIn(from: String? = null): String = if (from == null) "Locked in" else "Locked in from ${source(from)}"

    /**
     * The slim bar over every tab during a session: "Locked in · 18:42 left · YouTube +2". A session another device
     * started ([from]) says so: "Locked in from your PC · 18:42 left · YouTube +2".
     */
    fun bar(remainingMs: Long, apps: List<String>, from: String? = null): String {
        val head = "${lockedIn(from)} · ${countdown(remainingMs)} left"
        val first = apps.firstOrNull() ?: return head
        return "$head · $first" + if (apps.size > 1) " +${apps.size - 1}" else ""
    }

    /** The same bar while the bail-out fuse burns. A break on the account ([shared]) has no keep going to offer. */
    fun fuseBar(endsInMs: Long, shared: Boolean = false): String =
        "Ending in ${countdown(endsInMs)}" + if (shared) " on all your devices" else " · tap to keep going"

    fun until(clock: String, from: String? = null): String = "${lockedIn(from)} until $clock"

    fun overlayUntil(clock: String): String = "You're locked in until $clock"

    fun blocking(count: Int): String = if (count == 1) "Blocking 1 app" else "Blocking $count apps"

    fun notificationText(remainingMs: Long, blockedCount: Int): String = "${shortLeft(remainingMs)} · ${blocking(blockedCount).replaceFirstChar { it.lowercaseChar() }}"

    /** "TikTok, YouTube +2": the first [shown] names, then how many more. */
    fun apps(labels: List<String>, shown: Int = 2): String {
        val head = labels.take(shown).joinToString(", ")
        val more = labels.size - shown
        return if (more > 0) "$head +$more" else head
    }

    // Bail-out (Phase 3)

    const val FUSE_TEXT = "Apps stay blocked until then"

    /** A session another of the account's devices ([from]) started, followed on this phone. */
    fun followed(from: String): String = "Started on ${source(from)}. It ends here at the same time."

    /**
     * The session running here was switched off on the account before its end (desktop's disarm recovery). The phone
     * stays locked to its own end (a desktop emergency disarm stays on the PC).
     */
    fun stoppedElsewhere(endsAt: String): String = "Your PC stopped locking early. This phone stays locked until $endsAt."

    /** Under the fuse when it's on the account: the rules hold it, so it can't be undone. */
    const val FUSE_SHARED_BY_OTHER = "Your other device started this break. It ends on both at the same time."
    /** The confirm sheet, under [BREAK_RULES], for a break that goes to the account. */
    const val BAIL_SHARED_WARNING = "It uses today's break on all your devices."

    /** A start that found the account's session already running and joined it, started on [from] ("pc"/"phone"). */
    fun joined(endsAt: String, from: String): String = "Joined your session from ${source(from)}. Ends at $endsAt."

    const val FUSE_SHARED_MINE = "Your other device is taking a break with you. A break on both can't be undone."

    /** The ongoing notification while the fuse burns: "Taking a break · 4:12 left". */
    fun fuseTitle(remainingMs: Long): String = "Taking a break · ${countdown(remainingMs)} left"

    /** The extra line on the block screen. */
    fun overlayFuse(remainingMs: Long): String = "Taking a break: this session ends in ${countdown(remainingMs)}"

    /** The fuse's main button: the session carries on as if nothing happened, and today's break is kept. */
    const val KEEP_GOING = "Keep going"

    /** Under the fuse's button, counting down live: "Your apps open in 4:20." */
    fun appsOpenIn(remainingMs: Long): String = "Your apps open in ${countdown(remainingMs)}."

    const val FUSE_STILL_THERE = "Whatever you wanted will still be there."

    /** The confirm sheet's second line. "Keep going" is the sheet's own way back, so it holds for a shared break too. */
    const val BREAK_RULES = "Keep going keeps your break for later. Once you take it, it can't be undone."

    /** The small link that replaced the big dashed button on the session screen. */
    const val NEED_A_BREAK = "Need a break?"

    /** The confirm sheet's heading. */
    const val BREAK_TITLE = "Take a 5-minute break?"

    /** The sheet's hold button. */
    const val HOLD_BREAK = "Hold to take a break"

    /** The confirm sheet, in plain words: "After 5 minutes your apps open. … You have 1 break left today." */
    fun breakSheet(left: Int): String =
        "After 5 minutes your apps open. Today's session won't count. " + when {
            left <= 0 -> "You have no breaks left today."
            left == 1 -> "You have 1 break left today."
            else -> "You have $left breaks left today."
        }

    /** Under "hold to bail out" (before 0.6; the confirm sheet says it now). */
    fun bailCaption(left: Int): String =
        "Hold 2 s, then 5 min. Doesn't count. " + if (left == 1) "1 left today." else "$left left today."

    /** What a screen reader says for the fuse ring. */
    fun fuseLabel(remainingMs: Long): String {
        val m = ((remainingMs.coerceAtLeast(0) + 59_999) / 60_000).coerceAtLeast(1)
        return if (m == 1L) "Break ends in 1 minute" else "Break ends in $m minutes"
    }

    /** Instead of "hold to bail out" in the last 5 minutes: "Ends in 3 min, ride it out". */
    fun rideOut(remainingMs: Long): String =
        "Ends in ${minutesUp(remainingMs)?.let { "$it min" } ?: "under a minute"}, ride it out"

    const val BAIL_REFUSED = "You've used today's break. This one runs to the end."
}
