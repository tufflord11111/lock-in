package com.lockin.android.domain

/**
 * What can change while a session runs: anything that blocks more, nothing that blocks less. Every editor asks here
 * before it writes, and greys out a choice that would loosen things ([LATER]). Outside a session everything is allowed.
 *
 * "No change" counts as allowed (it can't weaken anything).
 */
object SessionEdits {
    const val LATER = "Available after this session"
    /** A locked switch, tapped during a session (Plan's schedules). */
    const val AFTER_SESSION = "You can change this after this session"

    /** Blocklist: adding an app is allowed; taking one off is not. */
    fun blockApp(wasBlocked: Boolean): Boolean = !wasBlocked

    /** A daily limit, [current] being what is set now (null = no limit). Adding or lowering is allowed. */
    fun limit(current: Int?, next: Int?): Boolean = when {
        next == null -> current == null
        current == null -> true
        else -> next <= current
    }

    /** The pause before opening, in seconds (null = off). Turning it on or making it longer is allowed. */
    fun pause(current: Int?, next: Int?): Boolean = when {
        next == null -> current == null
        current == null -> true
        else -> next >= current
    }

    /** Minutes with no pause after "open anyway": a shorter wait-free window is stricter. */
    fun cooldown(current: Int, next: Int): Boolean = next <= current

    /** A limit group's apps: adding is allowed, taking one out is not. */
    fun groupMembers(current: Set<String>, next: Set<String>): Boolean = next.containsAll(current)

    /** A schedule's on/off switch: turning one on is allowed, off is not. */
    fun scheduleSwitch(on: Boolean): Boolean = on

    /** Deleting a schedule is never allowed during a session (adding one always is: [scheduleEdit] with old null). */
    fun deleteSchedule(): Boolean = false

    /**
     * Saving [next] over [old] (null = a new schedule). Allowed when the new one covers every minute of the week the
     * old one did; moving, shortening or dropping a day blocks less somewhere, so it waits.
     */
    fun scheduleEdit(old: Schedule?, next: Schedule): Boolean {
        if (old == null) return true
        return covered(next).containsAll(covered(old))
    }

    /** Debug switches (demo mode, short fuse) shorten the bail-out fuse: on waits, off is fine. */
    fun debugShortcut(on: Boolean): Boolean = !on

    private const val WEEK = 7 * 24 * 60

    /** Minutes of the week (Monday 00:00 = 0) a schedule blocks; an overnight one runs into the next day. */
    internal fun covered(s: Schedule): Set<Int> {
        if (!s.enabled) return emptySet()
        val length = ((s.endMin - s.startMin) % (24 * 60) + 24 * 60) % (24 * 60)
        val out = HashSet<Int>()
        for (d in s.days) {
            val start = (d - 1) * 24 * 60 + s.startMin
            for (i in 0 until length) out += (start + i) % WEEK
        }
        return out
    }
}
