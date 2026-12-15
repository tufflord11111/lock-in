package com.lockin.android.cloud

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.lockin.android.main.DeleteAccountScreen
import com.lockin.android.ui.theme.NotebookTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Sign-in safety:
 * (a) Google sign-in for an email that already has a password account never links Google to it without that
 *     account's password (and never makes a second account for the email);
 * (b) deleting an account that signed in with Google confirms with Google, not a password field.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h740dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SignInSafetyTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    /** Firebase with one password account (sam@example.com, uid "pw1"), recording every call. */
    private class Auth : GoogleAuth {
        val providers = mutableSetOf("password")
        var signedIn: String? = null
        var created = 0
        val calls = mutableListOf<String>()

        override suspend fun withGoogle(idToken: String): GoogleUser {
            calls += "google"
            // Firebase's "one account per email": a Google token for this email collides with the password account.
            if ("google.com" !in providers) throw AccountExists("sam@example.com")
            signedIn = "pw1"
            return GoogleUser("pw1", "sam@example.com", false)
        }

        override suspend fun withPassword(email: String, password: String): GoogleUser {
            calls += "password"
            if (email != "sam@example.com" || password != "right") throw IllegalArgumentException("That email and password don't match.")
            signedIn = "pw1"
            return GoogleUser("pw1", email, false)
        }

        override suspend fun linkGoogle(idToken: String) {
            calls += "link:$signedIn"
            check(signedIn == "pw1") { "linking while not signed in to the password account" }
            providers += "google.com"
        }
    }

    private fun linker(a: Auth) = GoogleLinker(a, { a.created++ }) { it.message ?: "x" }

    @Test fun `a - an existing password account is never linked without its password`() = runBlocking {
        val a = Auth()
        val l = linker(a)
        val step = l.start("google-token")
        // Asked for the password; nothing signed in, nothing linked, no second account.
        assertTrue(step is GoogleStep.NeedsPassword)
        assertEquals("sam@example.com", (step as GoogleStep.NeedsPassword).email)
        assertEquals(listOf("google"), a.calls)
        assertEquals(null, a.signedIn)
        assertEquals(0, a.created)
        assertFalse("google.com" in a.providers)

        // No password: the prompt stays, Firebase isn't even asked.
        assertEquals(step, l.withPassword(step, ""))
        assertEquals(listOf("google"), a.calls)

        // A wrong password: refused, and no link.
        val wrong = l.withPassword(step, "guess")
        assertTrue(wrong is GoogleStep.Problem)
        assertFalse(a.calls.any { it.startsWith("link") })
        assertFalse("google.com" in a.providers)

        // Only the right password links, and to that one account.
        assertEquals(GoogleStep.Done(), l.withPassword(step, "right"))
        assertEquals(listOf("google", "password", "password", "link:pw1"), a.calls)
        assertTrue("google.com" in a.providers)
        assertEquals(0, a.created)
    }

    @Test fun `a - the link only ever happens after a password sign-in to that account`() = runBlocking {
        val a = Auth()
        val l = linker(a)
        val step = l.start("t") as GoogleStep.NeedsPassword
        for (p in listOf("", "Right", "right ", "wrong")) l.withPassword(step, p)
        assertFalse(a.calls.any { it.startsWith("link") })
        l.withPassword(step, "right")
        val link = a.calls.indexOfFirst { it.startsWith("link") }
        assertEquals("password", a.calls[link - 1])
    }

    @Test fun `b - the rule - a Google-made account confirms with Google, a password account with its password`() {
        assertEquals(DeleteConfirm.Google, DeleteConfirmRule.of(listOf("google.com")))
        // Firebase drops an unverified password on a Google sign-in: what's left is Google.
        assertEquals(DeleteConfirm.Google, DeleteConfirmRule.of(listOf("firebase", "google.com")))
        assertEquals(DeleteConfirm.Password, DeleteConfirmRule.of(listOf("password")))
        assertEquals(DeleteConfirm.Password, DeleteConfirmRule.of(listOf("password", "google.com")))
        assertEquals(DeleteConfirm.Password, DeleteConfirmRule.of(null))
    }

    @Test fun `b - deleting a Google account confirms with Google, never a password field`() {
        var googleAsked = 0
        compose.setContent {
            NotebookTheme {
                DeleteAccountScreen(
                    "sam@example.com", onDone = {}, onCancel = {},
                    confirm = DeleteConfirm.Google,
                    deleteWithGoogle = { googleAsked++; GoogleToken.Cancelled },
                )
            }
        }
        compose.onNodeWithText("Delete my account").performClick()
        compose.onNodeWithText("Type your password to confirm").assertDoesNotExist()
        compose.onNodeWithText("Delete forever").assertDoesNotExist()
        compose.onNodeWithText("Confirm with Google and delete").performClick()
        compose.waitUntil(5_000) { googleAsked == 1 }
    }

    @Test fun `b - a password account still confirms with its password`() {
        compose.setContent {
            NotebookTheme { DeleteAccountScreen("sam@example.com", onDone = {}, onCancel = {}, confirm = DeleteConfirm.Password) }
        }
        compose.onNodeWithText("Delete my account").performClick()
        compose.onNodeWithText("Type your password to confirm").assertExists()
        compose.onNodeWithText("Confirm with Google and delete").assertDoesNotExist()
    }
}
