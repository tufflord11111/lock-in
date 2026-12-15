package com.lockin.android

import com.lockin.android.domain.FinishCopy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.3: the "tried you N times" count and the look-back of the usage query. */
class V03Test {

    @Test fun `the block screen counts once per hidden to shown, on any path`() {
        assertTrue(PollPlan.newlyShown(wasShowing = false, isShowing = true))
        // Refreshing a block screen already up, and an add that failed, don't count.
        assertFalse(PollPlan.newlyShown(wasShowing = true, isShowing = true))
        assertFalse(PollPlan.newlyShown(wasShowing = false, isShowing = false))
    }

    @Test fun `first query looks back the minimum`() {
        assertEquals(100_000L - 2_000, PollPlan.queryFrom(null, 100_000))
    }

    @Test fun `a late tick looks back to the previous query, so an app opened in between isn't missed`() {
        // Previous query 7 s ago (the tick ran 6 s late): look back to it, with half a second of overlap.
        assertEquals(93_000L - 500, PollPlan.queryFrom(93_000, 100_000))
        // On time: still at least 2 s.
        assertEquals(98_000L, PollPlan.queryFrom(99_000, 100_000))
    }

    @Test fun `look-back is capped, and a clock moved back falls back to the minimum`() {
        assertEquals(1_000_000L - PollPlan.MAX_LOOKBACK_MS, PollPlan.queryFrom(0, 1_000_000))
        assertEquals(100_000L - 2_000, PollPlan.queryFrom(500_000, 100_000))
    }
}
