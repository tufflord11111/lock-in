package com.lockin.android.cloud

/**
 * DESIGN.md's slow-read fallback, the pure part. A push's one-shot sessionState read that doesn't answer in time
 * hands the reconcile to one WorkManager job: expedited (run now, as Android allows after a high-priority push),
 * plain when the expedited quota is out, only with a network, and one at a time under one name, so a burst of
 * pushes is one job (it reads the latest sessionState when it runs).
 */
object WakeWork {
    const val NAME = "session-wake"
    /** Tries before the job gives up; the next app open, tick, alarm or boot catches up after that. */
    const val MAX_ATTEMPTS = 3

    data class Spec(
        val uniqueName: String,
        /** A job already waiting or running is kept, not replaced: pushes coalesce. */
        val keepExisting: Boolean,
        val expedited: Boolean,
        /** Out of expedited quota: run as plain work instead of not at all. */
        val plainWhenQuotaOut: Boolean,
        val needsNetwork: Boolean,
    )

    val SPEC = Spec(NAME, keepExisting = true, expedited = true, plainWhenQuotaOut = true, needsNetwork = true)

    /** Does a push need the job? Only when its own read got no answer. */
    fun afterPush(answered: Boolean): Boolean = !answered

    enum class Outcome { DONE, RETRY }

    /** The job's result: done once the read answered, retried (with back-off) a few times otherwise. */
    fun outcome(answered: Boolean, attempt: Int): Outcome =
        if (answered || attempt + 1 >= MAX_ATTEMPTS) Outcome.DONE else Outcome.RETRY
}
