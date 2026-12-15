package com.lockin.android.domain

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.lockin.android.Keys
import com.lockin.android.data.GuardKeys
import com.lockin.android.ui.GuardUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * Upgrading 0.3 → 0.4 (Plan tab). 0.4 removes the per-group "block in sessions" switch and the 45/90/120 limit chips.
 * Neither had stored state of its own: the switch wrote its apps straight into the session blocklist, and a limit
 * stores its minutes, not a chip. So 0.4 needs no rewrite of the store: these tests read a 0.3-shaped store through the
 * 0.4 code and check every rule is still there, unchanged.
 */
class PlanMigrationTest {

    private val zone = ZoneId.of("Asia/Singapore")
    private val today = LocalDate.parse("2026-12-07")
    private val wall = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private val yt = "com.google.android.youtube"
    private val ig = "com.instagram.android"
    private val tt = "com.zhiliaoapp.musically"
    private val chrome = "com.android.chrome"
    private val facts = listOf(AppFacts(yt, 2, false), AppFacts(ig, 4, false), AppFacts(tt, 4, false), AppFacts(chrome, -1, false))
    private val labels = mapOf(yt to "YouTube", ig to "Instagram", tt to "TikTok", chrome to "Chrome")

    /** What 0.3 left behind after: social group switched to "block in sessions", YouTube blocked by hand, limits, a pause. */
    private fun store03() = mutablePreferencesOf().apply {
        // The 0.3 switch called GuardStore.setBlocked(social members, true): Instagram and TikTok went into the blocklist.
        this[Keys.BLOCKLIST] = setOf(yt, ig, tt)
        this[GuardKeys.GROUPS] = Groups.encode(GroupBook(mapOf("social" to setOf(ig, tt))))
        val book = LimitBook(
            today.toString(),
            today = mapOf(Groups.target(GroupKind.Social) to LimitRule(45, setOf(ig, tt)), yt to LimitRule(90, setOf(yt)), chrome to LimitRule(30, setOf(chrome))),
            // Chrome raised 30 → 120 today: 120 starts tomorrow.
            tomorrow = mapOf(Groups.target(GroupKind.Social) to LimitRule(45, setOf(ig, tt)), yt to LimitRule(90, setOf(yt)), chrome to LimitRule(120, setOf(chrome))),
        )
        this[GuardKeys.BOOK] = Limits.encode(book)
        this[GuardKeys.PAUSE] = PauseRules.encode(PauseSettings(mapOf(yt to 6), cooldownMin = 10))
    }

    private fun ui(p: androidx.datastore.preferences.core.Preferences) =
        GuardUi(p, wall, zone, false, labels, facts, emptySet(), chrome, emptyMap())

    @Test fun `apps the old group switch blocked stay blocked in sessions`() {
        val p = store03()
        // Sessions (Session.start, BlockerService) and the Plan card read only this key, as 0.3 did.
        assertEquals(setOf(yt, ig, tt), p[Keys.BLOCKLIST])
        assertEquals("3 apps · YouTube, Instagram +1", PlanText.blocked(listOf("YouTube", "Instagram", "TikTok")))
        // The group's own members are untouched.
        assertEquals(setOf(ig, tt), ui(p).membersOf(Groups.target(GroupKind.Social)))
    }

    @Test fun `limits outside the new chips keep their minutes and show as Custom`() {
        val g = ui(store03())
        val social = g.groupItems().first { it.target == Groups.target(GroupKind.Social) }
        assertEquals(45, social.tomorrow?.minutes)
        assertTrue(LimitChoice.isCustom(social.tomorrow?.minutes))
        assertEquals("Social · 45 min a day · 2 apps", PlanText.groupRow(social.name, social.today, social.tomorrow, 2))
        // No apps in the group yet: the row asks for some instead of "No limit · 0 apps".
        assertEquals("Social · Add apps", PlanText.groupRow(social.name, null, null, 0))
        assertEquals("Social · Add apps", PlanText.groupRow(social.name, social.today, social.tomorrow, 0))
        assertEquals("Social · no limit · 1 app", PlanText.groupRow(social.name, null, null, 1))
        val youtube = g.item(yt)
        assertEquals(90, youtube.tomorrow?.minutes)
        assertEquals(6, youtube.pauseS)
        assertEquals("YouTube · 90 min a day · pause 6 s", PlanText.appRow(youtube.name, youtube.today, youtube.tomorrow, youtube.pauseS))
        assertEquals(10, g.pause.cooldownMin)
        assertFalse(LimitChoice.isCustom(30))
        assertFalse(LimitChoice.isCustom(null))
    }

    @Test fun `a raise made in 0_3 still waits for tomorrow, and says so`() {
        val c = ui(store03()).item(chrome)
        assertEquals(30, c.today?.minutes)
        assertEquals(120, c.tomorrow?.minutes)
        assertTrue(LimitChoice.waitsForTomorrow(c.today, c.tomorrow))
    }

    @Test fun `the tomorrow line shows only for a raise or a removal`() {
        val r30 = LimitRule(30, setOf(yt))
        val r60 = LimitRule(60, setOf(yt))
        assertTrue(LimitChoice.waitsForTomorrow(r30, r60))
        assertTrue(LimitChoice.waitsForTomorrow(r30, null))
        assertFalse(LimitChoice.waitsForTomorrow(r60, r30))
        assertFalse(LimitChoice.waitsForTomorrow(r30, r30))
        assertFalse(LimitChoice.waitsForTomorrow(null, r30))
    }

    @Test fun `custom minutes are whole and in range`() {
        assertEquals(45, LimitChoice.parse(" 45 "))
        assertEquals(720, LimitChoice.parse("720"))
        assertNull(LimitChoice.parse("0"))
        assertNull(LimitChoice.parse("721"))
        assertNull(LimitChoice.parse("abc"))
    }

    @Test fun `picker shows Suggested then All apps, and one list while searching`() {
        val apps = listOf(PickableApp(yt, "YouTube"), PickableApp("com.example.notes", "Notes"), PickableApp(chrome, "Chrome"))
        val suggested = AppSections.suggested(facts, setOf(chrome), emptySet())
        assertTrue(yt in suggested && ig in suggested && chrome in suggested)
        val sections = AppSections.of(apps, suggested, "")
        assertEquals(listOf("Suggested", "All apps"), sections.map { it.title })
        assertEquals(listOf(yt, chrome), sections[0].apps.map { it.packageName })
        assertEquals(3, sections[1].apps.size)
        val search = AppSections.of(apps, suggested, "not")
        assertEquals(1, search.size)
        assertNull(search[0].title)
        assertEquals(listOf("com.example.notes"), search[0].apps.map { it.packageName })
        // Nothing suggested installed: just All apps.
        assertEquals(listOf("All apps"), AppSections.of(apps, emptySet(), "").map { it.title })
    }
}
