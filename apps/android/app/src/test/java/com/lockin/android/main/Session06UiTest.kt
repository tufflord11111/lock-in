package com.lockin.android.main

import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onNodeWithTag
import androidx.datastore.preferences.core.edit
import com.lockin.android.Keys
import com.lockin.android.Session
import com.lockin.android.data.AppKeys
import com.lockin.android.data.OnboardingKeys
import com.lockin.android.domain.SessionText
import com.lockin.android.parrot.Act
import com.lockin.android.parrot.LWHITE_TAG
import com.lockin.android.parrot.LWhite
import com.lockin.android.store
import com.lockin.android.ui.AppNav
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 0.6 session screen through the real AppNav, and L.White's drag remembered per screen. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
class Session06UiTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val context get() = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        com.lockin.android.billing.Billing.resetForTest(enabled = false)
        com.google.firebase.FirebaseApp.initializeApp(context)
    }

    private fun running(deviceStatus: Boolean) = runBlocking {
        context.store.edit {
            it.clear()
            it[OnboardingKeys.DONE] = true
            it[AppKeys.SHOW_PARROT] = false
            it[AppKeys.DEVICE_STATUS] = deviceStatus
            it[Keys.BOOT_COUNT] = Session.bootCount(context)
            it[Keys.DEADLINE] = SystemClock.elapsedRealtime() + 20 * 60_000L
            it[Keys.LENGTH_MS] = 25 * 60_000L
            it[Keys.BLOCKLIST] = setOf("com.example.video")
        }
    }

    private fun waitFor(text: String) = compose.waitUntil(5_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun `flag on - the ring says until when, the break is one quiet link, the devices show locked`() {
        running(deviceStatus = true)
        compose.setContent { AppNav(request = null, onRequestHandled = {}) }
        waitFor("Until ")
        compose.onNodeWithText(SessionText.NEED_A_BREAK).assertIsDisplayed()
        compose.onNodeWithText("Phone · locked").assertIsDisplayed()
        // An offline or unknown laptop is never called locked.
        compose.onNodeWithText("Laptop · not connected").assertIsDisplayed()
        // No app chips and no "ends at": the 0.6 screen is shorter.
        assertEquals(0, compose.onAllNodesWithText("ends at", substring = true).fetchSemanticsNodes().size)
    }

}

/** L.White's drag, with real graphics (the sprite sheet decodes only under native graphics). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class LWhiteDragUiTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val context get() = RuntimeEnvironment.getApplication()

    /** Where the drawn bird is, from the pixels (a graphicsLayer move doesn't show in semantics bounds). */
    private fun ink(): androidx.compose.ui.geometry.Rect {
        compose.waitForIdle()
        val v = compose.activity.window.decorView
        val img = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(img))
        var l = img.width; var t = img.height; var r = -1; var bt = -1
        for (y in 0 until img.height) for (x in 0 until img.width) {
            val px = img.getPixel(x, y)
            if (((px shr 16) and 255) + ((px shr 8) and 255) + (px and 255) < 690) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > bt) bt = y }
        }
        return androidx.compose.ui.geometry.Rect(l.toFloat(), t.toFloat(), r.toFloat(), bt.toFloat())
    }

    /** The same, once he is there: his first frame decodes on its own thread. */
    private fun inkAtHome(): androidx.compose.ui.geometry.Rect {
        compose.waitUntil(10_000) { ink().right >= 0f }
        return ink()
    }

    @Test fun `let go anywhere, L_White flies back to his branch and lands`() {
        compose.setContent { LWhite(Act("idle"), screen = "home") }
        compose.waitForIdle()
        val node = compose.onNodeWithTag(LWHITE_TAG, useUnmergedTree = true)
        val home = inkAtHome()
        compose.mainClock.autoAdvance = false
        node.performTouchInput { down(center); repeat(10) { moveBy(Offset(15f, 30f)); advanceEventTime(30) } }
        compose.mainClock.advanceTimeBy(100)
        // Mid-drag: the bird has moved with the finger, the branch has not.
        org.junit.Assert.assertNotEquals(home, ink())
        node.performTouchInput { up() }
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertEquals(home, ink())
    }

    @Test fun `a drag far up and left stops at the area's edge, never under the status bar or off screen`() {
        val area = androidx.compose.runtime.mutableStateOf<androidx.compose.ui.geometry.Rect?>(androidx.compose.ui.geometry.Rect(0f, 200f, 720f, 1200f))
        compose.setContent {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(top = 300.dp, start = 100.dp)) {
                androidx.compose.runtime.CompositionLocalProvider(com.lockin.android.parrot.LocalParrotArea provides area) {
                    LWhite(Act("idle"), screen = "home")
                }
            }
        }
        compose.waitForIdle()
        val node = compose.onNodeWithTag(LWHITE_TAG, useUnmergedTree = true)
        val home = inkAtHome()
        compose.mainClock.autoAdvance = false
        node.performTouchInput { down(center); repeat(20) { moveBy(Offset(-200f, -200f)); advanceEventTime(20) } }
        compose.mainClock.advanceTimeBy(100)
        val b = ink()
        org.junit.Assert.assertTrue("moved up ${b.top} vs ${home.top}", b.top < home.top - 50f)
        org.junit.Assert.assertTrue("top ${b.top}", b.top >= 200f)
        org.junit.Assert.assertTrue("left ${b.left}", b.left >= 0f)
        node.performTouchInput { up() }
        compose.mainClock.autoAdvance = true
    }

    @Test fun `press, hold and rub - he hops up under the finger, and settles a second after it lets go`() {
        compose.setContent { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(top = 200.dp)) { LWhite(Act("idle"), screen = "home") } }
        compose.waitForIdle()
        val node = compose.onNodeWithTag(LWHITE_TAG, useUnmergedTree = true)
        val home = inkAtHome()
        compose.mainClock.autoAdvance = false
        node.performTouchInput { down(Offset(width * 0.4f, height * 0.12f)) }
        compose.mainClock.advanceTimeBy(700)
        node.performTouchInput { repeat(6) { moveBy(Offset(if (it % 2 == 0) 6f else -6f, 0f)); advanceEventTime(100) } }
        compose.mainClock.advanceTimeBy(400)
        val held = ink()
        org.junit.Assert.assertTrue("lifted ${held.top} vs ${home.top}", held.top < home.top - 10f)
        node.performTouchInput { up() }
        compose.mainClock.advanceTimeBy(2_500)
        compose.waitForIdle()
        assertEquals(home, ink())
    }
}
