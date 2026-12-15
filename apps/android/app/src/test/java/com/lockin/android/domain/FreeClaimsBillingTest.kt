package com.lockin.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** With BILLING_ENABLED on, no screen says Lock-In is free or that an account is optional. */
class FreeClaimsBillingTest {
    private val claims = listOf("everything works without one", "stays free", "Free, forever", "optional")

    @Test fun `billing on - none of the free claims`() {
        for (line in listOf(AccountText.createLine(true))) {
            for (c in claims) assertFalse("\"$line\" says \"$c\"", line.contains(c, ignoreCase = true))
        }
    }

    @Test fun `billing off - the words as they were`() {
        assertEquals("Optional: everything works without one. We'll email a link to confirm the address.", AccountText.createLine(false))
    }
}
