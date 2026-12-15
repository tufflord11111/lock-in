package com.lockin.android.domain

import com.lockin.android.cloud.SharedHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** What the phone writes for docs/sync/SYNC_SPEC.md, sections 1, 4 and 7. */
class SyncModelTest {
    private val phone = "android-5f0c1b9e-8a1d-4f9b-9d3e-2c7a6b5e4d3c"
    private val night = Schedule("first-run-night", setOf(7, 1, 3), 22 * 60 + 30, 7 * 60)

    // ─ Session history ─

    @Test fun `a record says which device and whether it was scheduled, under the session's shared id`() {
        val e = SessionEntry("android-9", 9 * 60_000, 0, 9 * 60_000, 9 * 60_000, "complete", sharedId = "android-s1", kind = "scheduled", schedule = "night")
        val r = SharedHistory.of("u", e, 10 * 60_000, ZoneId.of("UTC"), phone).record
        assertEquals(listOf("android-s1", phone, "scheduled", "night", "android", 9L), listOf("sessionId", "deviceId", "kind", "schedule", "device", "minutes").map { r[it] })
        assertEquals(e, SessionEntry.decode(e.encode()))
    }

    // ─ Schedules ─

    @Test fun `a schedule's row is what the rules take`() {
        val row = ScheduleSync.row(phone, night)
        assertEquals(mapOf("days" to "137", "startMin" to 1350L, "endMin" to 420L, "enabled" to true, "deviceId" to phone), row)
        assertEquals("6b5e4d3c-first-run-night", ScheduleSync.key(phone, night.id))
        assertTrue(ScheduleSync.key(phone, java.util.UUID.randomUUID().toString()).length <= 64)
        val rules = java.io.File("../../../database.rules.json").readText().substringAfter("\"schedules\": {").substringBefore("\"customBlocks\"")
        assertEquals(row.keys + "updatedAt", Regex("\"(\\w+)\": \\{").findAll(rules).map { it.groupValues[1] }.toSet())
    }

    @Test fun `only what differs is written, and another phone's rows are left alone`() {
        val key = ScheduleSync.key(phone, night.id)
        fun server(vararg s: Schedule) = s.associate { ScheduleSync.key(phone, it.id) to ScheduleSync.row(phone, it) + ("updatedAt" to 5L) }
        val other = mapOf("other-x" to ScheduleSync.row("android-other", night))
        assertEquals(mapOf(key to ScheduleSync.row(phone, night) + ("updatedAt" to "now")), ScheduleSync.changes(phone, listOf(night), other, "now"))
        assertEquals(emptyMap<String, Any?>(), ScheduleSync.changes(phone, listOf(night), server(night) + other, "now"))
        assertEquals(false, (ScheduleSync.changes(phone, listOf(night.copy(enabled = false)), server(night), "now")[key] as Map<*, *>)["enabled"])
        assertEquals("deleted here, signed out, or no Pro", mapOf(key to null), ScheduleSync.changes(phone, emptyList(), server(night) + other, "now"))
        assertEquals(emptyMap<String, Any?>(), ScheduleSync.changes(phone, listOf(night.copy(days = emptySet())), null, "now"))
    }

    // ─ Shared settings ─

    private fun config(goal: Any? = null, parrot: Boolean? = null) = buildMap<String, Any> {
        put("userName", "ANA")
        goal?.let { put("weeklyGoal", it) }
        parrot?.let { put("companion", mapOf("enabled" to it, "nudgeAfterMin" to 60L, "v" to 1L)) }
    }
    private fun s(goal: Int?, parrot: Boolean = true) = SharedSettings(goal, parrot)

    @Test fun `first time on an account - its values win, and where it has none this phone's are written`() {
        assertEquals(SharedSettings.Step(emptyMap(), s(5, false)), SharedSettings.step(null, s(3), config(5L, false)))
        assertEquals(SharedSettings.Step(mapOf("weeklyGoal" to 3), s(3)), SharedSettings.step(null, s(3), config()))
        assertEquals(SharedSettings.Step(mapOf("companion/enabled" to false, "companion/v" to 1L), s(null, false)), SharedSettings.step(null, s(null, false), config()))
        assertEquals("nothing set anywhere writes nothing", SharedSettings.Step(emptyMap(), s(null)), SharedSettings.step(null, s(null), config()))
    }

    @Test fun `after that the side that changed wins, and agreeing writes nothing`() {
        assertEquals(SharedSettings.Step(mapOf("weeklyGoal" to 7), s(7)), SharedSettings.step(s(3), s(7), config(3L)))
        assertEquals(SharedSettings.Step(emptyMap(), s(5)), SharedSettings.step(s(3), s(3), config(5L)))
        assertEquals(SharedSettings.Step(emptyMap(), s(3, false)), SharedSettings.step(s(3), s(3), config(3L, false)))
        assertEquals("one each way", SharedSettings.Step(mapOf("weeklyGoal" to 7), s(7, false)), SharedSettings.step(s(3), s(7), config(3L, false)))
        assertEquals(SharedSettings.Step(emptyMap(), s(3)), SharedSettings.step(s(3), s(3), config(3L, true)))
        assertEquals("taken off there", SharedSettings.Step(emptyMap(), s(null)), SharedSettings.step(s(3), s(3), config()))
    }

    @Test fun `what was agreed belongs to one account`() {
        assertEquals(s(5, false), SharedSettings.decode(s(5, false).encode("u"), "u"))
        assertEquals(s(null), SharedSettings.decode(s(null).encode("u"), "u"))
        assertNull(SharedSettings.decode(s(5).encode("u"), "v"))
        assertNull(SharedSettings.decode(null, "u"))
    }
}
