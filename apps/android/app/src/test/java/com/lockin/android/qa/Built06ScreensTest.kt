package com.lockin.android.qa

import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.lockin.android.cloud.DeviceLinks
import com.lockin.android.domain.FocusLengths
import com.lockin.android.domain.HomeCopy06
import com.lockin.android.main.Home06Screen
import com.lockin.android.main.Tab
import com.lockin.android.main.Tabs
import com.lockin.android.ui.paperGrid
import com.lockin.android.ui.theme.NotebookTheme
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The 0.6 redesign as built (phase 2): the real screens with fake data, drawn like the gallery at
 * 360 dp, text 1.0 and 1.3, under the flow "Built". Opt-in like the gallery (build/gallery-screens). Checks the same
 * promises as the mockups: no text cut off, the one button whole on screen.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Built06ScreensTest(private val id: String, private val config: String) {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    class Shot(
        val id: String, val title: String, val source: String, val note: String, val button: String? = null,
        /** Played after the screen settles, before the picture: a drag, a pet. */
        val action: (androidx.compose.ui.test.junit4.ComposeContentTestRule.() -> Unit)? = null,
        val content: @Composable () -> Unit,
    )

    companion object {
        private val CONFIGS = mapOf("360-1.0" to 1.0f, "360-1.3" to 1.3f)
        /**
         * Real phone densities, saved at full size: 1080 px wide at 2.625 (411 dp, Pixel-like) and at 3.0 (360 dp, the
         * Mate 20 X at its default). For L.White's states and the screens he stands on, and each phone-maker screen.
         */
        private val DENSITIES = mapOf("411-2.625" to "w411dp-h891dp-420dpi", "360-3.0" to "w360dp-h780dp-xxhdpi")
        private val PARROT_ONLY = setOf("b6-parrot-perched", "b6-parrot-drag", "b6-parrot-flyback", "b6-parrot-landed", "b6-parrot-pet")
        private val AT_DENSITIES = PARROT_ONLY + setOf(
            "b6-session",
            "b6-phone-maker-huawei", "b6-phone-maker-xiaomi", "b6-phone-maker-oppo", "b6-phone-maker-vivo", "b6-phone-maker-samsung",
        )

        @Composable private fun ParrotHome() = Tabs(Tab.Focus, onTab = {}) {
            Home06Screen(
                greeting = "Good morning", profile = com.lockin.android.main.Profile(initial = "M"), lengths = LENGTHS, minutes = 25, showParrot = true, onMinutes = {}, onStart = {},
                onYou = {}, canStart = true, onPickApps = {},
            )
        }
        private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.bird() =
            onNodeWithTag(com.lockin.android.parrot.LWHITE_TAG, useUnmergedTree = true)
        private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.drag() =
            bird().performTouchInput { down(center); repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(-12f, 22f)); advanceEventTime(24) } }
        private val LENGTHS = FocusLengths.presets(false)

        val SHOTS = listOf(
            Shot("b6-parrot-perched", "L.White · perched", "parrot/LWhite06.kt", "At rest on Home: feet on the branch's top, one canvas for branch, bird and grip.") { ParrotHome() },
            Shot("b6-parrot-drag", "L.White · mid-drag", "parrot/LWhite06.kt", "Held and dragged down-left: he follows the finger (graphicsLayer), no branch piece comes with him.",
                action = { drag(); mainClock.advanceTimeBy(120) }) { ParrotHome() },
            Shot("b6-parrot-flyback", "L.White · flying back", "parrot/LWhite06.kt", "Let go: 160 ms into the flight back to his branch.",
                action = { drag(); mainClock.autoAdvance = false; bird().performTouchInput { up() }; mainClock.advanceTimeBy(160) }) { ParrotHome() },
            Shot("b6-parrot-landed", "L.White · landed", "parrot/LWhite06.kt", "Two and a half seconds after letting go: back on the branch, feet on its top.",
                action = { drag(); bird().performTouchInput { up() }; mainClock.advanceTimeBy(2_500) }) { ParrotHome() },
            Shot("b6-parrot-pet", "L.White · petted", "parrot/LWhite06.kt", "Pressed and held on his back, then rubbed: he hops up under the finger, eyes shut, leaning in; hearts rise.",
                action = {
                    mainClock.autoAdvance = false
                    // The finger on his back.
                    bird().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * 0.55f, height * 0.42f)) }
                    mainClock.advanceTimeBy(700)
                    bird().performTouchInput { repeat(8) { moveBy(androidx.compose.ui.geometry.Offset(if (it % 2 == 0) 8f else -8f, 0f)); advanceEventTime(120) } }
                    mainClock.advanceTimeBy(150)
                    // The pet frames are cut on a background thread: a moment of real time, then one more frame.
                    Thread.sleep(600)
                    mainClock.advanceTimeBy(100)
                }) { ParrotHome() },
            Shot("b6-home-new", "Home · new user", "main/Home06.kt", "No tabs yet; the lengths open from the time; device status on, laptop not connected.") {
                Tabs(Tab.Focus, onTab = {}) {
                    Home06Screen(
                        greeting = "Good morning", profile = com.lockin.android.main.Profile(initial = "M"), lengths = LENGTHS, minutes = 25, showParrot = true, onMinutes = {}, onStart = {},
                        onYou = {}, canStart = true, onPickApps = {}, laptop = DeviceLinks.Laptop.NotConnected.takeIf { !GalleryRelease.on },
                    )
                }
            },
            Shot("b6-home-3", "Home · after 3 sessions", "main/Home06.kt", "The streak line at 3 days; laptop online.") {
                Tabs(Tab.Focus, onTab = {}) {
                    Home06Screen(
                        greeting = "Good morning", profile = com.lockin.android.main.Profile(initial = "M"), lengths = LENGTHS, minutes = 25, showParrot = true, onMinutes = {}, onStart = {},
                        onYou = {}, canStart = true, onPickApps = {}, streakLine = HomeCopy06.streak(3),
                        laptop = DeviceLinks.Laptop.Online("work laptop").takeIf { !GalleryRelease.on },
                    )
                }
            },
            Shot("b6-home-nudge", "Home · phone-maker nudge", "main/Home06.kt", "After session 1 on a phone without the first-run steps (not one of the five brands): once, open or put off; it stays in Settings.") {
                Tabs(Tab.Focus, onTab = {}) {
                    Home06Screen(
                        greeting = "Good morning", profile = com.lockin.android.main.Profile(initial = "M"), lengths = LENGTHS, minutes = 25, showParrot = true, onMinutes = {}, onStart = {},
                        onYou = {}, canStart = true, onPickApps = {}, nudge = com.lockin.android.main.PhoneNudge({}, {}),
                    )
                }
            },
            Shot("b6-session", "Session", "main/Session06.kt", "L.White asleep on the ring (it flew in right after Lock in), until when, the why, both devices locked, the break as a quiet link.") {
                com.lockin.android.main.Session06Screen(
                    lengthMs = 25 * 60_000L, remainingMs = 18 * 60_000L + 42_000, endsAt = "10:12 am", bailOutsLeft = 1, showParrot = true,
                    refusal = null, onBail = {}, onBack = {}, whyLine = com.lockin.android.domain.SessionCopy06.forWhy("study"),
                    laptop = DeviceLinks.Laptop.Online("work laptop").takeIf { !GalleryRelease.on },
                )
            },
            Shot("b6-welcome", "Welcome", "onboarding/Onboarding06.kt", "One lock for both; Google moved behind the quiet link; L.White flies in and lands.") {
                com.lockin.android.onboarding.Welcome06Screen(showParrot = true, onStart = {}, onSignIn = {})
            },
            Shot("b6-apps", "Apps", "onboarding/Onboarding06.kt", "The whole app list, when the apps question needs it: What pulls you away?, Block 3 apps.") {
                com.lockin.android.onboarding.Apps06Screen(
                    setOf("com.zhiliaoapp.musically", "com.google.android.youtube", "com.instagram.android"), 2, {}, {},
                )
            },
            Shot("b6-permissions", "Permissions", "onboarding/Setup.kt", "Three short rows, about 30 words; usage access on, the overlay's \"i\" open; Next once the first two are on.") {
                com.lockin.android.onboarding.Permissions06Content(
                    listOf("TikTok", "YouTube"), com.lockin.android.Grants(usage = true, overlay = false, notifications = false), 7,
                    com.lockin.android.onboarding.SwitchActions({}, {}, {}), {}, openInfo = com.lockin.android.domain.Onboarding06Copy.PERM_OVERLAY,
                )
            },
            Shot("b6-phone-maker-huawei", "Phone maker (Huawei)", "onboarding/Setup.kt", "Keep Lock-In running on your Huawei: one line, App launch steps, Open settings. Walked through on EMUI 10.") {
                com.lockin.android.onboarding.PhoneSettingsScreen(com.lockin.android.domain.PhoneMaker.Huawei, 8, {}, {}, brand = "Huawei", onBack = {})
            },
            Shot("b6-phone-maker-xiaomi", "Phone maker (Redmi)", "onboarding/Setup.kt", "Xiaomi, Redmi and POCO: Autostart and Battery saver. The brand is the phone's own.") {
                com.lockin.android.onboarding.PhoneSettingsScreen(com.lockin.android.domain.PhoneMaker.Xiaomi, 8, {}, {}, brand = "Redmi", onBack = {})
            },
            Shot("b6-phone-maker-oppo", "Phone maker (Oppo)", "onboarding/Setup.kt", "Oppo, Realme and OnePlus: Battery usage. \"Oppo\", not \"OPPO\".") {
                com.lockin.android.onboarding.PhoneSettingsScreen(com.lockin.android.domain.PhoneMaker.Oppo, 8, {}, {}, brand = "Oppo", onBack = {})
            },
            Shot("b6-phone-maker-vivo", "Phone maker (Vivo)", "onboarding/Setup.kt", "Vivo and iQOO: background power and Autostart.") {
                com.lockin.android.onboarding.PhoneSettingsScreen(com.lockin.android.domain.PhoneMaker.Vivo, 8, {}, {}, brand = "Vivo", onBack = {})
            },
            Shot("b6-phone-maker-samsung", "Phone maker (Samsung)", "onboarding/Setup.kt", "Samsung: Never sleeping apps.") {
                com.lockin.android.onboarding.PhoneSettingsScreen(com.lockin.android.domain.PhoneMaker.Samsung, 8, {}, {}, brand = "Samsung", onBack = {})
            },
            Shot("b6-connect", "Connect your laptop", "onboarding/Onboarding06.kt", "Signed in, laptop not connected yet: Email me the link, or Skip for now.") {
                com.lockin.android.onboarding.ConnectLaptop06Screen(DeviceLinks.Laptop.NotConnected.takeIf { !GalleryRelease.on }, "you@example.com", true, 9, {}, {})
            },
            Shot("b6-connect-online", "Connect your laptop (online)", "onboarding/Onboarding06.kt", "The laptop showed up: Next.") {
                com.lockin.android.onboarding.ConnectLaptop06Screen(DeviceLinks.Laptop.Online("work laptop"), "you@example.com", true, 9, {}, {})
            },
            Shot("b6-first-session", "First session", "onboarding/Onboarding06.kt", "One line: 25 minutes, then try opening the first app. Lock in, or a quiet Not now.") {
                com.lockin.android.onboarding.FirstSession06Screen(listOf("TikTok", "YouTube", "Instagram"), 25, showParrot = true, progressStep = 10, onLockIn = {}, onNotNow = {})
            },
            Shot("b6-finish-devices", "Finish · two devices", "main/Finish06.kt", "Locked in on 2 devices; the streak with L.White's name; Same time tomorrow? and a quiet Done.") {
                com.lockin.android.main.Finish06Screen(
                    com.lockin.android.domain.FinishKind.Completed, 25, "study", devices = 2, streakDays = 3, showParrot = true,
                    showBackup = false, onBackUp = {}, onConnect = {}, onDone = {}, sameTime = "at 9:40 for 25 min",
                )
            },
            Shot("b6-finish-phone", "Finish · phone only", "main/Finish06.kt", "Plainly Phone only, one quiet Connect your laptop link, no guilt.") {
                com.lockin.android.main.Finish06Screen(
                    com.lockin.android.domain.FinishKind.Completed, 25, "study", devices = 1, streakDays = 3, showParrot = true,
                    showBackup = false, onBackUp = {}, onConnect = {}, onDone = {}, sameTime = "at 9:40 for 25 min",
                )
            },
            Shot("b6-finish-break", "Finish · after a break", "main/Finish06.kt", "One calm line; L.White droopy.") {
                com.lockin.android.main.Finish06Screen(
                    com.lockin.android.domain.FinishKind.NotCounted, 0, "study", devices = 1, streakDays = 3, showParrot = true,
                    showBackup = false, onBackUp = {}, onConnect = {}, onDone = {},
                )
            },
            Shot("b6-progress-honest", "You · honest minutes", "main/You.kt", "Device status on: honest minutes and phone only, same weight, no colour coding.") {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().paperGrid()) {
                val monday = java.time.LocalDate.of(2026, 12, 7)
                com.lockin.android.main.YouScreen(
                    profile = com.lockin.android.main.Profile(initial = "M"), links = com.lockin.android.main.YouLinks({}, {}),
                    streak = "3-day streak",
                    bars = (0L..6L).map { com.lockin.android.domain.WeekBars.Bar(monday.plusDays(it), if (it < 4) 25L else 0L, future = it > 3) },
                    weekTotal = "1 h 40 min", goal = "4 sessions", bailOuts = "1 left today",
                    limits = com.lockin.android.domain.TodayModel(0, 0, 0, emptyList(), emptyList()), label = { it }, days = week06Days(4),
                    honest = listOf(
                        com.lockin.android.domain.ProgressCopy06.honest(75),
                        com.lockin.android.domain.ProgressCopy06.HONEST_NOTE,
                        com.lockin.android.domain.ProgressCopy06.phoneOnly(25),
                    ),
                )
                }
            },
            Shot("b6-progress-goal", "You · weekly goal, once", "main/You.kt", "From session 3 with no goal yet: the question at the top, once; a tap or Not now answers it.") {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().paperGrid()) {
                val monday = java.time.LocalDate.of(2026, 12, 7)
                com.lockin.android.main.YouScreen(
                    profile = com.lockin.android.main.Profile(initial = "M"), links = com.lockin.android.main.YouLinks({}, {}),
                    streak = "3-day streak",
                    bars = (0L..6L).map { com.lockin.android.domain.WeekBars.Bar(monday.plusDays(it), if (it < 3) 25L else 0L, future = it > 2) },
                    weekTotal = "1 h 15 min", goal = "3 sessions", bailOuts = "1 left today",
                    limits = com.lockin.android.domain.TodayModel(0, 0, 0, emptyList(), emptyList()), label = { it }, days = week06Days(3),
                    onGoal = {},
                )
                }
            },
        )

        /** One 25-minute session a day from Monday 7 December, newest first, matching the week's bars: never "No sessions yet." beside them. */
        private fun week06Days(count: Int): List<com.lockin.android.domain.ProgressDay> {
            val monday = java.time.LocalDate.of(2026, 12, 7)
            val today = monday.plusDays(count - 1L)
            val times = listOf("9:30", "14:00", "16:10", "9:40")
            return (count - 1 downTo 0).map { i ->
                val row = com.lockin.android.domain.ProgressRow("${times[i]} · 25 min · Done", "Done", null, com.lockin.android.domain.Status.COMPLETED)
                com.lockin.android.domain.ProgressDay(com.lockin.android.domain.ProgressModel.dayLabel(monday.plusDays(i.toLong()), today), listOf(row))
            }
        }

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1}")
        fun params(): List<Array<Any>> = SHOTS.filter { !GalleryRelease.on || it.id !in GalleryRelease.NOT_BUILT }.flatMap { s ->
            val text = if (s.id in PARROT_ONLY) listOf("360-1.0") else CONFIGS.keys.toList()
            (text + if (s.id in AT_DENSITIES) DENSITIES.keys else emptyList()).map { arrayOf<Any>(s.id, it) }
        }
    }

    private val out: File? = File("build/gallery-screens").takeIf { it.isFile }?.readText()?.trim()?.let(::File)

    /** A few launcher apps for the Apps shot (the same fake phone as the gallery's). */
    private fun installApps() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val pm = shadowOf(ctx.packageManager)
        val launcher = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        val apps = linkedMapOf(
            "com.zhiliaoapp.musically" to "TikTok", "com.google.android.youtube" to "YouTube", "com.instagram.android" to "Instagram",
            "com.facebook.katana" to "Facebook", "com.reddit.frontpage" to "Reddit", "com.netflix.mediaclient" to "Netflix",
            "com.whatsapp" to "WhatsApp", "com.android.chrome" to "Chrome",
        )
        for ((pkg, label) in apps) {
            val ai = android.content.pm.ApplicationInfo().apply { packageName = pkg; nonLocalizedLabel = label; name = null }
            pm.installPackage(android.content.pm.PackageInfo().apply { packageName = pkg; applicationInfo = ai })
            pm.addResolveInfoForIntent(launcher, android.content.pm.ResolveInfo().apply {
                nonLocalizedLabel = label
                activityInfo = android.content.pm.ActivityInfo().apply { packageName = pkg; name = "$pkg.Main"; applicationInfo = ai; nonLocalizedLabel = label }
            })
        }
    }

    private fun drawWindows(fullSize: Boolean = false): Bitmap {
        val wmg = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
        val field = wmg.javaClass.getDeclaredField("mViews").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val views = (field.get(wmg) as List<android.view.View>).filter { it.isAttachedToWindow && it.width > 0 }
        val base = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        canvas.drawColor(android.graphics.Color.WHITE)
        val at = IntArray(2)
        for (v in views) {
            v.getLocationOnScreen(at)
            canvas.save(); canvas.translate(at[0].toFloat(), at[1].toFloat()); v.draw(canvas); canvas.restore()
        }
        return if (fullSize) bmp else Bitmap.createScaledBitmap(bmp, 720, bmp.height * 720 / bmp.width, true)
    }

    @Test fun capture() {
        val dir = out
        assumeTrue("only on request (build/gallery-screens)", dir != null)
        GalleryRelease.apply()
        val mock = SHOTS.first { it.id == id }
        val density = DENSITIES[config]
        val scale = if (density != null) 1.0f else CONFIGS.getValue(config)
        RuntimeEnvironment.setQualifiers(density ?: "w360dp-h740dp-xxhdpi")
        installApps()
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { NotebookTheme { mock.content() } }
        }
        // The parrot cuts its frames on a background thread: give it a moment, then draw again.
        repeat(3) {
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            Thread.sleep(300)
        }
        mock.action?.invoke(compose)
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()

        val root = compose.onAllNodes(isRoot()).fetchSemanticsNodes().first().boundsInRoot
        val problems = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes().mapNotNull { n ->
                val rs = mutableListOf<TextLayoutResult>()
                n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(rs)
                val r = rs.firstOrNull() ?: return@mapNotNull null
                val text = r.layoutInput.text.text
                val ell = (0 until r.lineCount).any { r.isLineEllipsized(it) }
                val wide = (0 until r.lineCount).any { r.getLineRight(it) - r.getLineLeft(it) > r.size.width + 1f }
                val past = n.boundsInRoot.right > root.right + 0.5f || n.boundsInRoot.left < root.left - 0.5f
                // The doc's promise: the paywall's one button is whole on screen, at 1.0 and at 1.3.
                val button = text == mock.button && n.boundsInRoot.bottom > root.bottom + 0.5f
                if (text != "✓" && (r.didOverflowHeight || ell || wide || past || button))
                    "$id--$config: \"$text\" height=${r.didOverflowHeight} ellipsized=$ell wide=$wide past=$past offscreen=$button" else null
            }
        // Fits one screen: nothing to scroll (the doc's promise for the paywall at 1.0).
        val scrolls = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)).fetchSemanticsNodes()
            .any { (it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 1f }

        dir!!.mkdirs()
        val name = "$id--$config.png"
        File(dir, name).outputStream().use { drawWindows(fullSize = density != null).compress(Bitmap.CompressFormat.PNG, 100, it) }
        val note = mock.note + if (scrolls) " (scrolls at this size)" else ""
        synchronized(Built06ScreensTest::class.java) {
            File(dir, "shots.tsv").appendText(
                listOf(SHOTS.indexOf(mock).toString(), "Built", id, config, mock.title, mock.source, note, name)
                    .joinToString("\t") + "\n",
            )
            File(dir, "problems.txt").appendText(problems.joinToString("") { "$it\n" })
            if (scrolls) File(dir, "scrolls.txt").appendText("$id--$config\n")
        }
    }
}
