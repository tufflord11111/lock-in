package com.lockin.android.cloud

import com.lockin.android.domain.SessionEntry
import com.lockin.android.domain.Status
import java.time.Instant
import java.time.ZoneId

/**
 * What Android writes to Firebase, and where. Pure, so the path guard and record shape are unit-tested.
 * Session records go to users/$uid/androidSessionHistory/ (the old backup, kept for two releases) and, through
 * [SharedHistory], to the shared users/$uid/sessionHistory/{id} + history/{date} the web totals read. Never
 * config/baselineHoursLost (the 15 Oct bug). The shared session's few writes to sessionState, config/focusActive
 * and devices/{myId} go only through [SessionWrites], each with its own guard; the heartbeat (devices/{myId}
 * lastSeen and kind) and the locked-minutes rows (sessionDevices/{sessionId}/{myId}) through [SessionDevices].
 */
object CloudPaths {
    const val HISTORY = "androidSessionHistory"

    fun prefix(uid: String) = "users/$uid/$HISTORY/"

    /** The one place a session goes. Its key is the session's own id, so a retry overwrites, never duplicates. */
    fun session(uid: String, key: String): String = guard(uid, prefix(uid) + key)

    /** Throws for anything outside this user's androidSessionHistory. Every uploader write goes through here. */
    fun guard(uid: String, path: String): String {
        require(uid.isNotBlank() && !uid.contains('/')) { "bad uid" }
        val p = prefix(uid)
        require(path.startsWith(p) && path.length > p.length && !path.substring(p.length).contains('/')) {
            "refusing to write outside $p: $path"
        }
        return path
    }

    /** Firebase keys can't hold . # $ [ ] or /. Session ids are "android-<endedAt>", but check anyway. */
    fun key(entry: SessionEntry): String {
        require(entry.id.none { it in ".#$[]/" }) { "bad key ${entry.id}" }
        return entry.id
    }
}

object CloudRecord {
    /**
     * The record, desktop's sessionHistory shape plus reason and device. Bailed-out: bailedOut true and 0 minutes,
     * as desktop's rules require for its own history. Others carry no bailedOut at all.
     */
    fun of(entry: SessionEntry): Map<String, Any> {
        val m = linkedMapOf<String, Any>(
            "minutes" to entry.countedMin,
            "timestamp" to entry.endedAt,
            "status" to entry.status,
            "reason" to entry.reason,
            "device" to "android",
        )
        if (entry.status == Status.BAILED_OUT) {
            m["bailedOut"] = true
            m["minutes"] = 0L
        }
        return m
    }

    /** The local "already uploaded" mark: per account, and per reason so a corrected reason uploads again. */
    fun mark(uid: String, entry: SessionEntry) = "$uid|${entry.id}|${entry.reason}"
}

/**
 * The shared history, the same shape desktop writes (apps/web/src/hooks/useFocusSession.ts flushSessionRecords):
 * one atomic update of users/$uid/sessionHistory/{id} and, when minutes > 0, history/{local date} += minutes.
 *
 * Write-once: the rules refuse a second write to sessionHistory/{id}, and the whole update with it, so a retry or a
 * second install can't count a session twice. The key is the session id, the same key as androidSessionHistory, so
 * a new session and the backfill of an old one land on one record.
 *
 * The record has no reason: settling an unconfirmed reboot later changes only the reason, never status or minutes,
 * so the first write is already final.
 */
object SharedHistory {
    const val SESSIONS = "sessionHistory"
    const val DAYS = "history"
    private val DAY = Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$")
    private val STATUSES = setOf(Status.COMPLETED, Status.BAILED_OUT, Status.ABORTED)

    /** One session's write. [dayPath] is null when there are no minutes to add. */
    data class Write(
        val key: String,
        val sessionPath: String,
        val record: Map<String, Any>,
        val dayPath: String?,
        val minutes: Long,
    )

    /**
     * Whether a finished session leaves this phone at all. A followed session doesn't: only the device that started
     * it writes history (DESIGN c). Not to androidSessionHistory either, so the backfill, which copies that node into
     * sessionHistory, can never bring it in later, whichever app version runs the backfill.
     */
    fun uploads(entry: SessionEntry): Boolean = !entry.follower

    /** The local "in the shared history" mark, per account and session (not per reason, see above). */
    fun mark(uid: String, key: String) = "shared|$uid|$key"

    /** The local mark for the one-time backfill of this account's old androidSessionHistory. */
    fun backfillMark(uid: String) = "backfill|$uid"

    /** The local calendar day of [at], as desktop keys history (toLocaleDateString("en-CA")). */
    fun day(at: Long, zone: ZoneId): String = Instant.ofEpochMilli(at).atZone(zone).toLocalDate().toString()

    /**
     * A finished session's write. The timestamp is its end, never later than [serverNow] (the rules refuse
     * one more than 10 minutes ahead, and a phone clock can run fast).
     */
    fun of(uid: String, entry: SessionEntry, serverNow: Long, zone: ZoneId, deviceId: String? = null): Write {
        val minutes = entry.countedMin
        return build(uid, CloudPaths.key(entry), minutes, entry.endedAt, entry.status, serverNow, zone, entry.sharedId, deviceId, entry.kind, entry.schedule)
    }

    /**
     * An old androidSessionHistory record as a shared write, or null when it isn't one this app wrote
     * (bad key, missing or odd fields). Reads only minutes, timestamp and status, as the old app wrote them.
     */
    fun fromLegacy(uid: String, key: String?, value: Any?, serverNow: Long, zone: ZoneId): Write? {
        if (key == null || key.isEmpty() || key.any { it in ".#$[]/" }) return null
        val m = value as? Map<*, *> ?: return null
        val minutes = (m["minutes"] as? Number)?.toLong() ?: return null
        val at = (m["timestamp"] as? Number)?.toLong() ?: return null
        val status = m["status"] as? String ?: return null
        if (minutes < 0 || at <= 0 || status !in STATUSES) return null
        return build(uid, key, minutes, at, status, serverNow, zone)
    }

    private fun build(
        uid: String, key: String, minutes: Long, endedAt: Long, status: String, serverNow: Long, zone: ZoneId,
        sharedId: String? = null, deviceId: String? = null, kind: String? = null, schedule: String? = null,
    ): Write {
        val bailed = status == Status.BAILED_OUT
        val counted = if (bailed) 0L else minutes
        val at = minOf(endedAt, serverNow)
        val record = linkedMapOf<String, Any>(
            "objective" to "",
            "minutes" to counted,
            "timestamp" to at,
            "status" to status,
            "device" to "android",
            // The running session's id, the same on every device that was in it.
            "sessionId" to (sharedId ?: key),
        )
        deviceId?.let { record["deviceId"] = it }
        kind?.let { record["kind"] = it }
        schedule?.let { record["schedule"] = it }
        if (bailed) record["bailedOut"] = true
        val sessionPath = "users/$uid/$SESSIONS/$key"
        val dayPath = if (counted > 0) "users/$uid/$DAYS/${day(at, zone)}" else null
        guard(uid, listOfNotNull(sessionPath, dayPath).toSet())
        return Write(key, sessionPath, record, dayPath, counted)
    }

    /**
     * Throws unless [paths] is exactly one users/$uid/sessionHistory/{key} and at most one
     * users/$uid/history/{YYYY-MM-DD}. Every shared-history write goes through here.
     */
    fun guard(uid: String, paths: Set<String>) {
        require(uid.isNotBlank() && !uid.contains('/')) { "bad uid" }
        val s = "users/$uid/$SESSIONS/"
        val d = "users/$uid/$DAYS/"
        val sessions = paths.filter { it.startsWith(s) }
        val days = paths.filter { it.startsWith(d) }
        require(sessions.size == 1 && days.size <= 1 && sessions.size + days.size == paths.size) {
            "shared history may write one session and one day, not $paths"
        }
        val key = sessions[0].substring(s.length)
        require(key.isNotEmpty() && key.none { it in ".#$[]/" }) { "bad key $key" }
        days.firstOrNull()?.let { require(DAY.matches(it.substring(d.length))) { "bad day $it" } }
    }
}

/**
 * The server-time check for "unconfirmed" reboots (reboot-clock-suspect). Firebase's .info/serverTimeOffset is
 * server time minus this phone's clock. With an offset from before the reboot (saved with the heartbeat) and one
 * from after (measured in this boot), the true off-time doesn't depend on the clock that was set by hand.
 */
object ServerTime {

    /** The offset as it would have read at an earlier moment of this boot, from one measured later. */
    fun offsetAt(atWall: Long, atElapsed: Long, measuredWall: Long, measuredElapsed: Long, measuredOffset: Long): Long {
        val serverThen = measuredWall + measuredOffset - (measuredElapsed - atElapsed)
        return serverThen - atWall
    }

    /** Server time passed between the heartbeat and the reconcile, or null without both offsets. */
    fun trueOffMs(heartbeatWall: Long, heartbeatOffset: Long?, reconcileWall: Long, reconcileOffset: Long?): Long? {
        if (heartbeatOffset == null || reconcileOffset == null) return null
        return (reconcileWall + reconcileOffset) - (heartbeatWall + heartbeatOffset)
    }

    /** "reboot-ended" when the phone really was off past the end, else stays "reboot-clock-suspect" (unconfirmed). */
    fun verdict(trueOffMs: Long?, remainingMs: Long): String =
        if (trueOffMs != null && trueOffMs >= remainingMs) "reboot-ended" else "reboot-clock-suspect"
}

/**
 * Account creation, mirroring desktop's registration (apps/web/src/hooks/useAuth.ts registerInner, master): one
 * atomic update of users/$uid/config, users/$uid/public and usernames/{handle}. Never config/baselineHoursLost;
 * desktop's own baseline question asks for that. These three paths, at create time only, are the only writes
 * outside androidSessionHistory.
 */
object Registration {
    /** Desktop's charset and bound (Login.tsx USERNAME_REGEX, USERNAME_MAX = 20; the usernames/$name rule). */
    private val HANDLE = Regex("^[A-Za-z0-9_]+$")
    const val MAX = 20

    /** Null when fine, else the plain reason. */
    fun problem(username: String): String? {
        val u = username.trim()
        return when {
            u.isEmpty() -> "pick a username."
            !HANDLE.matches(u) -> "use letters, numbers and underscore only."
            u.length > MAX -> "use $MAX characters or fewer."
            else -> null
        }
    }

    /** Desktop's two forms: the shown name in capitals, the reservation key in lower case. */
    fun displayName(username: String) = username.trim().uppercase()
    fun handleKey(username: String) = username.trim().lowercase()

    /** The update desktop writes, keyed by path. [createdAt] is an ISO-8601 instant like desktop's toISOString(). */
    fun updates(uid: String, email: String, username: String, createdAt: String): Map<String, Any> {
        require(problem(username) == null) { "bad username" }
        val display = displayName(username)
        val key = handleKey(username)
        val updates = mapOf(
            "users/$uid/config" to mapOf(
                "userName" to display,
                "email" to email,
                "createdAt" to createdAt,
                "emailVerified" to false,
                "onboardingComplete" to false,
                "usernameSet" to true,
                "username" to key,
            ),
            "users/$uid/public" to mapOf("userName" to display),
            "usernames/$key" to uid,
        )
        guard(uid, key, updates.keys)
        return updates
    }

    /**
     * "Change username": one update that claims usernames/{new}, frees usernames/{old} and renames config + public
     * (the rules check the new key is this uid's and the old one is gone). Empty when the key doesn't change.
     */
    fun rename(uid: String, fromKey: String, username: String): Map<String, Any?> {
        require(problem(username) == null) { "bad username" }
        require(uid.isNotBlank() && !uid.contains('/')) { "bad uid" }
        val to = handleKey(username)
        val from = handleKey(fromKey)
        if (to == from) return emptyMap()
        val display = displayName(username)
        return linkedMapOf(
            "usernames/$to" to uid,
            "usernames/$from" to null,
            "users/$uid/config/username" to to,
            "users/$uid/config/userName" to display,
            "users/$uid/public/userName" to display,
        )
    }

    /** Exactly the three registration paths for this uid and handle, and nothing else. */
    fun guard(uid: String, handleKey: String, paths: Set<String>) {
        require(uid.isNotBlank() && !uid.contains('/')) { "bad uid" }
        val allowed = setOf("users/$uid/config", "users/$uid/public", "usernames/$handleKey")
        require(paths == allowed) { "registration may write only $allowed, not $paths" }
    }
}
