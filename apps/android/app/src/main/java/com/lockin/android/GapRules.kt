package com.lockin.android

const val MAX_HEARTBEAT_GAP_MS = 2 * 60_000L

// How long after a reboot gap to wait for BOOT_COMPLETED. It arrives only after the first unlock, and then
// about 16 s late on the emulator, so someone can open the app before it comes.
const val BOOT_WAIT_MS = 3 * 60_000L

const val MAX_SEEN_EXITS = 64

// The clock moving this far against elapsedRealtime between two polls is someone setting it, not drift.
const val CLOCK_JUMP_MS = 60_000L

const val REASON_REBOOT_RESUMED = "reboot-resumed"
const val REASON_REBOOT_NO_RESTART = "reboot-no-restart"
const val REASON_REBOOT_ENDED = "reboot-ended"
const val REASON_REBOOT_CLOCK_SUSPECT = "reboot-clock-suspect"
const val REASON_RESTRICTED = "restricted"
const val REASON_KILLED = "killed"
const val REASON_COMPLETE = "complete"
/** Usage access or "display over other apps" was turned off mid-session: blocking stopped, so the session broke. */
const val REASON_PERMISSION_REMOVED = "permission-removed"
/** The bail-out fuse ran out: the session ends, 0 minutes count, and today's bail-out is used. */
const val REASON_BAILED_OUT = "bailed-out"

/**
 * Session times are elapsedRealtime in the boot given by [bootCount], so moving the clock changes nothing. Only
 * [heartbeatWall] is wall time: elapsedRealtime restarts at a reboot, and the clock is all there is to measure off-time.
 */
data class ArmedSession(
    val deadline: Long,
    val heartbeat: Long,
    val heartbeatWall: Long,
    val bootCount: Int,
    /** When the current boot's share of the session began, and what earlier boots already earned. */
    val segmentStart: Long,
    val creditedBeforeMs: Long = 0,
    val uncreditedMs: Long = 0,
    val bootWaitSince: Long? = null,
    /** When a lit bail-out fuse runs out, elapsedRealtime in the same boot as [deadline]. Null when none is lit. */
    val fuseEnd: Long? = null,
)

data class GapFacts(
    val now: Long,
    val nowWall: Long,
    val bootCount: Int,
    val processStartedAt: Long,
    val restricted: Boolean = false,
    val bootBroadcast: Boolean = false,
    val userStop: String? = null,
    val checkGap: Boolean = true,
    /** Automatic time is on, so the clock that measures off-time across a reboot wasn't set by hand. */
    val autoTime: Boolean = true,
)

/** How far the clock moved against elapsedRealtime between two readings. Sleep moves both, so it shows as 0. */
fun clockJumpMs(prevElapsed: Long, prevWall: Long, elapsed: Long, wall: Long): Long =
    (wall - prevWall) - (elapsed - prevElapsed)

fun isClockJump(jumpMs: Long) = jumpMs > CLOCK_JUMP_MS || jumpMs < -CLOCK_JUMP_MS

data class ExitRecord(val id: String, val userStop: Boolean, val detail: String)

fun exitId(pid: Int, timestamp: Long) = "$pid|$timestamp"

/**
 * Whether an exit was the user stopping the app. An app update kills the process too, and isn't one: blocking comes
 * back with MY_PACKAGE_REPLACED, and if it doesn't, the stale heartbeat still breaks the session. Android 14+ gives an
 * update its own reason; 11-13 record it as a user request whose description ends "due to replace pkg".
 */
fun isUserStop(userRequested: Boolean, description: String?): Boolean =
    userRequested && description?.contains(UPDATE_KILL, ignoreCase = true) != true

const val UPDATE_KILL = "replace pkg"

/**
 * The user stop among records not looked at yet, which means it happened during the session. Their stamps aren't
 * compared with anything: they follow the clock, so moving it can make a new record look old.
 */
fun findUserStop(records: List<ExitRecord>, seen: Set<String>): ExitRecord? =
    records.firstOrNull { it.userStop && it.id !in seen }

/**
 * Seen ids outlive the records: a reboot brings back records Android had already dropped, and those must not look
 * new. The limit only keeps the store small, and is far more than Android's history of 16.
 */
fun rememberExits(seen: Set<String>, records: List<ExitRecord>): Set<String> =
    (seen + records.map { it.id })
        .sortedByDescending { it.substringAfter('|').toLong() }
        .take(MAX_SEEN_EXITS)
        .toSet()

sealed interface GapOutcome {
    /** Stays armed with nothing to change but the boot wait. */
    data class Running(val bootWaitSince: Long? = null) : GapOutcome
    /** A reboot: stays armed with a new deadline in this boot. [offMs] is not credited. */
    data class Resumed(val offMs: Long, val deadline: Long, val creditedBeforeMs: Long, val bootWaitSince: Long?) : GapOutcome
    /** [creditedMs] is what ran before the break, where that's known. */
    data class Broken(val gapMs: Long, val reason: String, val detail: String, val creditedMs: Long = 0) : GapOutcome
    data class Ended(val creditedMs: Long, val uncreditedMs: Long, val reason: String) : GapOutcome
}

/** What stays saved after [outcome], or null when the session is over. The deadline only changes at a reboot. */
fun nextSession(session: ArmedSession, outcome: GapOutcome, facts: GapFacts): ArmedSession? = when (outcome) {
    is GapOutcome.Running -> session.copy(bootWaitSince = outcome.bootWaitSince)
    is GapOutcome.Resumed -> session.copy(
        deadline = outcome.deadline,
        heartbeat = facts.now,
        heartbeatWall = facts.nowWall,
        bootCount = facts.bootCount,
        segmentStart = facts.now,
        creditedBeforeMs = outcome.creditedBeforeMs,
        uncreditedMs = session.uncreditedMs + outcome.offMs,
        bootWaitSince = outcome.bootWaitSince,
        // A lit fuse moves like the deadline: what was left at the heartbeat, less the off-time.
        fuseEnd = session.fuseEnd?.let { facts.now + (it - session.heartbeat) - outcome.offMs },
    )
    is GapOutcome.Broken, is GapOutcome.Ended -> null
}

/** Time that counts for a session that ran to its deadline. */
fun creditedToDeadline(session: ArmedSession): Long =
    session.creditedBeforeMs + (session.deadline - session.segmentStart).coerceAtLeast(0)

/**
 * What a stale or missing heartbeat means. A reboot isn't the user's doing and blocking comes back by itself, so its
 * off-time goes uncredited and the session carries on. Gaps where blocking did not come back break the session.
 */
fun decideGap(session: ArmedSession, facts: GapFacts): GapOutcome {
    val now = facts.now
    val heartbeat = session.heartbeat
    // The boot counter, not timestamps: moving the clock forward must not pass for a reboot and excuse a gap.
    // elapsedRealtime running backwards can only be a reboot, for a phone that doesn't report the counter.
    val rebooted = facts.bootCount != session.bootCount || now < heartbeat
    val offMs = (facts.nowWall - session.heartbeatWall).coerceAtLeast(0)
    // Time after the deadline was never meant to be enforced, so it doesn't count.
    val gapMs = if (rebooted) offMs else (minOf(now, session.deadline) - heartbeat).coerceAtLeast(0)
    facts.userStop?.let { return GapOutcome.Broken(gapMs, REASON_KILLED, it) }

    val bootWaitSince = if (facts.bootBroadcast) null else session.bootWaitSince
    if (!facts.checkGap) return GapOutcome.Running(bootWaitSince)

    if (rebooted) {
        // Whatever the clock claims about the off-time, credit only ever comes from elapsedRealtime before the gap.
        val credited = session.creditedBeforeMs + (heartbeat - session.segmentStart).coerceAtLeast(0)
        val remaining = (session.deadline - heartbeat).coerceAtLeast(0)
        if (offMs >= remaining) {
            // A clock set by hand can claim any off-time, and while running the poller re-anchors the heartbeat on a
            // jump. So with automatic time off, the clock alone ending a session is recorded as a break.
            if (!facts.autoTime) {
                val detail = "clock set by hand, credited $credited, heartbeat ${session.heartbeatWall}"
                return GapOutcome.Broken(offMs, REASON_REBOOT_CLOCK_SUSPECT, detail, credited)
            }
            return GapOutcome.Ended(credited, session.uncreditedMs + remaining, REASON_REBOOT_ENDED)
        }
        // Opened before the broadcast arrived: resume now, and BOOT_COMPLETED must still confirm it.
        return GapOutcome.Resumed(offMs, now + remaining - offMs, credited, if (facts.bootBroadcast) null else now)
    }
    if (bootWaitSince != null && now - bootWaitSince > BOOT_WAIT_MS) {
        return GapOutcome.Broken(session.uncreditedMs, REASON_REBOOT_NO_RESTART, "no BOOT_COMPLETED since $bootWaitSince")
    }
    if (gapMs > MAX_HEARTBEAT_GAP_MS) {
        // This process wrote that heartbeat and is still here: it was frozen, not killed. Catches the
        // setting being turned back off before the app is reopened.
        val frozen = facts.restricted || heartbeat >= facts.processStartedAt
        return GapOutcome.Broken(gapMs, if (frozen) REASON_RESTRICTED else REASON_KILLED, "heartbeat ${session.heartbeatWall}")
    }
    if (session.deadline <= now) {
        return GapOutcome.Ended(creditedToDeadline(session), session.uncreditedMs, REASON_COMPLETE)
    }
    return GapOutcome.Running(bootWaitSince)
}

/** Time that counts for a session that broke: what ran up to its last heartbeat, never past the deadline. */
fun creditedToHeartbeat(session: ArmedSession): Long =
    session.creditedBeforeMs + (minOf(session.heartbeat, session.deadline) - session.segmentStart).coerceAtLeast(0)

/** What a broken session still earns. The engine fills [GapOutcome.Broken.creditedMs] only where it already knew it. */
fun brokenCreditMs(session: ArmedSession, outcome: GapOutcome.Broken): Long =
    maxOf(outcome.creditedMs, creditedToHeartbeat(session))
