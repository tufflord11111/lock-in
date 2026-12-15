package com.lockin.android

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.lockin.android.cloud.UPLOADED
import com.lockin.android.data.AppKeys
import com.lockin.android.data.afterAccountDeleted
import com.lockin.android.domain.AccountText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The account check run's fixes: the verification words and when they show, and the question after a delete. */
class AccountChecksTest {

    @Test fun `the words`() {
        assertEquals("Check your email to verify your account. You'll need that to sign in on your laptop.", AccountText.CHECK_EMAIL)
        assertEquals("Resend email", AccountText.RESEND)
        assertEquals("Not verified yet", AccountText.NOT_VERIFIED)
        assertEquals("Also clear the sessions saved on this phone?", AccountText.CLEAR_QUESTION)
        assertEquals("Clear them", AccountText.CLEAR)
        assertEquals("Keep them", AccountText.KEEP)
    }

    @Test fun `not verified shows only while signed in and unverified`() {
        assertTrue(AccountText.showNotVerified(signedIn = true, verified = false))
        // Verified (after the reload on resume): the line goes.
        assertFalse(AccountText.showNotVerified(signedIn = true, verified = true))
        // Not known yet, or signed out: nothing.
        assertFalse(AccountText.showNotVerified(signedIn = true, verified = null))
        assertFalse(AccountText.showNotVerified(signedIn = false, verified = false))
    }

    private fun phone() = mutablePreferencesOf(
        Keys.LOG to setOf("entry-1", "entry-2"),
        Keys.GAPS to setOf("gap-1"),
        Keys.ENDED to setOf("old-ended"),
        Keys.BROKEN to setOf("old-broken"),
        Keys.DONE_PENDING to "entry-2",
        UPLOADED to setOf("uid|entry-1"),
        // Everything below must survive "clear them".
        Keys.BLOCKLIST to setOf("com.google.android.youtube"),
        Keys.BAILOUT_WALL to 1_794_000_000_000L,
        Keys.BAILOUT_DAY to "2026-11-12",
        Keys.DEADLINE to 865_360L,
        AppKeys.SHOW_PARROT to false,
    )

    @Test fun `keep them changes nothing`() {
        val p = phone()
        p.afterAccountDeleted(clearSessions = false)
        assertEquals(phone(), p)
    }

    @Test fun `clear them clears the saved sessions and nothing else`() {
        val p = phone()
        p.afterAccountDeleted(clearSessions = true)
        assertNull(p[Keys.LOG])
        assertNull(p[Keys.GAPS])
        assertNull(p[Keys.ENDED])
        assertNull(p[Keys.BROKEN])
        assertNull(p[Keys.DONE_PENDING])
        assertNull(p[UPLOADED])
        // Settings, the blocklist, a running session and today's bail-out stay (clearing can't hand a bail-out back).
        assertEquals(setOf("com.google.android.youtube"), p[Keys.BLOCKLIST])
        assertEquals(1_794_000_000_000L, p[Keys.BAILOUT_WALL])
        assertEquals("2026-11-12", p[Keys.BAILOUT_DAY])
        assertEquals(865_360L, p[Keys.DEADLINE])
        assertEquals(false, p[AppKeys.SHOW_PARROT])
    }
}
