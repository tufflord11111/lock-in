package com.lockin.android

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.os.SystemClock
import androidx.datastore.preferences.core.edit
import com.lockin.android.cloud.SharedSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * Testers get 0.5 as an update, maybe mid-session. The update kills the process; MY_PACKAGE_REPLACED runs
 * [BootReceiver.resumeSession], which must keep the session, local or followed, and start blocking again.
 */
@RunWith(RobolectricTestRunner::class)
class UpdateSurvivalTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before fun clock() {
        ShadowSystemClock.advanceBy(Duration.ofMinutes(30))
    }

    /** A session with 20 min left whose last heartbeat was 5 s before the update killed the process. */
    private fun armed(followed: Boolean) = runBlocking {
        val now = SystemClock.elapsedRealtime()
        context.store.edit {
            it.clear()
            it[Keys.BOOT_COUNT] = Session.bootCount(context)
            it[Keys.DEADLINE] = now + 20 * 60_000L
            it[Keys.SEGMENT_START] = now - 5 * 60_000L
            it[Keys.HEARTBEAT] = now - 5_000L
            it[Keys.HEARTBEAT_WALL] = System.currentTimeMillis() - 5_000L
            it[Keys.LENGTH_MS] = 25 * 60_000L
            it[Keys.BLOCKLIST] = setOf("com.example.video")
            if (followed) {
                it[Keys.SHARED_ID] = "pc-session"
                it[Keys.SHARED_ROLE] = ROLE_FOLLOWER
                it[Keys.SHARED_END] = System.currentTimeMillis() + 20 * 60_000L
                it[Keys.SHARED_FROM] = SharedSession.PC
            }
        }
    }

    private fun exit(reason: Int, description: String) {
        shadowOf(context.getSystemService(ActivityManager::class.java)).addApplicationExitInfo(
            ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder()
                .setPid(4242)
                .setTimestamp(System.currentTimeMillis() - 4_000L)
                .setReason(reason)
                .setDescription(description)
                .build(),
        )
    }

    private fun startedBlocker(): Boolean =
        shadowOf(context).nextStartedService?.component?.className == BlockerService::class.java.name

    private fun prefs() = runBlocking { context.store.data.first() }

    @Config(sdk = [34])
    @Test fun `a local session survives an update on Android 14`() {
        armed(followed = false)
        exit(ApplicationExitInfo.REASON_PACKAGE_UPDATED, "package updated")
        runBlocking { BootReceiver.resumeSession(context, "update") }
        assertNotNull("still armed", prefs()[Keys.DEADLINE])
        assertTrue("Blocking restarted", startedBlocker())
    }

    @Config(sdk = [33])
    @Test fun `a local session survives an update on Android 13, where it reads as a user request`() {
        armed(followed = false)
        exit(ApplicationExitInfo.REASON_USER_REQUESTED, "stop com.lockin.android due to replace pkg")
        runBlocking { BootReceiver.resumeSession(context, "update") }
        assertNotNull("still armed", prefs()[Keys.DEADLINE])
        assertTrue("Blocking restarted", startedBlocker())
    }

    @Config(sdk = [34])
    @Test fun `a followed session survives an update and still follows the PC`() {
        armed(followed = true)
        exit(ApplicationExitInfo.REASON_PACKAGE_UPDATED, "package updated")
        runBlocking { BootReceiver.resumeSession(context, "update") }
        val p = prefs()
        assertNotNull("still armed", p[Keys.DEADLINE])
        assertEquals(ROLE_FOLLOWER, p[Keys.SHARED_ROLE])
        assertEquals("pc-session", p[Keys.SHARED_ID])
        assertEquals(SharedSession.PC, p[Keys.SHARED_FROM])
        assertTrue("Blocking restarted", startedBlocker())
    }

    @Config(sdk = [33])
    @Test fun `a followed session survives an update on Android 13`() {
        armed(followed = true)
        exit(ApplicationExitInfo.REASON_USER_REQUESTED, "stop com.lockin.android due to replace pkg")
        runBlocking { BootReceiver.resumeSession(context, "update") }
        val p = prefs()
        assertNotNull("still armed", p[Keys.DEADLINE])
        assertEquals(ROLE_FOLLOWER, p[Keys.SHARED_ROLE])
        assertTrue("Blocking restarted", startedBlocker())
    }

    @Config(sdk = [33])
    @Test fun `a force stop still breaks the session`() {
        armed(followed = false)
        exit(ApplicationExitInfo.REASON_USER_REQUESTED, "stop com.lockin.android due to from pid 1234")
        runBlocking { BootReceiver.resumeSession(context, "update") }
        assertNull("broken", prefs()[Keys.DEADLINE])
        assertFalse("Blocking not restarted", startedBlocker())
    }

    @Config(sdk = [34])
    @Test fun `an update that took longer than the heartbeat allows still breaks it`() {
        armed(followed = false)
        runBlocking { context.store.edit { it[Keys.HEARTBEAT] = SystemClock.elapsedRealtime() - 3 * 60_000L } }
        exit(ApplicationExitInfo.REASON_PACKAGE_UPDATED, "package updated")
        runBlocking { BootReceiver.resumeSession(context, "update") }
        assertNull("broken", prefs()[Keys.DEADLINE])
    }

    @Test fun `only a user request that isn't an update counts as a user stop`() {
        assertTrue(isUserStop(true, "stop com.lockin.android due to from pid 1234"))
        assertTrue(isUserStop(true, null))
        assertFalse(isUserStop(true, "stop com.lockin.android due to replace pkg"))
        assertFalse(isUserStop(false, "package updated"))
    }
}
