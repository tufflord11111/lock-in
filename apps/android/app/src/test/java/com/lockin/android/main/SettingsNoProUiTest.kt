package com.lockin.android.main

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Pro waitlist is gone: billing off, Settings has no Pro row; billing on, a Subscription row. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h2000dp-xxhdpi")
class SettingsNoProUiTest {
    @get:Rule val compose = createComposeRule()

    private fun show(subscription: Boolean) = compose.setContent {
        NotebookTheme {
            SettingsScreen(showParrot = true, onShowParrot = {}, maker = null, onMakerSteps = {}, onPhoneSettings = {},
                onLicences = {}, onPro = {}, accountEmail = null, accountVerified = null, onSignIn = {}, onSignOut = {},
                onDeleteAccount = {}, developer = null, subscription = subscription)
        }
    }

    @Test fun `billing off - no Pro and no Subscription row`() {
        show(subscription = false)
        compose.onNodeWithText("Licences").assertExists()
        assertEquals(0, compose.onAllNodesWithText("Pro", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Subscription").fetchSemanticsNodes().size)
    }

    @Test fun `billing on - a Subscription row`() {
        show(subscription = true)
        compose.onNodeWithText("Subscription").assertExists()
    }
}
