package com.lockin.android.cloud

import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * One session across the account's devices (docs/sync-paywall/DESIGN.md "a) One session locks both devices"): the
 * pure parts, so they are unit-tested without Firebase. Mirrors the laptop's apps/web/src/hooks/sync.ts
 * (buildStartState, liveSession, startTransactionUpdate, startOutcome, bailedOutTodayOnServer).
 *
 * Times in sessionState (startedAt, endTime, bailoutEnd) are SERVER time. This phone keeps its own deadlines in
 * elapsedRealtime, so a server time crosses over with [localDeadline].
 */
object SharedSession {
    const val VERSION = 2L
    const val GUARD = 2L
    /** The rules' cap on lengthMs and on endTime - now: 24 h 15 min. */
    const val MAX_LENGTH_MS = 87_300_000L
    /** 1.3.1's fuse: the rules take a bailoutEnd only 4.5 to 15 minutes out, so the phone writes exactly 5. */
    const val FUSE_MS = 300_000L
    /** The rules let a guarded session end this long before its endTime (1.3.1 B2). */
    const val END_GRACE_MS = 120_000L
    /** A session with less than this left isn't worth locking the phone for. */
    const val MIN_FOLLOW_MS = 60_000L
    /** Without ids (a 1.3.1 laptop), two sessions are the same one when their ends are this close. */
    const val SAME_END_MS = 60_000L
    const val OBJECTIVE_MAX = 500
    const val MANUAL = "manual"
    const val SCHEDULED = "scheduled"
    const val END_COMPLETED = "completed"
    const val END_BAILED = "bailed-out"
    /** What a fixed desktop disarm recovery writes (proposal for desktop 1.3.3); 1.3.2 writes no endReason at all. */
    const val END_DISARMED = "disarmed"

    private val ID = Regex("^[A-Za-z0-9-]{1,64}$")

    /** Letters, digits and dashes, 1 to 64: what the rules and Firebase keys take for session and device ids. */
    fun validId(s: String?): Boolean = s != null && ID.matches(s)

    /** "android-" + a UUID: a session id, and (generated once, then kept) this phone's device id. */
    fun newId(uuid: String = UUID.randomUUID().toString()): String {
        val id = "android-$uuid".take(64)
        require(validId(id)) { "bad id $id" }
        return id
    }

    /** sessionState as any device wrote it, whatever its state. */
    data class Node(
        val isActive: Boolean,
        val id: String?,
        val endTime: Long?,
        val startedAt: Long?,
        val lengthMs: Long?,
        val objective: String,
        val originDeviceId: String?,
        val bailoutEnd: Long?,
        val bailoutBy: String?,
        val v: Long?,
        val blockedUrls: List<String>,
        /** Set by the ends this build and desktop-sync write ("completed", "bailed-out"). */
        val endReason: String? = null,
        /** "scheduled", or anything else for one somebody started. */
        val kind: String? = null,
    )

    private fun num(v: Any?): Long? = (v as? Number)?.toDouble()?.takeIf { it.isFinite() }?.toLong()

    private fun urls(v: Any?): List<String> = when (v) {
        is List<*> -> v.filterIsInstance<String>()
        // Firebase hands a sparse array back as a map of index to value.
        is Map<*, *> -> v.values.filterIsInstance<String>()
        else -> emptyList()
    }

    fun parse(node: Any?): Node? {
        val s = node as? Map<*, *> ?: return null
        return Node(
            isActive = s["isActive"] == true,
            id = s["id"] as? String,
            endTime = num(s["endTime"]),
            startedAt = num(s["startedAt"]),
            lengthMs = num(s["lengthMs"]),
            objective = s["objective"] as? String ?: "",
            originDeviceId = s["originDeviceId"] as? String,
            bailoutEnd = num(s["bailoutEnd"]),
            bailoutBy = s["bailoutBy"] as? String,
            v = num(s["v"]),
            blockedUrls = urls(s["blockedUrls"]),
            endReason = s["endReason"] as? String,
            kind = s["kind"] as? String,
        )
    }

    /**
     * The session [node] holds if it is still running at [serverNow], else null (desktop liveSession). Running:
     * active, an endTime still ahead, and no bail-out fuse that has already burned down.
     */
    fun live(node: Any?, serverNow: Long): Node? {
        val n = parse(node) ?: return null
        val end = n.endTime ?: return null
        if (!n.isActive || end <= serverNow) return null
        val fuse = n.bailoutEnd
        if (fuse != null && fuse <= serverNow) return null
        return n
    }

    /**
     * Whether a bail-out on this session may go to the server. Only for sessions this build's shape wrote (v 2 with an
     * id). A session without them came from a 1.3.1 laptop, whose Web Guard lifts the sites at bailoutEnd while its
     * app keeps blocking: a half-ended laptop. There the phone's bail-out stays on the phone.
     */
    fun canShareFuse(node: Any?): Boolean {
        val n = parse(node) ?: return false
        return n.v == VERSION && validId(n.id)
    }

    /** The key a followed session is known by here: its id, or for a 1.3.1 session (no id) its end. */
    fun followKey(n: Node): String = n.id?.takeIf { validId(it) } ?: "legacy-${n.endTime}"

    /** Is [n] the session this phone knows as [key] (with [endServer] its server end)? */
    fun same(n: Node, key: String, endServer: Long?): Boolean {
        if (n.id != null && validId(n.id)) return n.id == key
        if (!key.startsWith("legacy-")) return false
        val a = n.endTime ?: return false
        val b = endServer ?: return false
        return kotlin.math.abs(a - b) <= SAME_END_MS
    }

    /**
     * Which other device started a session: "phone" (ids "android-…") or "pc" (desktop's bare UUIDs). Null when it was
     * [me], this phone: its own session, rejoined after Android stopped the app, didn't come from anywhere else.
     */
    fun source(originDeviceId: String?, me: String?): String? = when {
        originDeviceId != null && originDeviceId == me -> null
        originDeviceId?.startsWith("android-") == true -> PHONE
        else -> PC
    }

    const val PHONE = "phone"
    const val PC = "pc"

    /** This phone's elapsedRealtime at a server time. */
    fun localDeadline(endServer: Long, serverNow: Long, elapsedNow: Long): Long = elapsedNow + (endServer - serverNow)

    // ── Starting: start a new one, or join the one already running ────────────

    /** The new session's sessionState, the shape the laptop expects from a phone (phoneSession.test.ts). */
    fun startState(
        id: String,
        startedAt: Long,
        lengthMs: Long,
        kind: String,
        objective: String,
        blockedUrls: List<String>,
        originDeviceId: String,
    ): Map<String, Any> {
        require(validId(id)) { "bad session id" }
        require(validId(originDeviceId)) { "bad device id" }
        require(kind == MANUAL || kind == SCHEDULED) { "bad kind $kind" }
        val length = lengthMs.coerceIn(1, MAX_LENGTH_MS)
        return linkedMapOf(
            "isActive" to true,
            "guard" to GUARD,
            "v" to VERSION,
            "id" to id,
            "startedAt" to startedAt,
            "endTime" to startedAt + length,
            "lengthMs" to length,
            "kind" to kind,
            "objective" to objective.take(OBJECTIVE_MAX),
            "blockedUrls" to blockedUrls,
            "originDeviceId" to originDeviceId,
        )
    }

    /**
     * The start transaction's update: the new session, or null (abort) because one is already running, which this
     * phone then joins. Also null when the proposal itself is over (a start that sat queued offline past its end).
     */
    fun startUpdate(current: Any?, proposed: Map<String, Any>, serverNow: Long): Map<String, Any>? {
        if (live(current, serverNow) != null) return null
        val end = proposed["endTime"] as Long
        return if (end > serverNow) proposed else null
    }

    sealed interface StartOutcome {
        /** Ours is the account's session now. */
        data object Started : StartOutcome
        /** Another device's session is running: follow it instead. */
        data class Join(val session: Node) : StartOutcome
        /** Aborted, and nothing is running by now: try once more. */
        data object Retry : StartOutcome
        /** Ours is over before it got there: it stays on this phone only. */
        data object TooLate : StartOutcome
    }

    fun startOutcome(committed: Boolean, value: Any?, serverNow: Long, proposedEnd: Long): StartOutcome {
        if (committed) return StartOutcome.Started
        live(value, serverNow)?.let { return StartOutcome.Join(it) }
        return if (proposedEnd > serverNow) StartOutcome.Retry else StartOutcome.TooLate
    }

    // ── Following another device's session ────────────────────────────────────

    /** What runs on this phone, as far as following goes. */
    sealed interface Here {
        data object Idle : Here
        /**
         * A session runs here. [key]: its shared id (null: on this phone only). [endServer]: its server end.
         * [stoppedElsewhere]: already marked as switched off on the account by another device ([Step.StoppedElsewhere]).
         */
        data class Running(val key: String?, val endServer: Long?, val fuseLit: Boolean, val stoppedElsewhere: Boolean = false) : Here
    }

    sealed interface Step {
        data object Stay : Step
        /** Follow [session]: block here for [remainingMs], with a fuse already burning for [fuseLeftMs]. */
        data class Follow(val session: Node, val key: String, val remainingMs: Long, val fuseLeftMs: Long?) : Step
        /** Another device lit the fuse on the session running here: light it here, [leftMs] to go. */
        data class LightFuse(val leftMs: Long) : Step
        /** The fuse on the session running here burned down: it's over, bailed out. */
        data object StandDown : Step
        /**
         * The session running here was switched off on the account before its end, by a write that isn't an end:
         * isActive false with no endReason. Desktop 1.3.2's disarm recovery does exactly that, and keeps the old
         * originDeviceId, so on this phone's own session it reads like this phone's echo. It isn't, and it isn't a
         * stop either (DESIGN decided 5: a desktop emergency disarm stays on the laptop): this phone keeps blocking to
         * its own end, and only says that the PC isn't locked any more. No end is owed for it ([endDecision] drops it).
         */
        data object StoppedElsewhere : Step
    }

    /**
     * The reconcile. Called with the latest sessionState on every push, listener change, app open, watcher tick and
     * boot, so a missed push is caught up on the next one. [done]: keys of sessions that ended here for good
     * ([endsForGood]). A session whose copy here broke (force stop, permission removed, process death) isn't in it,
     * so while the account's session still runs, this phone rejoins it as a follower, even one it started.
     *
     * Never stands down early: a remote isActive:false or a deleted node (a 1.3.1 emergency disarm, a stale echo)
     * changes nothing here; the phone keeps blocking to its own deadline. Only a fuse on this very session that has
     * burned down ends it, as a bail-out.
     */
    fun decide(node: Any?, serverNow: Long, me: String, here: Here, done: Set<String>): Step {
        when (here) {
            Here.Idle -> {
                val live = live(node, serverNow) ?: return Step.Stay
                val key = followKey(live)
                if (key in done) return Step.Stay
                val end = live.endTime!!
                val remaining = end - serverNow
                if (remaining < MIN_FOLLOW_MS) return Step.Stay
                val fuse = live.bailoutEnd?.takeIf { it < end }?.let { it - serverNow }
                return Step.Follow(live, key, remaining, fuse)
            }
            is Here.Running -> {
                val key = here.key ?: return Step.Stay
                val n = parse(node) ?: return Step.Stay
                if (!same(n, key, here.endServer)) return Step.Stay
                val end = n.endTime ?: here.endServer ?: return Step.Stay
                val fuse = n.bailoutEnd
                // A fuse that would outlast the session doesn't count: the session completes first.
                if (fuse != null && fuse < end) {
                    if (fuse <= serverNow) return Step.StandDown
                    if (!here.fuseLit) return Step.LightFuse(fuse - serverNow)
                }
                if (stoppedElsewhere(n, serverNow, end) && !here.stoppedElsewhere) return Step.StoppedElsewhere
                return Step.Stay
            }
        }
    }

    /**
     * [n] (already known to be the session running here) switched off early by something other than an end: no
     * endReason (desktop 1.3.2's disarm recovery) or "disarmed" (the fixed one).
     */
    fun stoppedElsewhere(n: Node, serverNow: Long, end: Long): Boolean =
        !n.isActive && (n.endReason == null || n.endReason == END_DISARMED) && serverNow < end

    // ── Bail-out ──────────────────────────────────────────────────────────────

    /**
     * The fuse transaction's update: [current] plus {bailoutEnd: serverNow + 5 min, bailoutBy: me}, nothing else. Null
     * (abort) unless [current] is still the running session [sessionId] with this build's shape and no fuse yet, and
     * the fuse would burn down before the session's end.
     */
    fun fuseUpdate(current: Any?, sessionId: String, me: String, serverNow: Long): Map<String, Any?>? {
        val n = parse(current) ?: return null
        val end = n.endTime ?: return null
        if (!n.isActive || n.id != sessionId || !canShareFuse(current)) return null
        if (n.bailoutEnd != null || end <= serverNow) return null
        val fuseEnd = serverNow + FUSE_MS
        if (fuseEnd >= end) return null
        val next = LinkedHashMap<String, Any?>()
        for ((k, v) in current as Map<*, *>) next[k.toString()] = v
        next["bailoutEnd"] = fuseEnd
        next["bailoutBy"] = me
        return next
    }

    /**
     * Whether [current] turns a fuse on [sessionId] down only for time: still that running session with no fuse, but
     * 5 minutes from [serverNow] reaches its end. The phone then puts its own fuse out ([Session.putOutFuse]).
     */
    fun fuseTooLate(current: Any?, sessionId: String, serverNow: Long): Boolean {
        val n = parse(current) ?: return false
        val end = n.endTime ?: return false
        return n.isActive && n.id == sessionId && n.bailoutEnd == null && serverNow + FUSE_MS >= end
    }

    /** What a finished fuse transaction means: is a fuse on [key] on the server, and did this phone light it. */
    data class FuseResult(val shared: Boolean, val byMe: Boolean)

    fun fuseSettled(committed: Boolean, value: Any?, key: String, me: String): FuseResult {
        val n = parse(value)
        val lit = n != null && n.id == key && n.bailoutEnd != null
        return FuseResult(shared = lit, byMe = committed && lit && n!!.bailoutBy == me)
    }

    private val isBailedEntry = { e: Any? ->
        val r = e as? Map<*, *>
        r != null && (r["bailedOut"] == true || r["status"] == "bailed-out") && r["timestamp"] is Number
    }

    /**
     * Has this account bailed out today on any device, by what the server holds (desktop bailedOutTodayOnServer)? A
     * fuse armed on the session ([node].bailoutEnd), or a bailed-out history entry, on this phone's day [today].
     */
    fun bailedOutToday(node: Any?, history: Any?, today: String, dayOf: (Long) -> String): Boolean {
        val fuse = parse(node)?.bailoutEnd
        if (fuse != null && dayOf(fuse) == today) return true
        val h = history as? Map<*, *> ?: return false
        return h.values.any { isBailedEntry(it) && dayOf(((it as Map<*, *>)["timestamp"] as Number).toLong()) == today }
    }

    fun dayOf(ms: Long, zone: ZoneId): String = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toString()

    // ── Ending ────────────────────────────────────────────────────────────────

    /**
     * Whether a session that ended here with [reason] is over for this phone: completed or bailed out. Any other
     * ending is a break, and the phone rejoins the account's session if it's still running.
     */
    fun endsForGood(reason: String): Boolean = reason == "complete" || reason == "bailed-out"

    /** [set] with [item] added, keeping at most [keep] (the newest by insertion). */
    fun capped(set: Set<String>, item: String, keep: Int): Set<String> =
        (set.toList().filter { it != item }.takeLast(keep - 1) + item).toCollection(LinkedHashSet())

    /** How the session ended here, for who writes its end. */
    enum class EndHow { NATURAL, FUSE }

    /**
     * The end this phone owes when a shared session ends here, or null. The device that started it writes a natural
     * end ([origin]; whatever happened here, at its endTime); the device that lit the fuse writes a bail-out's. A
     * follower's natural end, or a fuse another device lit, writes nothing.
     */
    fun endOwed(bailedOut: Boolean, origin: Boolean, fuseByMe: Boolean): EndHow? = when {
        bailedOut -> if (fuseByMe) EndHow.FUSE else null
        origin -> EndHow.NATURAL
        else -> null
    }

    /** An end waiting to be written: "key|how". */
    data class PendingEnd(val key: String, val how: EndHow) {
        fun encode() = "$key|${how.name}"

        companion object {
            fun decode(s: String?): PendingEnd? {
                val p = s?.split('|') ?: return null
                if (p.size != 2 || !validId(p[0])) return null
                return PendingEnd(p[0], runCatching { EndHow.valueOf(p[1]) }.getOrNull() ?: return null)
            }
        }
    }

    sealed interface EndDecision {
        data class Write(val reason: String) : EndDecision
        /** Too early: the rules would refuse it, and the laptop would stop. Try again later. */
        data class Wait(val ms: Long) : EndDecision
        /** Not ours to write (another device's, or another session by now): forget it. */
        data object Drop : EndDecision
    }

    /**
     * Whether this phone writes the end of the session it knew as [pending]. Never early: a natural end only at or
     * after endTime and only by the device that started it; a fuse end only after the fuse burned down and only by
     * the device that lit it. Always only while sessionState still holds that session.
     */
    fun endDecision(node: Any?, pending: PendingEnd, me: String, serverNow: Long): EndDecision {
        val n = parse(node) ?: return EndDecision.Drop
        if (!n.isActive || n.id != pending.key) return EndDecision.Drop
        val end = n.endTime ?: return EndDecision.Drop
        return when (pending.how) {
            EndHow.NATURAL -> when {
                n.originDeviceId != me -> EndDecision.Drop
                serverNow < end -> EndDecision.Wait(end - serverNow)
                else -> EndDecision.Write(END_COMPLETED)
            }
            EndHow.FUSE -> {
                val fuse = n.bailoutEnd
                when {
                    fuse == null || n.bailoutBy != me || fuse >= end -> EndDecision.Drop
                    serverNow < fuse -> EndDecision.Wait(fuse - serverNow)
                    else -> EndDecision.Write(END_BAILED)
                }
            }
        }
    }
}

/**
 * The only writes the shared session makes outside the history, each with its own guard. Everything else stays
 * refused: [CloudPaths.guard] and [SharedHistory.guard] are unchanged.
 */
object SessionWrites {
    val START_KEYS = setOf(
        "isActive", "guard", "v", "id", "startedAt", "endTime", "lengthMs", "kind", "objective", "blockedUrls", "originDeviceId",
    )
    val FUSE_KEYS = setOf("bailoutEnd", "bailoutBy")
    val DEVICE_KEYS = setOf("platform", "name", "fcmToken", "fcmUpdatedAt")

    private fun uid(uid: String) = require(uid.isNotBlank() && uid.none { it in ".#$[]/" }) { "bad uid" }

    fun sessionState(uid: String): String {
        uid(uid)
        return "users/$uid/sessionState"
    }

    fun focusActive(uid: String): String {
        uid(uid)
        return "users/$uid/config/focusActive"
    }

    fun device(uid: String, deviceId: String): String {
        uid(uid)
        require(SharedSession.validId(deviceId)) { "bad device id" }
        return "users/$uid/devices/$deviceId"
    }

    /** The start transaction: exactly the contract's shape, at exactly users/$uid/sessionState. */
    fun guardStart(uid: String, path: String, value: Map<String, Any?>) {
        require(path == sessionState(uid)) { "refusing a session start at $path" }
        require(value.keys == START_KEYS) { "a session start writes exactly $START_KEYS, not ${value.keys}" }
        require(value["isActive"] == true && value["guard"] == SharedSession.GUARD && value["v"] == SharedSession.VERSION) { "bad start flags" }
        require(SharedSession.validId(value["id"] as? String) && SharedSession.validId(value["originDeviceId"] as? String)) { "bad ids" }
        val started = value["startedAt"] as? Long
        val length = value["lengthMs"] as? Long
        require(started != null && length != null && length in 1..SharedSession.MAX_LENGTH_MS && value["endTime"] == started + length) { "bad times" }
        require(value["kind"] == SharedSession.MANUAL || value["kind"] == SharedSession.SCHEDULED) { "bad kind" }
        require(((value["objective"] as? String)?.length ?: Int.MAX_VALUE) <= SharedSession.OBJECTIVE_MAX) { "bad objective" }
        require((value["blockedUrls"] as? List<*>)?.all { it is String } == true) { "bad blockedUrls" }
    }

    /** The fuse transaction: [after] is [before] plus bailoutEnd and bailoutBy, and nothing else changes. */
    fun guardFuse(uid: String, path: String, before: Map<*, *>, after: Map<String, Any?>) {
        require(path == sessionState(uid)) { "refusing a fuse at $path" }
        require(!before.containsKey("bailoutEnd")) { "a fuse is already lit" }
        require(after.keys == before.keys.map { it.toString() }.toSet() + FUSE_KEYS) { "a fuse adds exactly $FUSE_KEYS" }
        for ((k, v) in before) require(after[k.toString()] == v) { "a fuse may not change $k" }
        require(after["bailoutEnd"] is Long && SharedSession.validId(after["bailoutBy"] as? String)) { "bad fuse" }
    }

    /** The end: isActive false, why and when, and config/focusActive false, in one update. Nothing else. */
    fun end(uid: String, reason: String, endedAt: Long): Map<String, Any> {
        val s = sessionState(uid)
        val updates = linkedMapOf<String, Any>(
            "$s/isActive" to false,
            "$s/endReason" to reason,
            "$s/endedAt" to endedAt,
            focusActive(uid) to false,
        )
        guardEnd(uid, updates)
        return updates
    }

    fun guardEnd(uid: String, updates: Map<String, Any?>) {
        val s = sessionState(uid)
        val allowed = setOf("$s/isActive", "$s/endReason", "$s/endedAt", focusActive(uid))
        require(updates.keys == allowed) { "a session end writes exactly $allowed, not ${updates.keys}" }
        require(updates["$s/isActive"] == false && updates[focusActive(uid)] == false) { "an end only clears" }
        require(updates["$s/endReason"] == SharedSession.END_COMPLETED || updates["$s/endReason"] == SharedSession.END_BAILED) { "bad reason" }
        require(updates["$s/endedAt"] is Long) { "bad endedAt" }
    }

    /** After a start commits: config/focusActive = true, nothing else. */
    fun guardFocus(uid: String, path: String, value: Any?) {
        require(path == focusActive(uid) && value == true) { "refusing $path = $value" }
    }

    /** This phone's own devices/{id} row: exactly platform, name, fcmToken and fcmUpdatedAt. */
    fun guardDevice(uid: String, deviceId: String, path: String, record: Map<String, Any?>) {
        require(path == device(uid, deviceId)) { "refusing a device row at $path" }
        require(record.keys == DEVICE_KEYS) { "a device row is exactly $DEVICE_KEYS, not ${record.keys}" }
        require(record["platform"] == "android") { "bad platform" }
        require(((record["name"] as? String)?.length ?: Int.MAX_VALUE) <= Devices.NAME_MAX) { "bad name" }
        require(((record["fcmToken"] as? String)?.length ?: Int.MAX_VALUE) in 1..4096) { "bad token" }
    }
}

/** This phone's row in users/$uid/devices, which the Cloud Function reads to wake it. */
object Devices {
    const val NAME_MAX = 60

    /** "pixel 8", lower case, ≤ 60. */
    fun name(model: String?): String = (model?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "android phone").take(NAME_MAX)

    /** The row, with [stamp] as fcmUpdatedAt (ServerValue.TIMESTAMP: the rules want the server's now). */
    fun record(name: String, token: String, stamp: Any): Map<String, Any> =
        linkedMapOf("platform" to "android", "name" to name.take(NAME_MAX), "fcmToken" to token, "fcmUpdatedAt" to stamp)

    /**
     * Whether the row has to be written again: missing (desktop 1.3.1's daily reset deletes every devices row), not
     * this phone's platform, or holding another token. Needs a token to write at all.
     */
    fun needsRegister(row: Any?, token: String?): Boolean {
        if (token.isNullOrEmpty()) return false
        val r = row as? Map<*, *> ?: return true
        return r["platform"] != "android" || r["fcmToken"] != token
    }
}

/**
 * The block list during a followed session: everything this phone blocks, plus the apps the remote session's sites
 * map to. It can only add. And the other way: the sites the phone's apps stand for, for a phone start's blockedUrls.
 */
object FollowBlocks {
    /** Well-known sites and their Android apps. */
    val APPS: Map<String, Set<String>> = mapOf(
        "youtube.com" to setOf("com.google.android.youtube"),
        "instagram.com" to setOf("com.instagram.android"),
        "tiktok.com" to setOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
        "reddit.com" to setOf("com.reddit.frontpage"),
        "x.com" to setOf("com.twitter.android"),
        "twitter.com" to setOf("com.twitter.android"),
        "facebook.com" to setOf("com.facebook.katana"),
        "snapchat.com" to setOf("com.snapchat.android"),
        "netflix.com" to setOf("com.netflix.mediaclient"),
        "twitch.tv" to setOf("tv.twitch.android.app"),
        "discord.com" to setOf("com.discord"),
        "pinterest.com" to setOf("com.pinterest"),
        "threads.net" to setOf("com.instagram.barcelona"),
    )

    /** "https://www.YouTube.com/watch" → "youtube.com". Null for what isn't a host. */
    fun host(url: String): String? {
        var h = url.trim().lowercase().substringAfter("://").substringBefore('/').substringBefore('?').substringBefore(':')
        if (h.startsWith("www.")) h = h.removePrefix("www.")
        return h.takeIf { it.contains('.') && it.none { c -> c.isWhitespace() } }
    }

    /** The apps the remote session's sites stand for (a subdomain counts as its site). */
    fun extraApps(remoteUrls: List<String>): Set<String> = remoteUrls.mapNotNull { host(it) }.flatMap { h ->
        APPS.entries.filter { (site, _) -> h == site || h.endsWith(".$site") }.flatMap { it.value }
    }.toSet()

    /** What a followed session blocks: [own] (already cleaned) plus [extra], minus what can never be blocked. */
    fun blocked(own: Set<String>, extra: Set<String>, never: Set<String>): Set<String> = own + (extra - never)

    /** The sites the phone's own [apps] stand for, for a phone start's blockedUrls. Sorted, no repeats. */
    fun sitesFor(apps: Set<String>): List<String> =
        APPS.entries.filter { (_, pkgs) -> pkgs.any { it in apps } }.map { it.key }.distinct().sorted()
}
