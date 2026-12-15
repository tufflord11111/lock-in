package com.lockin.android

import java.time.Instant
import java.time.ZoneId

/** The full fuse. Debug builds can shorten it to [DEBUG_FUSE_MS] so drills fit. */
const val FUSE_MS = 5 * 60_000L
const val DEBUG_FUSE_MS = 30_000L
/**
 * The last part of every session, local or followed, has no bail-out: a fuse lit there couldn't burn down before the
 * session's own end (a shared one is refused by the account), so it could only spend today's bail-out for nothing.
 * The screens say to ride it out instead. Shown time, so demo mode keeps its 5 shown minutes.
 */
const val RIDE_OUT_MS = 5 * 60_000L
/** How long "hold to bail out" must be held. */
const val HOLD_MS = 2_000L

/** When the last bail-out was used: wall time, and elapsedRealtime in the boot given by [bootCount] (null if unknown). */
data class UsedBailout(val wall: Long, val elapsed: Long?, val bootCount: Int?)

sealed interface ArmResult {
    data class Armed(val session: ArmedSession) : ArmResult
    /** Today's bail-out is already used: the session runs to its end. */
    data object Refused : ArmResult
    /** Too close to the end for a fuse to burn down first ([RIDE_OUT_MS]). Nothing changes; nothing is spent. */
    data object TooLate : ArmResult
    /** A fuse is already lit, or no session is running. Nothing changes. */
    data object Ignored : ArmResult
}

/**
 * Bail-out rules (Phase 3). The fuse is elapsedRealtime in the session's boot, like the deadline, so the clock can't
 * move it. Apps stay blocked while it burns. One bail-out per local day, see [canUse]. The bail-out is used only when
 * the fuse runs out, so "keep going" leaves it.
 */
object Bailout {

    /**
     * Whether a new day has come since [used]. With automatic time on, the clock is trusted: the local date decides.
     * With it off, the clock could just be moved to tomorrow, so in the same boot real (elapsed) time has to reach the
     * local midnight after the bail-out. Across a reboot elapsed time restarts, so the date decides again: an accepted
     * gap (SPIKE.md).
     */
    fun canUse(used: UsedBailout?, nowWall: Long, nowElapsed: Long, bootCount: Int, autoTime: Boolean, zone: ZoneId): Boolean {
        if (used == null) return true
        val usedDay = Instant.ofEpochMilli(used.wall).atZone(zone).toLocalDate()
        val usedElapsed = used.elapsed
        if (autoTime || usedElapsed == null || used.bootCount != bootCount) {
            return Instant.ofEpochMilli(nowWall).atZone(zone).toLocalDate() != usedDay
        }
        val midnight = usedDay.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return nowElapsed - usedElapsed >= midnight - used.wall
    }

    /** Whether [shownRemainingMs] (as the screens show it) is in the ride-it-out stretch, exactly 5:00 included. */
    fun rideOut(shownRemainingMs: Long): Boolean = shownRemainingMs <= RIDE_OUT_MS

    /**
     * [rideOutMs]: the ride-it-out stretch in real time (shorter in demo mode). The fuse must end strictly before the
     * deadline and outside that stretch, or it's [ArmResult.TooLate]: checked before today's allowance, so the
     * screen says why.
     */
    fun arm(session: ArmedSession?, now: Long, fuseMs: Long, allowed: Boolean, rideOutMs: Long = RIDE_OUT_MS): ArmResult = when {
        session == null || session.fuseEnd != null || now >= session.deadline -> ArmResult.Ignored
        session.deadline - now <= maxOf(fuseMs, rideOutMs) -> ArmResult.TooLate
        !allowed -> ArmResult.Refused
        else -> ArmResult.Armed(session.copy(fuseEnd = now + fuseMs))
    }

    /** "changed my mind, keep going": the fuse goes out and the original deadline stands. */
    fun keepGoing(session: ArmedSession): ArmedSession = session.copy(fuseEnd = null)

    /** The fuse ran out before the session's own end. If the deadline comes first, the session completes instead. */
    fun ranOut(session: ArmedSession, now: Long): Boolean {
        val fuse = session.fuseEnd ?: return false
        return fuse < session.deadline && now >= fuse
    }

    /** What the fuse screen counts down to: whichever ends the session first. */
    fun endsIn(session: ArmedSession, now: Long): Long =
        (minOf(session.fuseEnd ?: session.deadline, session.deadline) - now).coerceAtLeast(0)

    fun bailedOut(session: ArmedSession): GapOutcome.Ended =
        GapOutcome.Ended(creditedMs = 0, uncreditedMs = creditedToHeartbeat(session) + session.uncreditedMs, reason = REASON_BAILED_OUT)

    /**
     * [decideGap]'s answer with the fuse taken into account. A break stays a break (a force stop during the fuse is
     * killed, as always). Otherwise a fuse that ran out before the deadline ends the session as bailed out, including
     * when it ran out while the phone was off.
     */
    fun apply(session: ArmedSession, facts: GapFacts, outcome: GapOutcome): GapOutcome = when (outcome) {
        is GapOutcome.Broken -> outcome
        is GapOutcome.Running -> if (ranOut(session, facts.now)) bailedOut(session) else outcome
        is GapOutcome.Resumed -> {
            val next = nextSession(session, outcome, facts)
            if (next != null && ranOut(next, facts.now)) bailedOut(session) else outcome
        }
        // Past the deadline (here, or while the phone was off): bailed out only if the fuse would have gone first.
        is GapOutcome.Ended -> {
            val fuse = session.fuseEnd
            if (fuse != null && fuse < session.deadline) bailedOut(session) else outcome
        }
    }
}
