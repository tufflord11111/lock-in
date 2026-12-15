package com.lockin.android

import android.os.SystemClock
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.edit
import com.lockin.android.cloud.SharedSession
import com.lockin.android.data.OnboardingKeys
import com.lockin.android.domain.SessionText
import com.lockin.android.ui.AppNav
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** "Keep going" marks the session, so its finish shows "You came back ✓"; the account putting a fuse out doesn't. */
@RunWith(RobolectricTestRunner::class)
class CameBackTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val min = 60_000L

    @Before fun setUp() {
        com.google.firebase.FirebaseApp.initializeApp(context)
        ShadowSystemClock.advanceBy(Duration.ofMinutes(60))
    }

    private fun arm(edit: (MutablePreferences) -> Unit = {}) = runBlocking {
        val now = SystemClock.elapsedRealtime()
        context.store.edit {
            it.clear()
            it[OnboardingKeys.DONE] = true
            it[Keys.BOOT_COUNT] = Session.bootCount(context)
            it[Keys.DEADLINE] = now + 15 * min
            it[Keys.SEGMENT_START] = now - 10 * min
            it[Keys.HEARTBEAT] = now
            it[Keys.HEARTBEAT_WALL] = System.currentTimeMillis()
            it[Keys.LENGTH_MS] = 25 * min
            it[Keys.BLOCKLIST] = setOf("com.example.video")
            edit(it)
        }
    }

    private fun prefs() = runBlocking { context.store.data.first() }

    @Test fun `keep going marks the session`() {
        arm()
        assertTrue(runBlocking { Session.armFuse(context, FUSE_MS) } is ArmResult.Armed)
        assertNull(prefs()[Keys.CAME_BACK])
        runBlocking { Session.keepGoing(context) }
        assertNull(prefs()[Keys.FUSE_END])
        assertEquals(true, prefs()[Keys.CAME_BACK])
    }

    @Test fun `a fuse the account put out is not a come-back`() {
        arm {
            it[Keys.SHARED_ID] = "pc-s-1"
            it[Keys.FUSE_END] = SystemClock.elapsedRealtime() + 5 * min
            it[Keys.FUSE_MS] = 5 * min
            it[Keys.FUSE_SHARED] = true
        }
        runBlocking { Session.putOutFuse(context, "pc-s-1") }
        assertNull(prefs()[Keys.CAME_BACK])
    }

    @Test fun `the log keeps it`() {
        val e = com.lockin.android.domain.SessionEntry("a", 2_000_000, 500_000, 1_500_000, 1_500_000, "complete", cameBack = true)
        assertEquals(true, com.lockin.android.domain.SessionEntry.decode(e.encode())!!.cameBack)
        assertEquals(false, com.lockin.android.domain.SessionEntry.decode(e.copy(cameBack = false).encode())!!.cameBack)
        assertFalse(e.copy(cameBack = false).encode().contains("came_back"))
    }
}
