package com.lockin.android.parrot

/** Where the parrot is, as far as its acting goes. */
enum class ParrotMoment {
    /** The session screen right after "Lock in": it wakes, flies over, lands, yawns and nods off. */
    SessionStart,
    /** Any other time on the session screen: asleep, a plain sleep loop (a blink would look like waking). */
    Session,
    /** Back on the session screen just after "keep going": one happy hop, then asleep again. */
    CameBack,
    /** The block screen: it talks. */
    Block,
    /** The bail-out confirm sheet. */
    BailSheet,
    /** The 5-minute fuse (the ring is orange). */
    Fuse,
    /** A completed session's finish screen: wakes, hops, flies back. */
    Finish,
    /** "Make it official", once "Hold to commit" is held: one happy hop. */
    Agreed,
    /** 0.6: the session screen right after "Lock in": takes off, flies in, lands on the timer ring, sleeps. */
    RingStart,
    /** 0.6: the finish screen after a break: droopy, never a guilt line. */
    AfterBreak,
}

/**
 * What the parrot plays for a moment: [intro] rows once each, in order, then [base] (looping rows loop, one-shots
 * repeat after a rest), broken now and then by a [fidgets] row. With animations removed: frame 0 of [still], and
 * no sequence at all.
 */
data class Act(
    val base: String,
    val intro: List<String> = emptyList(),
    val fidgets: List<String> = emptyList(),
    val still: String = base,
    val fidgetEveryMs: LongRange = 6_000L..12_000L,
)

object Choreo {
    /** Asleep: the sleep row looping, nothing breaking in. */
    private val sleeping = Act("sleep")

    fun act(moment: ParrotMoment): Act = when (moment) {
        ParrotMoment.SessionStart -> sleeping.copy(intro = listOf("wake", "takeoff", "fly", "land", "yawn"))
        ParrotMoment.Session -> sleeping
        ParrotMoment.CameBack -> sleeping.copy(intro = listOf("happy"), still = "happy")
        ParrotMoment.Block -> Act("talk")
        ParrotMoment.BailSheet -> Act("sad")
        ParrotMoment.Fuse -> Act("droopy_idle")
        // "Fly back": up off the branch, a lap, and down again; then it sits, awake.
        ParrotMoment.Finish -> Act("idle", intro = listOf("wake", "happy", "takeoff", "fly", "land"), still = "happy")
        ParrotMoment.Agreed -> Act("idle", intro = listOf("happy"), still = "happy")
        ParrotMoment.RingStart -> sleeping.copy(intro = listOf("takeoff", "fly", "land"))
        ParrotMoment.AfterBreak -> Act("droopy_idle")
    }

    /** 0.6's session screen: the flight onto the ring right after "Lock in", the hop after "keep going", else asleep. */
    fun session06(sinceStartMs: Long?, sinceKeepGoingMs: Long?): ParrotMoment = when (session(sinceStartMs, sinceKeepGoingMs)) {
        ParrotMoment.SessionStart -> ParrotMoment.RingStart
        else -> session(sinceStartMs, sinceKeepGoingMs)
    }

    /** How long the flight part (takeoff and fly) of [act]'s intro plays: the bird travels while it does. */
    fun flightMs(sheet: ParrotSheet, act: Act): Long =
        act.intro.takeWhile { it != "land" }.sumOf { (1000L * sheet.row(it).rects.size / sheet.row(it).fps).toLong() }

    /** The session screen's moment: the start sequence only right after "Lock in", the hop only after "keep going". */
    fun session(sinceStartMs: Long?, sinceKeepGoingMs: Long?): ParrotMoment = when {
        sinceKeepGoingMs != null && sinceKeepGoingMs in 0 until JUST_MS -> ParrotMoment.CameBack
        sinceStartMs != null && sinceStartMs in 0 until JUST_MS -> ParrotMoment.SessionStart
        else -> ParrotMoment.Session
    }

    /** How long [act]'s intro plays, at the manifest's speeds. */
    fun introMs(sheet: ParrotSheet, act: Act): Long =
        act.intro.sumOf { (1000L * sheet.row(it).rects.size / sheet.row(it).fps).toLong() }

    /** How fresh "just started" and "just came back" are. */
    const val JUST_MS = 8_000L
}
