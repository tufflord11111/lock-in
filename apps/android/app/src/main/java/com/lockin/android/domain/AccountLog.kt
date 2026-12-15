package com.lockin.android.domain

import kotlin.math.abs

/**
 * The account's sessions, from every device (docs/sync/SYNC_SPEC.md, sections 1 to 3): the one list You, the recap, the
 * widget, the Pack and the streak all count from. users/{uid}/sessionHistory is kept on the phone as [SessionEntry]s
 * ([read]) and laid over this phone's own log ([merge]). Pure; cloud/AccountSync.kt does the reading.
 */
object AccountLog {
    /** How far back the account's sessions are read. */
    const val BACK_MS = 400 * 86_400_000L
    /** Without a shared id (a 1.3.1 laptop), a followed session is the record that ended this close to it. */
    private const val SAME_END_MS = 120_000L
    private const val MIN = 60_000L
    private const val MAX_MIN = 1440L

    const val PHONE = "android"

    /** users/{uid}/sessionHistory as entries, anything unreadable left out. Two with one session id: the longer one. */
    fun read(node: Any?): List<SessionEntry> = (node as? Map<*, *>).orEmpty().entries.mapNotNull { (k, v) ->
        val key = k as? String ?: return@mapNotNull null
        val m = v as? Map<*, *> ?: return@mapNotNull null
        val end = (m["timestamp"] as? Number)?.toLong()?.takeIf { it > 0 } ?: return@mapNotNull null
        val min = ((m["minutes"] as? Number)?.toLong() ?: 0).coerceIn(0, MAX_MIN)
        val status = m["status"] as? String
        val reason = when {
            m["bailedOut"] == true || status == Status.BAILED_OUT -> "bailed-out"
            status == Status.COMPLETED -> "complete"
            else -> SessionEntry.ELSEWHERE
        }
        SessionEntry(
            id = key, endedAt = end, startedAt = if (min > 0) end - min * MIN else null, lengthMs = min * MIN, creditedMs = min * MIN,
            reason = reason, sharedId = (m["sessionId"] as? String)?.takeIf { it.isNotBlank() },
            kind = m["kind"] as? String, schedule = m["schedule"] as? String, device = m["device"] as? String ?: "unknown",
        )
    }.groupBy { it.sharedId ?: it.id }.map { (_, same) -> same.maxWith(compareBy({ it.creditedMs }, { it.status == Status.COMPLETED }, { it.id })) }

    /**
     * This phone's log and the account's records as one list, each session once, in whole minutes. The phone's own
     * session keeps its details and takes the record's minutes and end; one it followed gives way to the starter's record.
     */
    fun merge(local: List<SessionEntry>, account: List<SessionEntry>): List<SessionEntry> {
        val byKey = account.associateBy { it.id }
        val byShared = account.filter { it.sharedId != null }.associateBy { it.sharedId }
        val used = hashSetOf<String>()
        val mine = local.mapNotNull { e ->
            if (e.follower) {
                // "legacy-…" is this phone's own name for a 1.3.1 laptop's session, which has no id.
                val id = e.sharedId?.takeIf { !it.startsWith("legacy-") }
                val starter = byShared[id]
                    ?: account.firstOrNull { (id == null || it.sharedId == null) && it.device != PHONE && abs(it.endedAt - e.endedAt) <= SAME_END_MS }
                return@mapNotNull if (starter != null) null else e.whole()
            }
            val up = byKey[e.id] ?: byShared[e.sharedId ?: e.id] ?: return@mapNotNull e.whole()
            used += up.id
            e.copy(endedAt = up.endedAt, creditedMs = up.creditedMs, kind = e.kind ?: up.kind, schedule = e.schedule ?: up.schedule)
        }
        return mine + account.filter { it.id !in used }
    }

    /**
     * [read], each with its kind: the record's, else what this phone settled on before ([kept], [local]), else worked out
     * once from [schedules] and kept, so changing a schedule later doesn't change a week that's over.
     */
    fun stamp(read: List<SessionEntry>, kept: List<SessionEntry>, local: List<SessionEntry>, schedules: List<Schedule>, zone: java.time.ZoneId): List<SessionEntry> {
        val known = (kept + local).filter { it.kind != null }.associateBy { it.id }
        return read.map { e ->
            val k = known[e.id]
            if (e.kind == null && k != null) e.copy(kind = k.kind, schedule = k.schedule) else Scheduled.stamp(e, schedules, zone)
        }
    }

    private fun SessionEntry.whole() = copy(creditedMs = wholeMinutes(creditedMs) * MIN)
}
