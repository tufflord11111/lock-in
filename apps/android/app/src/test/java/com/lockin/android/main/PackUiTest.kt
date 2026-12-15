package com.lockin.android.main

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.lockin.android.cloud.Added
import com.lockin.android.cloud.PackView
import com.lockin.android.domain.Pack
import com.lockin.android.domain.PackCopy
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1400dp")
class PackUiTest {
    @get:Rule val compose = createComposeRule()
    private val now = 1_800_000_000_000L
    private val did = mutableListOf<String>()
    private val friends = listOf(
        Pack.Friend("ana", "ANA", since = now - 18 * 60_000, minutes = 90),
        Pack.Friend("bo", "BO", minutes = 300),
        Pack.Friend("cy", "CY", waiting = true),
    )

    private fun show(pack: PackView?, online: Boolean = true) = compose.setContent {
        NotebookTheme {
            PackScreen(
                pack, now, online, showParrot = false,
                PackActions(
                    { did += "sign in" }, { did += "invite" }, { did += "add" },
                    accept = { did += "accept $it"; null }, decline = { did += "decline $it"; null },
                    remove = { did += "remove $it"; null }, share = { did += "share $it"; null },
                ),
            )
        }
    }
    private fun count(t: String) = compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().size

    @Test fun `signed out - sign in to use the Pack`() {
        show(null)
        compose.onNodeWithText(PackCopy.SIGN_IN_TITLE).assertIsDisplayed()
        compose.onNodeWithText(PackCopy.SIGN_IN).performClick()
        assertEquals(listOf("sign in"), did)
        assertEquals(0, count(PackCopy.INVITE))
    }

    @Test fun `locked in now, with minutes so far, and the week ranked with you in it`() {
        show(PackView(friends, myMinutes = 120, sharing = true, loaded = true))
        compose.onNodeWithText("18 min so far").assertIsDisplayed()
        val board = compose.onAllNodesWithText(".\u00A0", substring = true).fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text?.replace('\u00A0', ' ') }.filter { it[0].isDigit() }
        assertEquals(listOf("1. BO", "2. You", "3. ANA"), board)
        compose.onNodeWithText(PackCopy.SHARE).assertIsOn()
        compose.onNodeWithText(PackCopy.WAITING).assertIsDisplayed()
    }

    @Test fun `sharing is off until it's turned on - no board before`() {
        show(PackView(friends, myMinutes = 120, loaded = true))
        assertEquals("no one's minutes", 0, count("5 h"))
        compose.onNodeWithText(PackCopy.SHARE_OFF).assertIsDisplayed()
        compose.onNodeWithText(PackCopy.SHARE_NOTE).assertIsDisplayed()
        compose.onNodeWithText(PackCopy.SHARE).assertIsOff().performClick()
        compose.runOnIdle { assertEquals(listOf("share true"), did) }
    }

    @Test fun `offline, nobody is called locked in`() {
        show(PackView(friends, loaded = true), online = false)
        compose.onNodeWithText(PackCopy.OFFLINE).assertIsDisplayed()
        assertEquals(0, count("so far"))
        assertEquals(0, count(PackCopy.LOCKED_IN + "\n"))
        assertEquals(0, count(PackCopy.NOT_LOCKED))
    }

    @Test fun `a request - accept or decline`() {
        show(PackView(requests = listOf(Pack.Request("di", "DI")), loaded = true))
        compose.onNodeWithContentDescription("Accept DI").performClick()
        compose.onNodeWithContentDescription("Decline DI").performClick()
        compose.runOnIdle { assertEquals(listOf("accept di", "decline di"), did) }
    }

    @Test fun `no friends yet - invite or add`() {
        show(PackView(loaded = true))
        compose.onNodeWithText(PackCopy.FRIENDS_NONE).assertIsDisplayed()
        compose.onNodeWithText(PackCopy.INVITE).performClick()
        compose.onNodeWithText(PackCopy.ADD).performClick()
        assertEquals(listOf("invite", "add"), did)
    }

    @Test fun `first run's step - invite, add or skip`() {
        compose.setContent { NotebookTheme { com.lockin.android.onboarding.PackStepScreen(false, 17, { did += "invite" }, { did += "add" }, { did += "next" }) } }
        compose.onNodeWithText(PackCopy.STEP_TITLE).assertIsDisplayed()
        for (t in listOf(PackCopy.INVITE, PackCopy.ADD, PackCopy.SKIP)) compose.onNodeWithText(t).performClick()
        assertEquals(listOf("invite", "add", "next"), did)
    }

    @Test fun `remove asks first`() {
        show(PackView(friends, loaded = true))
        compose.onNodeWithContentDescription("Remove BO").performScrollTo().performClick()
        compose.onNodeWithText(PackCopy.removeTitle("BO")).assertIsDisplayed()
        assertTrue(did.isEmpty())
        compose.onAllNodesWithText(PackCopy.REMOVE).onLast().performClick()
        compose.runOnIdle { assertEquals(listOf("remove bo"), did) }
    }

    @Test fun `add by username - a page with Add under the field - what went wrong, then who was added`() {
        var done = 0
        compose.setContent { NotebookTheme { AddFriendScreen({ if (it == "nobody") Added.Problem(PackCopy.NOT_FOUND) else Added.Ok("ANA", false) }) { done++ } } }
        compose.onNodeWithText(PackCopy.ADD_BUTTON).assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextReplacement("nobody")
        compose.onNodeWithText(PackCopy.ADD_BUTTON).performClick()
        compose.onNodeWithText(PackCopy.NOT_FOUND).assertIsDisplayed()
        assertEquals(0, count(PackCopy.DONE))
        compose.onNode(hasSetTextAction()).performTextReplacement("ana")
        compose.onNodeWithText(PackCopy.ADD_BUTTON).performClick()
        compose.onNodeWithText(PackCopy.added("ANA")).assertIsDisplayed()
        compose.onNodeWithText(PackCopy.DONE).performClick()
        assertEquals(1, done)
    }

    @Test fun `an unconfirmed email is told so, with the link to send it again`() {
        compose.setContent { NotebookTheme { AddFriendScreen({ Added.Problem(PackCopy.UNVERIFIED) }) {} } }
        compose.onNode(hasSetTextAction()).performTextReplacement("ana")
        compose.onNodeWithText(PackCopy.ADD_BUTTON).performClick()
        compose.onNodeWithText(com.lockin.android.domain.AccountText.RESEND).assertIsDisplayed()
    }
}
