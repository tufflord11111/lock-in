package com.lockin.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReflectionMathTest {

    @Test fun `the four answers are stored as 0_5, 1_5, 3 and 5 hours`() {
        assertEquals(listOf(0.5, 1.5, 3.0, 5.0), BaselineOption.entries.map { it.hours })
        assertEquals(BaselineOption.TwoToFour, BaselineOption.forHours(3.0))
        assertNull(BaselineOption.forHours(2.0))
    }

    @Test fun `the why chips are the six from the brief`() {
        assertEquals(
            listOf("study", "build my thing", "sleep", "train", "people I love", "something else"),
            Why.entries.map { it.label },
        )
    }
}

class DealStateTest {

    @Test fun `the rules are held for a second and a half`() {
        assertEquals(1_500L, DealCopy.HOLD_MS)
    }

    @Test fun `goals round-trip through their stored session count`() {
        for (g in WeeklyGoal.entries) assertEquals(g, WeeklyGoal.forSessions(g.sessions))
        assertNull(WeeklyGoal.forSessions(4))
        assertNull(WeeklyGoal.forSessions(null))
    }

    @Test fun `the picker button counts apps`() {
        assertEquals("Block 1 app", PickerCopy.button(1))
        assertEquals("Block 4 apps", PickerCopy.button(4))
    }
}

class PickerOrderTest {

    private fun app(pkg: String, label: String) = PickableApp(pkg, label)

    @Test fun `common picks come first in their own order, the rest by name ignoring case`() {
        val sorted = AppOrder.sort(
            listOf(
                app("com.google.android.calendar", "Calendar"),
                app("com.android.chrome", "Chrome"),
                app("com.example.zebra", "zebra"),
                app("com.instagram.android", "Instagram"),
                app("com.google.android.youtube", "YouTube"),
                app("com.example.alpha", "Alpha"),
                app("com.zhiliaoapp.musically", "TikTok"),
            ),
        )
        assertEquals(listOf("TikTok", "YouTube", "Instagram", "Chrome", "Alpha", "Calendar", "zebra"), sorted.map { it.label })
    }

    @Test fun `any Shopee country package counts as common`() {
        assertTrue(AppOrder.isCommon("com.shopee.vn"))
        assertTrue(AppOrder.isCommon("com.shopee.sg"))
        assertFalse(AppOrder.isCommon("com.shopeefake"))
    }

    @Test fun `common apps that are not installed simply do not appear`() {
        val sorted = AppOrder.sort(listOf(app("com.example.a", "A"), app("com.zing.zalo", "Zalo")))
        assertEquals(listOf("Zalo", "A"), sorted.map { it.label })
    }

    @Test fun `search matches the name anywhere, ignoring case, and blank keeps all`() {
        val apps = listOf(app("a", "YouTube"), app("b", "Chrome"), app("c", "YouTube Music"))
        assertEquals(listOf("YouTube", "YouTube Music"), AppOrder.filter(apps, " tube ").map { it.label })
        assertEquals(apps, AppOrder.filter(apps, "  "))
        assertEquals(emptyList<PickableApp>(), AppOrder.filter(apps, "tiktok"))
    }
}
