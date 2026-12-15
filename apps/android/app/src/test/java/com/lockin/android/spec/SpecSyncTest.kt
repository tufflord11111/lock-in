package com.lockin.android.spec

import com.lockin.android.parrot.Choreo
import com.lockin.android.parrot.ParrotMoment
import com.lockin.android.ui.theme.Ink
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.lang.reflect.Modifier

/**
 * docs/spec is the platform-neutral source of truth an iOS app is built from. This keeps it honest:
 * - SCREENS.md holds, verbatim, every string constant (and list of strings) of the copy objects the screens use, and
 *   the sample output of the main templates. Change a string in Kotlin without the spec and this fails.
 * - RULES.md: every `Test.kt › name` it cites names a test that exists, and every Kotlin file it cites exists.
 * - PARROT.md: its frame table matches assets/parrot/parrot@2x.json, and its moment table matches Choreo.
 * - DESIGN.md: holds every Ink colour as #RRGGBB (or #AARRGGBB when not opaque).
 * - BILLING.md: holds the Play product, base plan and offer ids.
 * Robolectric only for org.json; nothing here touches Android otherwise.
 */
@RunWith(RobolectricTestRunner::class)
class SpecSyncTest {

    private val moduleDir = File(".").absoluteFile
    private val repo: File = generateSequence(moduleDir) { it.parentFile }.first { File(it, "docs/spec").isDirectory }
    private val spec = File(repo, "docs/spec")
    private fun doc(name: String) = File(spec, name).readText(Charsets.UTF_8).replace("\r\n", "\n")
    private val src = File(repo, "apps/android/app/src")

    /** The copy objects the screens in SCREENS.md draw their words from. */
    private val copyObjects: List<Class<*>> = listOf(
        com.lockin.android.domain.SessionText::class.java,
        com.lockin.android.domain.TodayCopy::class.java,
        com.lockin.android.domain.PackCopy::class.java,
        com.lockin.android.domain.Onboarding06Copy::class.java,
        com.lockin.android.billing.OfferCopy::class.java,
        com.lockin.android.domain.FreeCopy::class.java,
        com.lockin.android.domain.FinishCopy06::class.java,
        com.lockin.android.domain.ProgressCopy06::class.java,
        com.lockin.android.billing.PaywallCopy::class.java,
        com.lockin.android.billing.PaywallMore::class.java,
        com.lockin.android.billing.SubscriptionCopy::class.java,
        com.lockin.android.billing.NotebookSafeCopy::class.java,
        com.lockin.android.billing.TrialStartedCopy::class.java,
        com.lockin.android.billing.TrialReminder::class.java,
        com.lockin.android.billing.PurchaseCopy::class.java,
        com.lockin.android.cloud.GoogleCopy::class.java,
        com.lockin.android.domain.UsernameCopy::class.java,
        com.lockin.android.domain.AccountText::class.java,
        com.lockin.android.domain.FinishCopy::class.java,
        com.lockin.android.domain.FinishA::class.java,
        com.lockin.android.domain.DealCopy::class.java,
        com.lockin.android.domain.PickerCopy::class.java,
        com.lockin.android.domain.DoneCopy::class.java,
        com.lockin.android.domain.WhyCopy::class.java,
        com.lockin.android.domain.LimitText::class.java,
        com.lockin.android.domain.LimitChoice::class.java,
        com.lockin.android.domain.PlanText::class.java,
        com.lockin.android.domain.GuardPlan::class.java,
        com.lockin.android.domain.SessionEdits::class.java,
        com.lockin.android.domain.WeekGoal::class.java,
        com.lockin.android.domain.OnboardingV2Copy::class.java,
        // 0.6 redesign.
        com.lockin.android.domain.ParrotName::class.java,
        com.lockin.android.domain.HomeCopy06::class.java,
        com.lockin.android.domain.YouCopy::class.java,
        com.lockin.android.domain.ParrotLines::class.java,
        com.lockin.android.domain.PhoneMakerCopy06::class.java,
    )

    /**
     * Words written straight into the screen code: a string literal (no template, no escape) passed first to Text,
     * a button, a link, a label or a choice row, or given as `title =` / `text =`. The home-screen widget's day
     * letters are left out.
     */
    private fun literals(): List<Pair<String, String>> {
        val call = Regex("""(?:Text|PrimaryButton|SecondaryButton|TextLink|Label|ChoiceRow)\(\s*"([^"\\$]{3,})"|(?:title|text)\s*=\s*"([^"\\$]{3,})"""")
        return File(src, "main/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" && "theme" !in it.invariantSeparatorsPath && it.name != "HomeWidget.kt" }
            .flatMap { f -> call.findAll(f.readText()).map { m -> f.name to (m.groupValues[1].ifEmpty { m.groupValues[2] }) } }
            .filter { (_, v) -> v.any(Char::isLetter) }
            .map { (f, v) -> "$f literal" to v.trimEnd() }
            .toList()
    }

    /** Every static String, and every String in a static List, of [c]. */
    private fun strings(c: Class<*>): List<Pair<String, String>> = c.declaredFields
        .filter { Modifier.isStatic(it.modifiers) && it.name != "INSTANCE" }
        .flatMap { f ->
            f.isAccessible = true
            when (val v = f.get(null)) {
                is String -> listOf("${c.simpleName}.${f.name}" to v)
                is List<*> -> v.filterIsInstance<String>().map { "${c.simpleName}.${f.name}[]" to it }
                else -> emptyList()
            }
        }

    /** What the main templates say, as SCREENS.md shows them. */
    private val templates: List<Pair<String, String>> = com.lockin.android.domain.Goal.entries.map { "Goal" to it.label } +
        com.lockin.android.domain.TimeApp.entries.map { "TimeApp" to it.label } +
        com.lockin.android.domain.WhenLost.entries.map { "WhenLost" to it.label } +
        com.lockin.android.domain.LaptopTime.entries.map { "LaptopTime" to it.label } +
        com.lockin.android.domain.TriedBefore.entries.map { "TriedBefore" to it.label } +
        com.lockin.android.domain.FirstWait.entries.map { "FirstWait" to "${it.label} ${it.detail}" } + listOf(
        "TrialReminder.text" to com.lockin.android.billing.TrialReminder.text("Monday 14 December 2026", "yearly", "S$44.98", 200),
        "TrialReminder.charge(no price)" to com.lockin.android.billing.TrialReminder.charge("yearly", null),
        "SessionText.breakSheet(1)" to com.lockin.android.domain.SessionText.breakSheet(1),
        "SessionText.breakSheet(0)" to com.lockin.android.domain.SessionText.breakSheet(0),
        "SessionText.fuseTitle" to com.lockin.android.domain.SessionText.fuseTitle(4 * 60_000L + 12_000),
        "SessionText.overlayFuse" to com.lockin.android.domain.SessionText.overlayFuse(30_000),
        "SessionText.fuseLabel" to com.lockin.android.domain.SessionText.fuseLabel(4 * 60_000L + 12_000),
        "SessionText.appsOpenIn" to com.lockin.android.domain.SessionText.appsOpenIn(4 * 60_000L + 20_000),
        "SessionText.rideOut" to com.lockin.android.domain.SessionText.rideOut(3 * 60_000L),
        "SessionText.followed(pc)" to com.lockin.android.domain.SessionText.followed("pc"),
        "GoogleCopy.askPassword" to com.lockin.android.cloud.GoogleCopy.askPassword("sam@example.com"),
        "HomeCopy06.streak(3)" to com.lockin.android.domain.HomeCopy06.streak(3),
        "ParrotLines.goal(3, 5)" to com.lockin.android.domain.ParrotLines.goal(3, 5)!!,
        "ParrotLines.goal(4, 5)" to com.lockin.android.domain.ParrotLines.goal(4, 5)!!,
        "SessionCopy06.until" to com.lockin.android.domain.SessionCopy06.until("10:12 am"),
        "SessionCopy06.forWhy" to com.lockin.android.domain.SessionCopy06.forWhy("study")!!,
        "PhoneMakerCopy06.title" to com.lockin.android.domain.PhoneMakerCopy06.title("Huawei"),
        "PhoneMakerCopy06.line" to com.lockin.android.domain.PhoneMakerCopy06.line("Huawei"),
        "OnboardingV2Copy.hours" to com.lockin.android.domain.OnboardingV2Copy.hours(21),
        "OnboardingV2Copy.aDay" to com.lockin.android.domain.OnboardingV2Copy.aDay(2.5),
        "OnboardingV2Copy.daysAYear" to com.lockin.android.domain.OnboardingV2Copy.daysAYear(46),
        "OnboardingV2Copy.official" to com.lockin.android.domain.OnboardingV2Copy.official("studying"),
        "OnboardingV2Copy.blocking" to com.lockin.android.domain.OnboardingV2Copy.blocking("TikTok, YouTube +1"),
        "FinishCopy06.minutesFor" to com.lockin.android.domain.FinishCopy06.minutesFor(25, "study"),
        "FinishCopy06.devices" to com.lockin.android.domain.FinishCopy06.devices(2),
        "FinishCopy06.streak" to com.lockin.android.domain.FinishCopy06.streak(3),
        "FinishCopy06.stoppedEarly" to com.lockin.android.domain.FinishCopy06.stoppedEarly(12),
        "ProgressCopy06.honest" to com.lockin.android.domain.ProgressCopy06.honest(75),
        "ProgressCopy06.phoneOnly" to com.lockin.android.domain.ProgressCopy06.phoneOnly(25),
        "FreeCopy.appsNote" to com.lockin.android.domain.FreeCopy.appsNote(5, listOf("TikTok", "YouTube", "Instagram"))!!,
        "OfferCopy.back" to com.lockin.android.billing.OfferCopy.back(11, "studying"),
        "OfferCopy.howStarts" to com.lockin.android.billing.OfferCopy.howStarts(setOf(com.lockin.android.billing.Plan.YEARLY)),
    )

    @Test fun `SCREENS_md holds every string the screens use`() {
        val screens = doc("SCREENS.md")
        val all = copyObjects.flatMap(::strings) + templates + literals()
        assertTrue("found too few strings: ${all.size}", all.size > 200)
        val missing = all
            .filter { (_, v) -> v.isNotBlank() && !screens.contains(v) }
            .map { (k, v) -> "| `$k` | ${v.replace("|", "\\|")} |" }
        assertTrue("docs/spec/SCREENS.md is missing (add or update these rows):\n" + missing.joinToString("\n"), missing.isEmpty())
    }

    @Test fun `RULES_md cites tests and files that exist`() {
        val rules = doc("RULES.md")
        val tests = src.walkTopDown().filter { it.isFile && it.extension == "kt" && "/test/" in it.invariantSeparatorsPath }.toList()
        val bad = mutableListOf<String>()
        // `SomeTest.kt › the test's name`
        val cite = Regex("`(\\w+\\.kt) › ([^`]+)`")
        val cites = cite.findAll(rules).toList()
        assertTrue("RULES.md cites no tests", cites.size >= 20)
        for (m in cites) {
            val (file, name) = m.destructured
            val f = tests.firstOrNull { it.name == file }
            if (f == null) bad += "no test file $file"
            else if (!f.readText().contains("fun `$name`")) bad += "$file has no test `$name`"
        }
        // Kotlin files: `apps/android/...kt`
        val path = Regex("`(apps/android/[^`]+\\.kt)(?::\\d+)?`")
        for (m in path.findAll(rules)) if (!File(repo, m.groupValues[1]).isFile) bad += "no file ${m.groupValues[1]}"
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun `PARROT_md matches the sprite sheet and the choreography`() {
        val parrot = doc("PARROT.md")
        val json = JSONObject(File(src, "main/assets/parrot/parrot@2x.json").readText())
        val tags = json.getJSONObject("meta").getJSONArray("frameTags")
        val bad = mutableListOf<String>()
        for (i in 0 until tags.length()) {
            val t = tags.getJSONObject(i)
            val from = t.getInt("from"); val to = t.getInt("to")
            val row = "| `${t.getString("name")}` | $from–$to | ${to - from + 1} | ${t.getInt("fps")} | ${if (t.getBoolean("loop")) "loop" else "once"} |"
            if (!parrot.contains(row)) bad += row
        }
        for (m in ParrotMoment.entries) {
            val a = Choreo.act(m)
            val intro = if (a.intro.isEmpty()) "—" else a.intro.joinToString(" → ") { "`$it`" }
            val row = "| `${m.name}` | $intro | `${a.base}` | `${a.still}` |"
            if (!parrot.contains(row)) bad += row
        }
        val meta = json.getJSONObject("meta")
        val cell = meta.getJSONObject("cell")
        val line = "cell ${cell.getInt("w")} × ${cell.getInt("h")} px at 2x, baseline ${meta.getDouble("baseline")}"
        if (!parrot.contains(line)) bad += line
        assertTrue("docs/spec/PARROT.md is missing:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun `DESIGN_md holds every colour`() {
        val design = doc("DESIGN.md")
        val bad = Ink::class.java.declaredFields.filter { Modifier.isStatic(it.modifiers) && it.type == Long::class.javaPrimitiveType }
            .mapNotNull { f ->
                f.isAccessible = true
                val argb = androidx.compose.ui.graphics.Color(f.getLong(null).toULong()).let {
                    (Math.round(it.alpha * 255) shl 24) or (Math.round(it.red * 255) shl 16) or (Math.round(it.green * 255) shl 8) or Math.round(it.blue * 255)
                }
                val hex = if ((argb ushr 24) == 0xFF) "#%06X".format(argb and 0xFFFFFF) else "#%08X".format(argb)
                if (design.contains("`${f.name}`") && design.contains(hex)) null else "${f.name} $hex"
            }
        assertTrue("docs/spec/DESIGN.md is missing colours:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun `BILLING_md names the store ids`() {
        val billing = doc("BILLING.md")
        val ids = listOf(com.lockin.android.billing.BillingIds.PRODUCT, com.lockin.android.billing.BillingIds.YEARLY,
            com.lockin.android.billing.BillingIds.MONTHLY, com.lockin.android.billing.BillingIds.TRIAL_OFFER)
        val missing = ids.filter { !billing.contains("`$it`") }
        assertTrue("docs/spec/BILLING.md is missing $missing", missing.isEmpty())
    }
}
