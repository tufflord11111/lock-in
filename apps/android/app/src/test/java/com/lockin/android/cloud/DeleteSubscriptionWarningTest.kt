package com.lockin.android.cloud

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.lockin.android.domain.AccountText
import com.lockin.android.main.DeleteAccountScreen
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Delete account says first that deleting doesn't cancel a subscription, with Play's page a tap away. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeleteSubscriptionWarningTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun `billing on - the warning and the Play link come before anything is deleted`() {
        var opened = 0
        compose.setContent {
            NotebookTheme {
                DeleteAccountScreen("a@b.c", onDone = {}, onCancel = {}, confirm = DeleteConfirm.Password, billing = true, onPlaySubscriptions = { opened++ })
            }
        }
        compose.onNodeWithText(AccountText.SUBSCRIPTION_WARNING).assertExists()
        compose.onNodeWithText(AccountText.TAX_RECORDS).assertExists()
        compose.onNodeWithText(AccountText.OPEN_PLAY_SUBSCRIPTIONS).performClick()
        assertEquals(1, opened)
        // Still there on the confirm step.
        compose.onNodeWithText("Delete my account").performClick()
        compose.onNodeWithText(AccountText.SUBSCRIPTION_WARNING).assertExists()
    }

    @Test fun `billing off - no subscription to warn about`() {
        compose.setContent {
            NotebookTheme { DeleteAccountScreen("a@b.c", onDone = {}, onCancel = {}, confirm = DeleteConfirm.Password, billing = false) }
        }
        compose.onNodeWithText(AccountText.SUBSCRIPTION_WARNING).assertDoesNotExist()
        compose.onNodeWithText(AccountText.TAX_RECORDS).assertDoesNotExist()
    }
}
