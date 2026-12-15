package com.lockin.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** The Pack's rules: who ranks where, and exactly what a friend can see. */
class PackTest {
    private val zone = ZoneId.of("Asia/Singapore")
    private val now = Instant.parse("2026-12-16T04:00:00Z").toEpochMilli() // Wed 16 Dec, noon
    private fun min(n: Long) = n * 60_000

    // ─ The board ─

    @Test fun `the board ranks by locked-in minutes, most first, with you in your place`() {
        val friends = listOf(Pack.Friend("a", "ANA", minutes = 90), Pack.Friend("b", "BO", minutes = 300), Pack.Friend("c", "CY", minutes = 0))
        assertEquals(
            listOf(Pack.Place(1, "BO", 300, false), Pack.Place(2, "You", 120, true), Pack.Place(3, "ANA", 90, false), Pack.Place(4, "CY", 0, false)),
            Pack.board(120, friends),
        )
    }

    @Test fun `the same minutes share a place`() {
        val friends = listOf(Pack.Friend("z", "ZED", minutes = 60), Pack.Friend("a", "ana", minutes = 60), Pack.Friend("b", "BO", minutes = 10))
        assertEquals(listOf("1 You", "1 ana", "1 ZED", "4 BO"), Pack.board(60, friends).map { "${it.rank} ${it.name}" })
    }

    @Test fun `a friend who doesn't share isn't on it, locked in or not`() {
        val friends = listOf(Pack.Friend("a", "ANA", since = now, minutes = null), Pack.Friend("b", "BO", waiting = true))
        assertEquals(listOf("You"), Pack.board(5, friends).map { it.name })
    }

    @Test fun `a place holds a name and minutes, nothing about screen time or apps`() {
        assertEquals(setOf("rank", "name", "minutes", "me"), Pack.Place::class.java.declaredFields.map { it.name }.filter { !it.startsWith("$") }.toSet())
    }

    // ─ Privacy: what leaves this phone ─

    @Test fun `friends are sent two things - locked in since, and the week's minutes - and nothing else`() {
        assertEquals(mapOf("state" to "locked-in", "lastChanged" to 5L), Pack.locked(5))
        assertEquals(setOf("state", "lastChanged"), Pack.away(0L).keys)
        assertEquals(mapOf("week" to "2026-12-14", "minutes" to 75L), Pack.week("2026-12-14", 75))
        assertEquals(mapOf("from" to "me", "at" to 1L), Pack.request("me", "you", 1L).second)
    }

    @Test fun `the database rules let a friend read the week and presence, and take nothing more in the week`() {
        val rules = java.io.File("../../../database.rules.json").readText()
        val pack = rules.substringAfter("\"pack\": {").substringBefore("\"presence\": {")
        assertTrue(pack.contains("\".read\": \"auth != null && root.child('users/' + \$uid + '/friends/' + auth.uid).exists()\""))
        assertTrue(pack.contains("\"\$other\": { \".validate\": false }"))
        assertEquals(setOf("week", "minutes"), Regex("\"(\\w+)\": \\{").findAll(pack).map { it.groupValues[1] }.toSet())
    }

    // ─ Reading it ─

    @Test fun `the week is named by its Monday, on this phone's calendar`() {
        assertEquals("2026-12-14", Pack.weekKey(now, zone))
        assertEquals("2026-12-14", Pack.weekKey(Instant.parse("2026-12-20T15:59:00Z").toEpochMilli(), zone))
        assertEquals("2026-12-21", Pack.weekKey(Instant.parse("2026-12-20T16:00:00Z").toEpochMilli(), zone))
    }

    @Test fun `a week not brought up to date yet counts as none, not last week's`() {
        assertEquals(75L, Pack.sharedMinutes(mapOf("week" to "2026-12-14", "minutes" to 75L), "2026-12-14"))
        assertEquals(0L, Pack.sharedMinutes(mapOf("week" to "2026-12-07", "minutes" to 900L), "2026-12-14"))
        assertNull(Pack.sharedMinutes(null, "2026-12-14"))
    }

    @Test fun `locked in as the laptop writes it, and not a session that never said it ended`() {
        assertEquals(now - min(18), Pack.lockedSince(mapOf("state" to "locked-in", "lastChanged" to now - min(18)), now))
        assertNull(Pack.lockedSince(mapOf("state" to "online", "lastChanged" to now), now))
        assertNull(Pack.lockedSince(mapOf("state" to "locked-in", "lastChanged" to now - min(25 * 60)), now))
        assertNull(Pack.lockedSince(null, now))
    }

    @Test fun `the friends list by uid, with an old laptop entry's value`() {
        assertEquals(mapOf("ana" to "ana", "bo" to "-Nx1"), Pack.friendKeys(mapOf("ana" to true, "-Nx1" to "bo")))
        assertEquals(listOf("cy", "di"), Pack.requestUids(mapOf("di" to mapOf("at" to 9L), "cy" to mapOf("at" to 3L), "ana" to mapOf("at" to 1L)), setOf("ana")))
    }

    @Test fun `a friend's own request says they added you back, and is never a question`() {
        val node = mapOf("ana" to mapOf("at" to 9L), "di" to mapOf("at" to 3L))
        assertEquals(setOf("ana"), Pack.addedBack(node, setOf("ana", "bo")))
        assertEquals(listOf("di"), Pack.requestUids(node, setOf("ana", "bo")))
        assertEquals(emptySet<String>(), Pack.addedBack(null, setOf("ana")))
    }

    @Test fun `a username as typed`() {
        assertEquals("focus_4821", Pack.handle(" FOCUS_4821 "))
        assertEquals("ana", Pack.handle("@Ana"))
        for (bad in listOf("", "a b", "a/b", "ana.", "x".repeat(21), "é")) assertNull(bad, Pack.handle(bad))
    }

    // ─ Writing it ─

    @Test fun `accept, decline, remove and delete touch only the two people's entries`() {
        assertEquals(mapOf("users/me/friends/ana" to true, "friendRequests/me/ana" to null), Pack.accept("me", "ana"))
        assertEquals(mapOf("friendRequests/me/ana" to null), Pack.decline("me", "ana"))
        assertEquals(
            mapOf("users/me/friends/-Nx1" to null, "users/ana/friends/me" to null, "friendRequests/me/ana" to null, "friendRequests/ana/me" to null),
            Pack.remove("me", "ana", "-Nx1"),
        )
        assertEquals(mapOf("users/ana/friends/me" to null, "friendRequests/ana/me" to null, "friendRequests/me" to null), Pack.leaveAll("me", setOf("ana")))
    }

    @Test fun `this phone keeps its own row right, and only its own`() {
        val me = "android-1"
        fun at(state: String, t: Long) = mapOf("state" to state, "lastChanged" to t)
        assertEquals(Pack.Say.Locked, Pack.say(100, null, me))
        assertEquals(Pack.Say.Nothing, Pack.say(100, mapOf(me to at("locked-in", 100)), me))
        assertEquals("a 1.3.x laptop wrote over the whole node", Pack.Say.Locked, Pack.say(100, at("online", 120), me))
        assertEquals("the laptop's row says nothing about this phone", Pack.Say.Locked, Pack.say(100, mapOf("pc" to at("locked-in", 100)), me))
        assertEquals("this phone's earlier session", Pack.Say.Locked, Pack.say(200, mapOf(me to at("locked-in", 100)), me))
        assertEquals(Pack.Say.Away, Pack.say(null, mapOf(me to at("locked-in", 100)), me))
        assertEquals(Pack.Say.Nothing, Pack.say(null, mapOf("pc" to at("locked-in", 100)), me))
        assertEquals(Pack.Say.Nothing, Pack.say(null, mapOf(me to at("offline", 100)), me))
        assertEquals(Pack.Say.Nothing, Pack.say(null, null, me))
    }

    // ─ Words ─

    @Test fun `the invite has your username and no link`() {
        assertEquals("Lock in with me on Lock-In. My username is FOCUS_4821. Search Lock-In on Google Play.", PackCopy.invite("FOCUS_4821"))
        assertEquals("Lock in with me on Lock-In. Search Lock-In on Google Play.", PackCopy.invite(null))
        assertFalse(PackCopy.invite("A").contains("http"))
    }

    @Test fun `L_White - a friend who locked in within the last half hour, the newest`() {
        fun f(name: String, ago: Long?) = Pack.Friend(name, name, since = ago?.let { now - min(it) })
        assertEquals("BO just locked in. Join them?", Pack.justLockedIn(listOf(f("ANA", 20), f("BO", 5), f("CY", null)), now))
        assertEquals("ANA just locked in. Join them?", Pack.justLockedIn(listOf(f("ANA", 30)), now))
        assertNull(Pack.justLockedIn(listOf(f("ANA", 31), f("CY", null)), now))
        assertNull(Pack.justLockedIn(emptyList(), now))
    }

    @Test fun `L_White - add a friend, only with none, at most once a week`() {
        val week = 7 * 24 * 60L
        assertEquals("Add a friend to your Pack?", Pack.ask(0, 0, null, now))
        assertNull(Pack.ask(0, 0, now - min(week - 1), now))
        assertEquals(Pack.ASK, Pack.ask(0, 0, now - min(week), now))
        assertNull("has a friend", Pack.ask(1, 0, null, now))
        assertNull("someone is asking already", Pack.ask(0, 1, null, now))
    }

    @Test fun `times on the board`() {
        assertEquals(listOf("0 min", "45 min", "2 h", "1 h 40 min"), listOf(0L, 45, 120, 100).map(PackCopy::time))
        assertEquals(listOf("Just started", "18 min so far"), listOf(0L, 18).map(PackCopy::soFar))
    }

    @Test fun `the Pack is free`() {
        assertTrue(ProFeature.entries.none { (it.title + it.body).contains("friend", ignoreCase = true) || it.title.contains("Pack") })
    }
}
