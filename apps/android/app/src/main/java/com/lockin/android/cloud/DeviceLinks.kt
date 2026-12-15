package com.lockin.android.cloud

/**
 * The connected system, read from the account (0.6 redesign, behind [DeviceFlag]):
 * - `users/{uid}/devices/{id}/lastSeen`: the laptop app's heartbeat (server ms). Online = seen within [ONLINE_MS].
 * - `users/{uid}/sessionDevices/{sessionId}/{deviceId}`: minutes each device was locked in that shared session.
 * The desktop writes both; until it does, every line here says "not connected" and every session is phone only.
 * Pure: no Firebase, so the rules are tested on their own.
 */
object DeviceLinks {
    /** Seen this recently: online. */
    const val ONLINE_MS = 2 * 60_000L

    const val NOT_CONNECTED = "Laptop · not connected"
    const val ONLINE = "Laptop · online"
    const val OFFLINE = "Laptop · offline"

    sealed interface Laptop {
        data object NotConnected : Laptop
        data class Online(val name: String?) : Laptop
        data class Offline(val name: String?, val lastSeen: Long) : Laptop
    }

    /**
     * The laptop line from the whole `devices` node ([devices]: the snapshot's value). Only rows that are not phones
     * (`platform` other than "android"), not [thisDevice], and that carry a numeric `lastSeen` count; the latest wins.
     * [now] is the server's clock. A `lastSeen` in the future (clock skew) counts as now.
     */
    fun laptop(devices: Any?, thisDevice: String?, now: Long): Laptop {
        val rows = devices as? Map<*, *> ?: return Laptop.NotConnected
        val best = rows.entries.mapNotNull { (id, v) ->
            val row = v as? Map<*, *> ?: return@mapNotNull null
            // Phones report in too (kind "android"): another phone is never "the laptop".
            if (id == thisDevice || row["platform"] == "android" || row["kind"] == "android") return@mapNotNull null
            val seen = (row["lastSeen"] as? Number)?.toLong()?.takeIf { it > 0 } ?: return@mapNotNull null
            (row["name"] as? String)?.takeIf { it.isNotBlank() } to seen
        }.maxByOrNull { it.second } ?: return Laptop.NotConnected
        val (name, seen) = best
        return if (now - seen <= ONLINE_MS) Laptop.Online(name) else Laptop.Offline(name, seen)
    }

    fun label(l: Laptop): String = when (l) {
        Laptop.NotConnected -> NOT_CONNECTED
        is Laptop.Online -> ONLINE
        is Laptop.Offline -> OFFLINE
    }
}

/**
 * Honest minutes: the minutes of a session when every device in it was locked. Phone only: the rest of the phone's
 * minutes, and every session no other device joined. Shown side by side, neither as a failure.
 */
object HonestMinutes {
    data class Split(val honest: Long, val phoneOnly: Long) {
        operator fun plus(o: Split) = Split(honest + o.honest, phoneOnly + o.phoneOnly)
    }

    val NONE = Split(0, 0)

    /**
     * One session: [phoneMinutes] this phone counted, [others] the `sessionDevices/{sessionId}` node. Each other
     * device's value is its locked minutes, as a number or `{ lockedMinutes: n }`. With per-device totals (not
     * times), "every device locked" is at most the smallest total; the phone is locked the whole session (a break
     * ends the counting), so the smallest total is the overlap for a laptop that joined part-way.
     */
    fun session(phoneMinutes: Long, others: Any?, thisDevice: String?): Split {
        val phone = phoneMinutes.coerceAtLeast(0)
        val mins = (others as? Map<*, *>)?.entries?.mapNotNull { (id, v) ->
            if (id == thisDevice) return@mapNotNull null
            val n = when (v) {
                is Number -> v
                is Map<*, *> -> v["lockedMinutes"] as? Number
                else -> null
            }?.toLong()
            n?.takeIf { it >= 0 }
        }.orEmpty()
        if (mins.isEmpty()) return Split(0, phone)
        val honest = minOf(phone, mins.min())
        return Split(honest, phone - honest)
    }

    /**
     * How many devices were locked in one session: this phone, plus each other device in [others] with locked
     * minutes above 0. Nothing known: 1 (the phone), never more than the data shows.
     */
    fun devices(others: Any?, thisDevice: String?): Int = 1 + ((others as? Map<*, *>)?.entries?.count { (id, v) ->
        if (id == thisDevice) return@count false
        val n = when (v) {
            is Number -> v
            is Map<*, *> -> v["lockedMinutes"] as? Number
            else -> null
        }?.toLong()
        n != null && n > 0
    } ?: 0)

    /** A week: each session's split added up. [others] by shared session id (null: never shared, phone only). */
    fun week(sessions: List<Pair<Long, String?>>, others: Map<String, Any?>, thisDevice: String?): Split =
        sessions.fold(NONE) { acc, (minutes, id) -> acc + session(minutes, id?.let { others[it] }, thisDevice) }
}
