package com.lockin.android.cloud

import com.lockin.android.cloud.UploadBackoff.Failure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadBackoffTest {

    private val startA = 100L
    private val startB = 200L

    @Test fun `a refused record isn't retried on the next nudge`() {
        var refused = emptyMap<String, Long>()
        assertTrue(UploadBackoff.shouldTry("shared|u|android-1", refused, startA))
        refused = UploadBackoff.after("shared|u|android-1", Failure.REFUSED, refused, startA)
        assertFalse(UploadBackoff.shouldTry("shared|u|android-1", refused, startA))
        // Other records are unaffected.
        assertTrue(UploadBackoff.shouldTry("shared|u|android-2", refused, startA))
    }

    @Test fun `a refused record is retried once after a new process start`() {
        var refused = UploadBackoff.after("k", Failure.REFUSED, emptyMap(), startA)
        assertTrue(UploadBackoff.shouldTry("k", refused, startB))
        refused = UploadBackoff.after("k", Failure.REFUSED, refused, startB)
        assertFalse(UploadBackoff.shouldTry("k", refused, startB))
    }

    @Test fun `a network failure is retried as before`() {
        val refused = UploadBackoff.after("k", Failure.NETWORK, emptyMap(), startA)
        assertTrue(UploadBackoff.shouldTry("k", refused, startA))
        assertEquals(emptyMap<String, Long>(), refused)
    }

    @Test fun `permission denied and validation are refusals, disconnects are network`() {
        assertEquals(Failure.REFUSED, UploadBackoff.classify("Firebase Database error: Permission denied"))
        assertEquals(Failure.REFUSED, UploadBackoff.classify("PERMISSION_DENIED: Permission denied"))
        assertEquals(Failure.REFUSED, UploadBackoff.classify("Invalid Firebase Database path: a.b"))
        assertEquals(Failure.NETWORK, UploadBackoff.classify("Firebase Database error: The write was canceled by the user."))
        assertEquals(Failure.NETWORK, UploadBackoff.classify("Firebase Database error: The operation had to be aborted due to a network disconnect."))
        assertEquals(Failure.NETWORK, UploadBackoff.classify("Client is offline"))
        assertEquals(Failure.NETWORK, UploadBackoff.classify(null))
    }
}
