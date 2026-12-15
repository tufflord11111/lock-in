package com.lockin.android.cloud

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceLinksTest {
    private val now = 1_800_000_000_000L
    private val me = "android-me"

    private fun row(platform: String, lastSeen: Any? = null, name: String? = "work laptop") =
        mapOf("platform" to platform, "name" to name, "lastSeen" to lastSeen)

    @Test fun `nothing written yet - not connected`() {
        assertEquals(DeviceLinks.Laptop.NotConnected, DeviceLinks.laptop(null, me, now))
        assertEquals(DeviceLinks.Laptop.NotConnected, DeviceLinks.laptop(emptyMap<String, Any>(), me, now))
        // A laptop row from before lastSeen existed (only lastSync): still not connected.
        assertEquals(DeviceLinks.Laptop.NotConnected, DeviceLinks.laptop(mapOf("w1" to mapOf("platform" to "windows", "lastSync" to now)), me, now))
        assertEquals(DeviceLinks.NOT_CONNECTED, DeviceLinks.label(DeviceLinks.Laptop.NotConnected))
    }

    @Test fun `seen within 2 minutes - online, after that - offline`() {
        assertEquals(DeviceLinks.Laptop.Online("work laptop"), DeviceLinks.laptop(mapOf("w1" to row("windows", now - 120_000)), me, now))
        assertEquals(DeviceLinks.Laptop.Offline("work laptop", now - 120_001), DeviceLinks.laptop(mapOf("w1" to row("windows", now - 120_001)), me, now))
        assertEquals("Laptop · online", DeviceLinks.label(DeviceLinks.Laptop.Online(null)))
        assertEquals("Laptop · offline", DeviceLinks.label(DeviceLinks.Laptop.Offline(null, 0)))
    }

    @Test fun `a clock a little ahead still counts as online`() {
        assertEquals(DeviceLinks.Laptop.Online("work laptop"), DeviceLinks.laptop(mapOf("w1" to row("windows", now + 5_000)), me, now))
    }

    @Test fun `phones and this device never count as the laptop, the latest laptop wins`() {
        val rows = mapOf(
            me to row("windows", now),
            "a2" to row("android", now),
            "w-old" to row("windows", now - 3_600_000, "old laptop"),
            "w-new" to row("windows", now - 60_000, "new laptop"),
            "bad" to row("windows", "Yesterday"),
        )
        assertEquals(DeviceLinks.Laptop.Online("new laptop"), DeviceLinks.laptop(rows, me, now))
        assertEquals(DeviceLinks.Laptop.Offline("old laptop", now - 3_600_000), DeviceLinks.laptop(rows - "w-new", me, now))
    }

    @Test fun `no other device in the session - all phone only`() {
        assertEquals(HonestMinutes.Split(0, 25), HonestMinutes.session(25, null, me))
        assertEquals(HonestMinutes.Split(0, 25), HonestMinutes.session(25, mapOf(me to 25), me))
        assertEquals(HonestMinutes.Split(0, 25), HonestMinutes.session(25, mapOf("w1" to "lots"), me))
    }

    @Test fun `every device locked - the smallest total is honest, the rest is phone only`() {
        assertEquals(HonestMinutes.Split(25, 0), HonestMinutes.session(25, mapOf("w1" to 25), me))
        assertEquals(HonestMinutes.Split(15, 10), HonestMinutes.session(25, mapOf("w1" to 15), me))
        assertEquals(HonestMinutes.Split(10, 15), HonestMinutes.session(25, mapOf("w1" to mapOf("lockedMinutes" to 20), "w2" to 10L), me))
        // A laptop locked longer than the phone's session never makes more than the phone counted.
        assertEquals(HonestMinutes.Split(25, 0), HonestMinutes.session(25, mapOf("w1" to 40), me))
        assertEquals(HonestMinutes.Split(0, 25), HonestMinutes.session(25, mapOf("w1" to 0), me))
    }

    @Test fun `a week adds the sessions up`() {
        val week = HonestMinutes.week(
            listOf(25L to "s1", 50L to "s2", 15L to null),
            mapOf("s1" to mapOf("w1" to 25), "s2" to mapOf("w1" to 30)),
            me,
        )
        assertEquals(HonestMinutes.Split(55, 35), week)
    }
}
