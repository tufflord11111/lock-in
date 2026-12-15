package com.lockin.android

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager

/** Exit records exist from Android 11 (API 30). Older phones (minSdk 26) must skip them without crashing. */
@RunWith(RobolectricTestRunner::class)
class SessionExitRecordsTest {
    private val context: android.content.Context get() = RuntimeEnvironment.getApplication()

    @Config(sdk = [26])
    @Test fun `Android 8 has no exit records and doesn't crash`() {
        assertEquals(emptyList<ExitRecord>(), Session.exitRecords(context))
    }

    @Config(sdk = [30])
    @Test fun `Android 11 still reads exit records, user stops included`() {
        val am = context.getSystemService(ActivityManager::class.java)
        shadowOf(am).addApplicationExitInfo(
            ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder()
                .setPid(4242)
                .setTimestamp(1_000L)
                .setReason(ApplicationExitInfo.REASON_USER_REQUESTED)
                .setDescription("stop app")
                .build(),
        )
        val records = Session.exitRecords(context)
        assertEquals(1, records.size)
        val r = records.single()
        assertEquals(exitId(4242, 1_000L), r.id)
        assertTrue(r.userStop)
        assertTrue(r.detail, r.detail.startsWith("${ApplicationExitInfo.REASON_USER_REQUESTED} at 1000 sub="))
        assertTrue(r.detail, r.detail.endsWith(": stop app"))
    }
}
