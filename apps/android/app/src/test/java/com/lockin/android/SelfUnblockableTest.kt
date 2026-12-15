package com.lockin.android

import com.lockin.android.domain.Unblockable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Lock-In must never block or cover itself, whatever its Play package is called. */
@RunWith(RobolectricTestRunner::class)
class SelfUnblockableTest {
    private val context: android.content.Context get() = RuntimeEnvironment.getApplication()

    @Test fun `the running package is this build's package`() {
        // Release is com.lockin.android (the Play package); debug adds ".debug" so it installs beside it.
        assertEquals(BuildConfig.APPLICATION_ID, context.packageName)
        val expected = if (BuildConfig.DEBUG) "com.lockin.android.debug" else "com.lockin.android"
        assertEquals(expected, BuildConfig.APPLICATION_ID)
    }

    @Test fun `the never-block set holds the running package`() {
        assertFalse(Unblockable.isBlockable(context.packageName, SystemApps.refresh(context)))
        assertFalse(Unblockable.isBlockable(context.packageName, Unblockable.all(emptyList())))
    }

    @Test fun `the old package name is not what keeps Lock-In safe`() {
        assertFalse("com.lockinme.android" in Unblockable.FIXED)
    }
}
