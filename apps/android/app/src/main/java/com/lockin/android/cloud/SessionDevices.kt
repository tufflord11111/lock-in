package com.lockin.android.cloud

import com.lockin.android.MAX_HEARTBEAT_GAP_MS

/**
 * The phone's side of honest minutes, the same contract as the desktop (e672eff, 54ff432 on desktop-1.4). Pure: the
 * paths, the rows, the merge and the guards are unit-tested; [DeviceReport] does the writing.
 *
 * - `users/{uid}/devices/{deviceId}`: `lastSeen` (the server's now, always ServerValue.TIMESTAMP) and `kind`
 *   "android", every 60 s while the app is alive and signed in, and at each session start and end.
 * - `users/{uid}/sessionDevices/{sessionId}/{deviceId}` = `{ lockedMinutes, from, to }` for every shared session this
 *   phone enforces, its own or one followed: from = when it started enforcing it, to = the last moment it was seen
 *   enforcing it, lockedMinutes = whole minutes actually enforced. Server time throughout. Always a transaction:
 *   created once (from never moves after), then only grows; lockedMinutes never more than from..to holds.
 */
object SessionDevices {
    const val KIND = "android"
    val HEARTBEAT_KEYS = setOf("lastSeen", "kind")
    val ROW_KEYS = setOf("lockedMinutes", "from", "to")
    /** The rules' limits: a day at most, and to no further ahead than the server's now + 2 min. */
    const val MAX_MINUTES = 1440L
    const val AHEAD_MS = 120_000L

    data class Row(val lockedMinutes: Long, val from: Long, val to: Long) {
        fun toMap(): Map<String, Any> = linkedMapOf("lockedMinutes" to lockedMinutes, "from" to from, "to" to to)
    }

    private fun uid(uid: String) = require(uid.isNotBlank() && uid.none { it in ".#$[]/" }) { "bad uid" }

    fun devicePath(uid: String, deviceId: String): String {
        uid(uid)
        require(SharedSession.validId(deviceId)) { "bad device id" }
        return "users/$uid/devices/$deviceId"
    }

    fun rowPath(uid: String, sessionId: String, deviceId: String): String {
        uid(uid)
        require(SharedSession.validId(sessionId) && SharedSession.validId(deviceId)) { "bad ids" }
        return "users/$uid/sessionDevices/$sessionId/$deviceId"
    }

    /** One heartbeat's fields; [stamp] is ServerValue.TIMESTAMP (the rules accept only the server's now). */
    fun heartbeat(stamp: Any): Map<String, Any> = linkedMapOf("lastSeen" to stamp, "kind" to KIND)

    /** A heartbeat touches exactly lastSeen and kind on this phone's own row, nothing else. */
    fun guardHeartbeat(uid: String, deviceId: String, path: String, fields: Map<String, Any?>) {
        require(path == devicePath(uid, deviceId)) { "refusing a heartbeat at $path" }
        require(fields.keys == HEARTBEAT_KEYS) { "a heartbeat writes exactly $HEARTBEAT_KEYS, not ${fields.keys}" }
        require(fields["kind"] == KIND) { "bad kind" }
        require(fields["lastSeen"] !is Number) { "lastSeen is the server's time, never this phone's clock" }
    }

    /** What the row says now: [from] and [now] in server time, [lockedMs] the time actually enforced. */
    fun row(from: Long, now: Long, lockedMs: Long): Row =
        Row((lockedMs.coerceAtLeast(0) / 60_000).coerceAtMost(MAX_MINUTES), from, maxOf(now, from))

    /** Whole minutes from..to can hold, as the rules count them. */
    private fun span(from: Long, to: Long): Long = (to - from) / 60_000 + 1

    /**
     * The transaction's step, as the desktop's mergeRow. A new row is written whole; an existing one keeps its from,
     * and to and lockedMinutes only move forward, whatever order the writes land in. lockedMinutes is capped to what
     * from..to holds.
     */
    fun merge(cur: Any?, next: Row): Row {
        val c = cur as? Map<*, *>
        val cFrom = (c?.get("from") as? Number)?.toLong()
        if (cFrom == null) return next.copy(lockedMinutes = minOf(next.lockedMinutes, span(next.from, next.to)))
        val cTo = (c["to"] as? Number)?.toLong() ?: cFrom
        val to = maxOf(cTo, next.to, cFrom)
        val cLocked = (c["lockedMinutes"] as? Number)?.toLong() ?: 0L
        return Row(maxOf(cLocked, minOf(next.lockedMinutes, span(cFrom, to))), cFrom, to)
    }

    /** A row write: exactly the three numbers, whole minutes within from..to, at exactly this phone's row. */
    fun guardRow(uid: String, sessionId: String, deviceId: String, path: String, row: Row) {
        require(path == rowPath(uid, sessionId, deviceId)) { "refusing a sessionDevices row at $path" }
        require(row.toMap().keys == ROW_KEYS) { "a row is exactly $ROW_KEYS" }
        require(row.to >= row.from) { "to before from" }
        require(row.lockedMinutes in 0..MAX_MINUTES && row.lockedMinutes <= span(row.from, row.to)) { "lockedMinutes outside from..to" }
    }

    /**
     * How much of the time between two ticks of the session watcher was really enforced. The watcher (a foreground
     * service) blocks for as long as its process lives, asleep or awake: a phone asleep can't open anything, and the
     * screen coming on wakes the watcher at once. Not counted: a tick that never came while the phone was awake
     * ([uptimeGap] past [MAX_HEARTBEAT_GAP_MS]: the process was frozen), and anything before this process started
     * (the tick clock starts with the process, so a killed watcher adds nothing).
     */
    fun enforcedMs(elapsedGap: Long, uptimeGap: Long): Long =
        if (elapsedGap <= 0 || uptimeGap > MAX_HEARTBEAT_GAP_MS) 0 else elapsedGap

    /** One session this phone is enforcing: since [fromServer] (null until the server's clock is known), [lockedMs]. */
    data class Tracked(val sessionId: String, val fromServer: Long?, val lockedMs: Long)

    /**
     * One tick of the tracker. [sharedId]: the account session this phone enforces now (null: on this phone only,
     * nothing to report); [counted]: [enforcedMs] since the last tick; [serverNow]: null while the server's clock is
     * unknown. Returns the tracker after the tick, and a session that just stopped being this phone's (joined another
     * device's), whose row needs its last word.
     */
    fun step(t: Tracked?, sharedId: String?, counted: Long, serverNow: Long?): Pair<Tracked?, Tracked?> = when {
        sharedId == null -> t to null
        t == null || t.sessionId != sharedId -> Tracked(sharedId, serverNow, 0) to t
        else -> t.copy(fromServer = t.fromServer ?: serverNow?.let { it - t.lockedMs - counted }, lockedMs = t.lockedMs + counted) to null
    }

    /** What to write for [t] at [serverNow]; null without a known start. */
    fun rowFor(t: Tracked, serverNow: Long): Row? = t.fromServer?.let { row(it, serverNow, t.lockedMs) }

    /** Kept in the store as "sessionId|fromServer|lockedMs", so a restarted watcher goes on counting the same session. */
    fun encode(t: Tracked): String = "${t.sessionId}|${t.fromServer ?: ""}|${t.lockedMs}"

    fun decode(s: String?): Tracked? {
        val parts = s?.split('|') ?: return null
        if (parts.size != 3 || !SharedSession.validId(parts[0])) return null
        val ms = parts[2].toLongOrNull()?.takeIf { it >= 0 } ?: return null
        return Tracked(parts[0], parts[1].toLongOrNull(), ms)
    }
}
