package com.lockin.android.main

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.lockin.android.Keys
import com.lockin.android.ROLE_FOLLOWER
import com.lockin.android.cloud.SharedSession
import com.lockin.android.data.liveSession
import com.lockin.android.domain.PickableApp
import com.lockin.android.domain.SessionLength
import com.lockin.android.domain.SessionText
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A session started on the PC and followed on this phone looks and behaves like one started here: the bar over the
 * tabs, the session screen, the shared fuse, and the stricter-only edits. Plus the Focus line when signed in.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RemoteSessionUiTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val min = 60_000L
    private val apps = listOf(PickableApp("a", "YouTube"), PickableApp("b", "Instagram"))

    private fun show(content: @Composable () -> Unit) = compose.setContent { NotebookTheme { content() } }

    @Test fun `the bar over the tabs says where a followed session was started`() {
        val live = followed().liveSession(BOOT, ELAPSED)
        assertNotNull(live)
        val text = SessionText.bar(18 * min + 42_000, apps.map { it.label }, live!!.from)
        show { Column { SessionBar(text) {} } }
        compose.onNodeWithText("Locked in from your PC · 18:42 left · YouTube +1").assertIsDisplayed()
    }

    @Test fun `the session screen of a followed session says it ends here at the same time`() {
        show {
            Session06Screen(
                lengthMs = 40 * min, remainingMs = 18 * min, endsAt = "6:40 pm", bailOutsLeft = 1,
                showParrot = false, refusal = null, onBail = {}, onBack = {},
                note = SessionText.followed("pc"),
                bailWarning = SessionText.BAIL_SHARED_WARNING,
            )
        }
        compose.onNodeWithText("Started on your PC. It ends here at the same time.").assertIsDisplayed()
        // The warning is said in the confirm sheet, before the hold.
        compose.onNodeWithText(SessionText.NEED_A_BREAK).performClick()
        compose.onNodeWithText(SessionText.BAIL_SHARED_WARNING).assertExists()
        compose.onNodeWithText("Hold to take a break").assertExists()
    }

    @Test fun `after the PC's disarm recovery the phone says it stays locked`() {
        show {
            Session06Screen(
                lengthMs = 40 * min, remainingMs = 1 * min, endsAt = "6:40 pm", bailOutsLeft = 1,
                showParrot = false, refusal = null, onBail = {}, onBack = {},
                note = SessionText.stoppedElsewhere("6:40 pm"),
            )
        }
        compose.onNodeWithText("Your PC stopped locking early. This phone stays locked until 6:40 pm.").assertIsDisplayed()
    }

    @Test fun `a fuse on the account has no keep going, on either side`() {
        show {
            FuseScreen(fuseMs = 5 * min, endsInMs = 4 * min, showParrot = false, onKeepGoing = {}, onBack = {}, sharedNote = SessionText.FUSE_SHARED_BY_OTHER)
        }
        compose.onNodeWithText(SessionText.FUSE_SHARED_BY_OTHER).assertExists()
        compose.onNodeWithText(SessionText.KEEP_GOING).assertDoesNotExist()
    }

    @Test fun `a local fuse still offers keep going`() {
        show { FuseScreen(fuseMs = 5 * min, endsInMs = 4 * min, showParrot = false, onKeepGoing = {}, onBack = {}) }
        compose.onNodeWithText(SessionText.KEEP_GOING).assertExists()
    }

    @Test fun `a followed session is a session, so the blocklist only takes additions`() {
        // AppNav's inSession is liveSession != null; a follower's prefs give one.
        val inSession = followed().liveSession(BOOT, ELAPSED) != null
        show { BlocklistScreen(blocked = setOf("a"), inSession = inSession, onToggle = {}, onDone = {}) }
        compose.onNodeWithText("Adding an app blocks it now. Taking one off: available after this session.").assertExists()
    }

    private fun followed() = mutablePreferencesOf().apply {
        this[Keys.BOOT_COUNT] = BOOT
        this[Keys.DEADLINE] = ELAPSED + 18 * min
        this[Keys.LENGTH_MS] = 40 * min
        this[Keys.SHARED_ID] = "pc-s-1"
        this[Keys.SHARED_ROLE] = ROLE_FOLLOWER
        this[Keys.SHARED_V2] = true
        this[Keys.SHARED_FROM] = SharedSession.PC
    }

    private companion object {
        const val BOOT = 3
        const val ELAPSED = 9_000_000L
    }
}
