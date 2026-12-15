package com.lockin.android.domain

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** The Pack (Phase 3): the words. Verbatim in docs/spec/SCREENS.md. */
object PackCopy {
    const val TITLE = "Pack"
    const val SIGN_IN_TITLE = "Sign in to use the Pack"
    const val SIGN_IN_BODY = "Add friends, see who's locked in, and lock in together. It's free."
    const val SIGN_IN = "Sign in"

    const val NOW = "Locked in now"
    const val NOW_NONE = "No one right now."
    /** How long a friend's session has run: "18 min so far". */
    fun soFar(minutes: Long): String = if (minutes < 1) "Just started" else "${time(minutes)} so far"
    /** "45 min", "2 h", "1 h 40 min". */
    fun time(minutes: Long): String = when {
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0L -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }
    const val OFFLINE = "You're offline. This updates when you're back."
    const val LOADING = "Loading…"

    const val WEEK = "This week"
    const val SHARE = "Share my minutes"
    const val SHARE_NOTE = "Friends see your username and your locked-in minutes this week. Never your apps or your screen time."
    const val SHARE_OFF = "Turn it on to see friends who share theirs."
    const val SHARE_ALONE = "Friends who share their minutes show up here."
    /** Your own row on the board. */
    const val YOU = "You"

    const val INVITE = "Invite friends"
    const val ADD = "Add by username"
    /** The share sheet's text. No link until the listing is public. */
    fun invite(username: String?): String =
        "Lock in with me on Lock-In." + (username?.let { " My username is $it." } ?: "") + " Search Lock-In on Google Play."

    const val FRIENDS = "Friends"
    const val FRIENDS_NONE = "No friends yet. Add someone and you'll see when they're locked in."
    const val FRIENDS_NOTE = "People you add see your username and whether you're locked in now."
    const val LOCKED_IN = "Locked in"
    const val NOT_LOCKED = "Not locked in"
    const val WAITING = "Waiting for them to add you back"
    const val REMOVE = "Remove"
    fun removeTitle(name: String) = "Remove $name?"
    const val REMOVE_BODY = "You'll leave each other's Pack."
    const val CANCEL = "Cancel"

    const val REQUESTS = "Friend requests"
    const val ACCEPT = "Accept"
    const val DECLINE = "Decline"

    const val USERNAME = "Username"
    const val ADD_BUTTON = "Add"
    const val ADDING = "Adding…"
    const val DONE = "Done"
    fun added(name: String) = "$name is added. They'll be asked to add you back."
    fun addedBoth(name: String) = "$name is in your Pack."
    const val BAD_USERNAME = "Usernames are 1 to 20 letters, numbers or underscores."
    const val NOT_FOUND = "No one has that username."
    const val SELF = "That's your own username."
    const val ALREADY = "Already in your Pack."
    const val UNVERIFIED = "Confirm your email first (check your inbox), then add friends."
    const val FAILED = "That didn't go through. Check your connection and try again."

    /** First run, after Create account. */
    const val STEP_TITLE = "Focus with friends"
    const val STEP_BODY = "See when a friend is locked in, and lock in together. They see your username and whether you're locked in now."
    const val SKIP = "Skip"

    /** A friend with no name to show. */
    const val SOMEONE = "Someone"
}

/**
 * The Pack's data, shared with the laptop app: the same paths and shapes (useFriends.ts, ThePack.tsx, usePresence.ts),
 * plus `users/{uid}/pack`, the opt-in week. Everything here is pure; cloud/PackSync.kt reads and writes.
 */
object Pack {
    /** One person you added. [since]: when their session started (server time), while they're locked in. */
    data class Friend(
        val uid: String,
        val name: String,
        val since: Long? = null,
        /** They haven't added you back, so the rules hide whether they're locked in. */
        val waiting: Boolean = false,
        /** Their locked-in minutes this week; null when they don't share them. */
        val minutes: Long? = null,
    )

    /** Someone who added you. */
    data class Request(val uid: String, val name: String)

    /** One place on this week's board. */
    data class Place(val rank: Int, val name: String, val minutes: Long, val me: Boolean)

    private val HANDLE = Regex("^[a-z0-9_]{1,20}$")
    private const val LOCKED = "locked-in"
    private const val AWAY = "offline"
    /** A session runs at most this long (a schedule's 24 h): older than that, the phone or laptop went away mid-session. */
    private const val STALE_MS = 24 * 3_600_000L
    private const val SKEW_MS = 5 * 60_000L
    const val MAX_WEEK_MIN = 7 * 1440L

    /** What was typed, as the key usernames/ holds; null when it can't be one. */
    fun handle(typed: String): String? = typed.trim().removePrefix("@").lowercase(java.util.Locale.ROOT).takeIf(HANDLE::matches)

    private fun validUid(s: String) = s.isNotBlank() && s.none { it in "/.#$[]" }

    /** users/{uid}/friends, uid to key. The uid is the key; an old laptop entry has it as the value. */
    fun friendKeys(node: Any?): Map<String, String> = (node as? Map<*, *>).orEmpty().entries.mapNotNull { (k, v) ->
        val key = k as? String ?: return@mapNotNull null
        val uid = (v as? String) ?: key
        if (validUid(uid)) uid to key else null
    }.toMap()

    /** friendRequests/{uid}: who added you, oldest first, without anyone you've added already. */
    fun requestUids(node: Any?, friends: Set<String>): List<String> = (node as? Map<*, *>).orEmpty().entries
        .mapNotNull { (k, v) -> (k as? String)?.takeIf { validUid(it) && it !in friends }?.let { it to (((v as? Map<*, *>)?.get("at") as? Number)?.toLong() ?: 0L) } }
        .sortedBy { it.second }.map { it.first }

    /** friendRequests/{uid}: those from people already in [friends]. They've just added you back, and this is how they say so. */
    fun addedBack(node: Any?, friends: Set<String>): Set<String> =
        (node as? Map<*, *>).orEmpty().keys.mapNotNullTo(hashSetOf()) { k -> (k as? String)?.takeIf { it in friends } }

    enum class Status { LockedIn, Online, Offline }

    private class Row(val state: Any?, val at: Long)

    /** users/{uid}/presence: a row per device, and the one desktop 1.3.x keeps on the node itself. */
    private fun rows(presence: Any?): List<Row> {
        val p = presence as? Map<*, *> ?: return emptyList()
        return (listOf(p) + p.values.filterIsInstance<Map<*, *>>()).mapNotNull { m -> (m["lastChanged"] as? Number)?.let { Row(m["state"], it.toLong()) } }
    }

    /** When their running session started, on whichever device started first; null when they aren't locked in on any. */
    fun lockedSince(presence: Any?, now: Long): Long? =
        rows(presence).filter { it.state == LOCKED && now - it.at in -SKEW_MS..STALE_MS }.minOfOrNull { it.at }

    /** Every device as one status (SYNC_SPEC 5): locked in anywhere, else online anywhere, else offline. */
    fun status(presence: Any?, now: Long): Status = when {
        lockedSince(presence, now) != null -> Status.LockedIn
        rows(presence).any { it.state == "online" } -> Status.Online
        else -> Status.Offline
    }

    /** The Monday that starts this week, as the pack node names it: "2026-12-14". */
    fun weekKey(now: Long, zone: ZoneId): String = monday(now, zone).toString()

    private fun monday(now: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(now).atZone(zone).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    /** This week's minutes, every device: the one calculation You and the recap use too (Progress, AccountLog). */
    fun weekMinutes(sessions: List<SessionEntry>, now: Long, zone: ZoneId): Long =
        Progress.weekMinutes(sessions, now, zone).coerceIn(0, MAX_WEEK_MIN)

    /** A pack node's minutes for [week]: null when they don't share, 0 when it is still an earlier week's. */
    fun sharedMinutes(pack: Any?, week: String): Long? {
        val p = pack as? Map<*, *> ?: return null
        val min = (p["minutes"] as? Number)?.toLong() ?: return null
        return if (p["week"] == week) min.coerceIn(0, MAX_WEEK_MIN) else 0
    }

    /**
     * This week's board: you and the friends who share, by locked-in minutes and nothing else. Equal minutes share a
     * place and stand by name.
     */
    fun board(mine: Long, friends: List<Friend>): List<Place> {
        val all = friends.mapNotNull { f -> f.minutes?.let { Place(0, f.name, it, me = false) } } + Place(0, PackCopy.YOU, mine, me = true)
        return all.sortedWith(compareByDescending<Place> { it.minutes }.thenBy { !it.me }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            .map { p -> p.copy(rank = 1 + all.count { it.minutes > p.minutes }) }
    }

    /** Friends locked in now, the newest session first. */
    fun lockedIn(friends: List<Friend>): List<Friend> = friends.filter { it.since != null }.sortedByDescending { it.since }

    // ─ What this phone writes ─

    /** Your entry for them. They're told separately ([request]): the rules check this entry first. */
    fun add(me: String, them: String): Map<String, Any?> = mapOf("users/$me/friends/$them" to true)

    /** [at] is the server's clock (ServerValue.TIMESTAMP): the rules take nothing else. */
    fun request(me: String, them: String, at: Any): Pair<String, Map<String, Any>> = "friendRequests/$them/$me" to mapOf("from" to me, "at" to at)

    /** Accept, or add someone who had already added you: your entry, and their request goes, together. */
    fun accept(me: String, them: String): Map<String, Any?> = add(me, them) + ("friendRequests/$me/$them" to null)

    fun decline(me: String, them: String): Map<String, Any?> = mapOf("friendRequests/$me/$them" to null)

    /** Out of each other's list, and any request between you. [key]: their entry's key in your list ([friendKeys]). */
    fun remove(me: String, them: String, key: String): Map<String, Any?> = mapOf(
        "users/$me/friends/$key" to null,
        "users/$them/friends/$me" to null,
        "friendRequests/$me/$them" to null,
        "friendRequests/$them/$me" to null,
    )

    /** Before an account is deleted: out of its friends' lists, and its requests both ways (b2.ts deleteCleanupUpdates). */
    fun leaveAll(me: String, friends: Set<String>): Map<String, Any?> =
        friends.flatMap { listOf("users/$it/friends/$me" to null, "friendRequests/$it/$me" to null) }.toMap() + ("friendRequests/$me" to null)

    /** What friends see while you're locked in: that you are, and since when. Nothing else is ever in it. */
    fun locked(startedAt: Long): Map<String, Any> = mapOf("state" to LOCKED, "lastChanged" to startedAt)

    fun away(at: Any): Map<String, Any> = mapOf("state" to AWAY, "lastChanged" to at)

    /** What friends see of your week, when you share it. Nothing else is ever in it. */
    fun week(week: String, minutes: Long): Map<String, Any> = mapOf("week" to week, "minutes" to minutes.coerceIn(0, MAX_WEEK_MIN))

    enum class Say { Nothing, Locked, Away }

    /** The running session's start as friends may see it: none for a schedule's, which isn't "locked in" to them. */
    fun shownStart(startedWall: Long?, kind: String?): Long? = startedWall?.takeIf { kind != SessionEntry.SCHEDULED }

    /**
     * What to do about this phone's own row, presence/{[deviceId]}. [startedAt]: the session running here, or null. A row
     * that isn't what it should be (wiped by a 1.3.x laptop, or an earlier session's) is written again.
     */
    fun say(startedAt: Long?, presence: Any?, deviceId: String): Say {
        val row = (presence as? Map<*, *>)?.get(deviceId) as? Map<*, *>
        val locked = row?.get("state") == LOCKED
        return when {
            startedAt != null -> if (locked && (row?.get("lastChanged") as? Number)?.toLong() == startedAt) Say.Nothing else Say.Locked
            locked -> Say.Away
            else -> Say.Nothing
        }
    }

    // ─ L.White's lines ─

    /** A friend's session this new is worth saying. */
    const val JUST_MS = 30 * 60_000L
    const val ASK_EVERY_MS = 7 * 86_400_000L
    const val ASK = "Add a friend to your Pack?"

    /** "ANA just locked in. Join them?": the newest session a friend started within the last half hour. */
    fun justLockedIn(friends: List<Friend>, now: Long): String? = lockedIn(friends).firstOrNull { now - it.since!! <= JUST_MS }
        ?.let { "${it.name} just locked in. Join them?" }

    /** "Add a friend to your Pack?": signed in, no friends and no one asking, at most once a week. */
    fun ask(friends: Int, requests: Int, askedAt: Long?, now: Long): String? =
        ASK.takeIf { friends == 0 && requests == 0 && (askedAt == null || now - askedAt >= ASK_EVERY_MS || askedAt > now) }
}
