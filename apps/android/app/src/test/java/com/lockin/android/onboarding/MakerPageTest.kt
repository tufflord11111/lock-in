package com.lockin.android.onboarding

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.datastore.preferences.core.edit
import com.lockin.android.Keys
import com.lockin.android.billing.Billing
import com.lockin.android.data.AppKeys
import com.lockin.android.data.OnboardingKeys
import com.lockin.android.domain.HomeCopy06
import com.lockin.android.domain.PhoneMaker
import com.lockin.android.domain.PhoneMakerCopy06
import com.lockin.android.domain.SessionEntry
import com.lockin.android.store
import com.lockin.android.ui.AppNav
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

/** The phone-maker page: once after the first session on four families, again only when the phone closed Lock-In. */
class MakerPageRuleTest {
    private fun e(at: Long, reason: String = "complete", userStop: Boolean = false) = SessionEntry("s$at", at, at - 1, 25, 25, reason, userStop = userStop)

    @Test fun `once, after the first session, on Huawei, Xiaomi, Oppo and Vivo only`() {
        for (m in PhoneMaker.entries) {
            assertFalse("$m before any session", PhoneMaker.pageDue(m, emptyList(), null))
            assertEquals("$m", m != PhoneMaker.Samsung, PhoneMaker.pageDue(m, listOf(e(100)), null))
            assertFalse("$m shown already", PhoneMaker.pageDue(m, listOf(e(100)), 150))
        }
        assertFalse("a Pixel", PhoneMaker.pageDue(null, listOf(e(100, "killed")), null))
        assertFalse("updated from an older version, with sessions", PhoneMaker.pageDue(PhoneMaker.Huawei, listOf(e(100), e(200)), null))
    }

    @Test fun `again only when the phone closed Lock-In since`() {
        val h = PhoneMaker.Huawei
        assertTrue(PhoneMaker.pageDue(h, listOf(e(100), e(200, "killed")), 150))
        assertTrue(PhoneMaker.pageDue(h, listOf(e(100), e(200, "restricted")), 150))
        assertFalse("shown after it", PhoneMaker.pageDue(h, listOf(e(100), e(200, "killed")), 250))
        assertFalse("the user stopped it", PhoneMaker.pageDue(h, listOf(e(100), e(200, "killed", userStop = true)), 150))
        assertFalse("a break", PhoneMaker.pageDue(h, listOf(e(100), e(200, "bailed-out")), 150))
        assertFalse("fine since", PhoneMaker.pageDue(h, listOf(e(200, "killed"), e(300)), 150))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
class MakerPageUiTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val context get() = RuntimeEnvironment.getApplication()

    private fun waitFor(t: String) = compose.waitUntil("waiting for \"$t\"", 15_000) { compose.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `Locked in, then the Huawei page once, then Home`() {
        com.google.firebase.FirebaseApp.initializeApp(context)
        Billing.resetForTest(enabled = false)
        ShadowBuild.setManufacturer("HUAWEI"); ShadowBuild.setBrand("HUAWEI")
        val now = System.currentTimeMillis()
        runBlocking {
            context.store.edit {
                it.clear()
                it[OnboardingKeys.DONE] = true
                it[AppKeys.SHOW_PARROT] = false
                it[Keys.BLOCKLIST] = setOf("com.example.video")
                it[Keys.LOG] = setOf(SessionEntry("s1", now, now - 25 * 60_000, 25 * 60_000, 25 * 60_000, "complete").encode())
                it[Keys.DONE_PENDING] = "s1"
            }
        }
        compose.setContent { AppNav(request = null, onRequestHandled = {}) }
        waitFor(com.lockin.android.domain.FinishCopy06.DONE)
        assertEquals("not over the finish screen", 0, compose.onAllNodesWithText(PhoneMakerCopy06.title("Huawei")).fetchSemanticsNodes().size)
        compose.onAllNodesWithText(com.lockin.android.domain.FinishCopy06.DONE).onLast().performClick()
        waitFor(PhoneMakerCopy06.title("Huawei"))
        compose.onAllNodesWithText(PhoneMakerCopy06.DONE).onLast().performClick()
        waitFor(HomeCopy06.HOLD_LOCK_IN)
        assertNotNull(runBlocking { context.store.data.first()[AppKeys.MAKER_PAGE_SHOWN] })
    }
}
