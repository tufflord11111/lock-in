package com.lockin.android.cloud

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.lockin.android.BuildConfig
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** device_report: on, the phone reports in; off (release, until the live rules allow it), nothing is written. */
@RunWith(RobolectricTestRunner::class)
class DeviceReportTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val t0 = 1_796_864_400_000L
    private val sid = "android-sess-1"

    private class Recorder(var online: Boolean = true, var uid: String? = "user1", var now: Long? = 0L) : DeviceReport.Backend {
        val heartbeats = mutableListOf<Pair<String, Map<String, Any>>>()
        val rows = mutableMapOf<String, Any?>()
        var transactions = 0
        override fun uid() = uid
        override fun online() = online
        override fun serverNow() = now
        override suspend fun deviceId(context: Context) = "android-me"
        override fun heartbeat(path: String, fields: Map<String, Any>, onFailure: (String?) -> Unit) { heartbeats += path to fields }
        override suspend fun transact(path: String, step: (Any?) -> Map<String, Any>): Boolean {
            transactions++
            rows[path] = step(rows[path])
            return true
        }
    }

    private val rec = Recorder(now = t0 + 5 * 60_000)

    private fun with(on: Boolean, block: suspend () -> Unit) {
        DeviceReport.override = on
        DeviceReport.backend = rec
        runBlocking { block() }
    }

    @After fun reset() {
        DeviceReport.override = false
        DeviceReport.backend = DeviceReport.Firebase
    }

    @Test fun `the build sets it - on in debug (these tests run the debug build)`() {
        assertTrue(BuildConfig.DEVICE_REPORT)
        DeviceReport.override = null
        assertTrue(DeviceReport.on)
    }

    @Test fun `release builds it on too, now the live rules allow the writes`() {
        // A unit test only runs the debug build: the release side is read from the build file itself.
        val gradle = generateSequence(java.io.File(".").absoluteFile) { it.parentFile }
            .map { java.io.File(it, "app/build.gradle.kts").takeIf(java.io.File::isFile) ?: java.io.File(it, "build.gradle.kts").takeIf { f -> f.isFile && f.readText().contains("DEVICE_REPORT") } }
            .first { it != null }!!.readText()
        val types = gradle.substringAfter("buildTypes {")
        val debug = types.substringAfter("debug {").substringBefore("release {")
        val release = types.substringAfter("release {").substringBefore("isMinifyEnabled")
        assertTrue(debug, debug.contains("""buildConfigField("boolean", "DEVICE_REPORT", "true")"""))
        assertTrue(release, release.contains("""buildConfigField("boolean", "DEVICE_REPORT", "true")"""))
    }

    @Test fun `on - the heartbeat and the row are written`() = with(on = true) {
        assertTrue(DeviceReport.touchNow(context, "test"))
        assertEquals("users/user1/devices/android-me", rec.heartbeats.single().first)
        assertEquals(setOf("lastSeen", "kind"), rec.heartbeats.single().second.keys)
        assertTrue(DeviceReport.writeRow(context, SessionDevices.Tracked(sid, t0, 3 * 60_000), "test"))
        assertEquals(mapOf("lockedMinutes" to 3L, "from" to t0, "to" to t0 + 5 * 60_000), rec.rows["users/user1/sessionDevices/$sid/android-me"])
        // A second write merges: from kept, minutes only grow.
        rec.now = t0 + 7 * 60_000
        assertTrue(DeviceReport.writeRow(context, SessionDevices.Tracked(sid, t0, 6 * 60_000), "test"))
        assertEquals(mapOf("lockedMinutes" to 6L, "from" to t0, "to" to t0 + 7 * 60_000), rec.rows["users/user1/sessionDevices/$sid/android-me"])
    }

    @Test fun `on - signed out, offline or no server clock - nothing written`() = with(on = true) {
        val t = SessionDevices.Tracked(sid, t0, 60_000)
        rec.online = false
        assertFalse(DeviceReport.touchNow(context, "test"))
        assertFalse(DeviceReport.writeRow(context, t, "test"))
        rec.online = true; rec.uid = null
        assertFalse(DeviceReport.touchNow(context, "test"))
        assertFalse(DeviceReport.writeRow(context, t, "test"))
        rec.uid = "user1"; rec.now = null
        assertFalse(DeviceReport.writeRow(context, t, "test"))
        assertEquals(0, rec.heartbeats.size)
        assertEquals(0, rec.transactions)
    }

    @Test fun `off - nothing at all is written, signed in and online or not`() = with(on = false) {
        assertFalse(DeviceReport.on)
        assertFalse(DeviceReport.touchNow(context, "test"))
        DeviceReport.touch(context, "test")
        assertFalse(DeviceReport.writeRow(context, SessionDevices.Tracked(sid, t0, 3 * 60_000), "test"))
        assertEquals(0, rec.heartbeats.size)
        assertEquals(0, rec.transactions)
    }
}
