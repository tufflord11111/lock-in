package com.lockin.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** Onboarding V2's answers and what they turn into. */
class OnboardingV2Test {
    private val zone = ZoneId.of("Asia/Singapore")
    private fun at(day: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, day, h, m, 0, 0, zone) // 14 Dec 2026 is a Monday
    private val day = UsageMath.DAY_MS

    @Test fun `the first goal tapped is the one said back, in plain words`() {
        var g = Goal.toggle(emptyList(), Goal.People)
        g = Goal.toggle(g, Goal.Studying)
        assertEquals(listOf(Goal.People, Goal.Studying), Goal.decode(Goal.encode(g)))
        assertEquals("I'm taking back my time for the people I care about.", OnboardingV2Copy.official(g.first().phrase))
        assertEquals(listOf(Goal.Studying), Goal.toggle(g, Goal.People))
        assertEquals("I'm taking back my time.", OnboardingV2Copy.official(null))
        assertEquals(emptyList<Goal>(), Goal.decode("junk"))
    }

    @Test fun `the goal replaces an old why everywhere it's said`() {
        val old = WhyAnswer(listOf(Why.Study), null)
        assertEquals("study", old.first06)
        val now = old.copy(goal = Goal.SideProject)
        assertEquals("my side project", now.first06)
        assertEquals("Your side project's waiting.", WhyCopy.blockLine(now, 0))
        assertNull(WhyCopy.blockLine(now, 1))
    }

    @Test fun `picked apps that are installed go on the block list, and come off when taken back`() {
        val installed = setOf("com.zhiliaoapp.musically", "com.google.android.youtube", "game.a", "mine", "dialer")
        val list = TimeApp.prefill(setOf("mine"), setOf(TimeApp.TikTok, TimeApp.Reddit, TimeApp.Games), installed, setOf("game.a", "dialer"), never = setOf("dialer"))
        assertEquals(setOf("mine", "com.zhiliaoapp.musically", "game.a"), list)
        assertEquals(setOf("mine", "game.a"), TimeApp.prefill(list, setOf(TimeApp.Games), installed, setOf("game.a"), emptySet()))
        assertFalse(TimeApp.needsPicker(setOf(TimeApp.TikTok), list))
        assertTrue(TimeApp.needsPicker(setOf(TimeApp.TikTok, TimeApp.Other), list))
        assertTrue("none of them installed", TimeApp.needsPicker(setOf(TimeApp.Reddit), emptySet()))
    }

    @Test fun `no laptop stands alone`() {
        var l = LaptopTime.toggle(setOf(LaptopTime.Video, LaptopTime.Games), LaptopTime.No)
        assertEquals(setOf(LaptopTime.No), l)
        l = LaptopTime.toggle(l, LaptopTime.Social)
        assertEquals(setOf(LaptopTime.Social), l)
    }

    @Test fun `the measured week - the last 7 days, counted apps only, top three`() {
        val now = 100 * day
        val buckets = (0L until 7L).flatMap { d ->
            val from = now - (d + 1) * day
            listOf(
                UsageBucket("tiktok", from, from + day, 60 * 60_000L),
                UsageBucket("yt", from, from + day, 30 * 60_000L),
                UsageBucket("a", from, from + day, 20 * 60_000L),
                UsageBucket("b", from, from + day, 10 * 60_000L),
                UsageBucket("launcher", from, from + day, 500 * 60_000L),
            )
        } + UsageBucket("tiktok", now - 9 * day, now - 8 * day, 999 * 60_000L)
        val w = UsageMath.week(buckets, now, setOf("tiktok", "yt", "a", "b"))!!
        assertEquals(7 * 120L, w.totalMin)
        assertEquals(listOf("tiktok" to 420L, "yt" to 210L, "a" to 140L), w.top)
        assertEquals(w, MeasuredWeek.decode(w.encode()))
        assertEquals(WeekNumber(14, true), WeekNumber.of(w, 3.0))
    }

    @Test fun `the top three skips the phone's own apps, and still names YouTube and Chrome`() {
        fun app(pkg: String, system: Boolean, category: Int = -1) = AppFacts(pkg, category, false, system)
        val facts = listOf(
            app("com.huawei.camera", true), app("com.android.settings", true), app("com.huawei.launcher", true), app("com.lockin.android", false),
            app("com.google.android.youtube", true), app("com.android.chrome", true), app("com.zhiliaoapp.musically", true, 4), app("com.duolingo", false),
        )
        val never = setOf("com.android.settings", "com.huawei.launcher", "com.android.systemui", "com.lockin.android.debug")
        val tools = UsageMath.tools(facts, AppSections.suggested(facts, setOf("com.android.chrome"), never), never)
        assertEquals(never + setOf("com.huawei.camera", "com.lockin.android"), tools)

        val now = 100 * day
        val buckets = (0L until 7L).flatMap { d ->
            facts.mapIndexed { i, a -> UsageBucket(a.pkg, now - (d + 1) * day, now - d * day, (80L - i * 10) * 60_000) }
        }
        val w = UsageMath.week(buckets, now, facts.map { it.pkg }.toSet(), tools)!!
        assertEquals(listOf("com.google.android.youtube", "com.android.chrome", "com.zhiliaoapp.musically"), w.top.map { it.first })
        // The week itself still counts them: it's phone time.
        assertEquals(7L * (80 + 70 + 60 + 50 + 40 + 30 + 20 + 10), w.totalMin)
    }

    @Test fun `no measured number from a short history, or none at all`() {
        val now = 100 * day
        val twoDays = listOf(UsageBucket("a", now - 2 * day, now - day, 300 * 60_000L), UsageBucket("a", now - day, now, 300 * 60_000L))
        assertNull(UsageMath.week(twoDays, now, setOf("a")))
        assertNull(UsageMath.week(emptyList(), now, setOf("a")))
        assertNull(MeasuredWeek.decode("junk"))
    }

    @Test fun `this week's phone time is the days since Monday, for the same apps`() {
        val monday = at(14, 0).toInstant().toEpochMilli()
        val now = at(16, 20).toInstant().toEpochMilli() // Wednesday evening
        val buckets = (-2L..2L).map { UsageBucket("tiktok", monday + it * day, monday + (it + 1) * day, 60 * 60_000L) } +
            UsageBucket("launcher", monday, monday + day, 500 * 60_000L) + UsageBucket("yt", monday, monday + day, 30 * 60_000L)
        assertEquals("Monday to Wednesday, not the weekend before, not the home screen", 210L, UsageMath.sinceMonday(buckets, monday, now, setOf("tiktok", "yt")))
        assertNull("nothing measured", UsageMath.sinceMonday(emptyList(), monday, now, setOf("tiktok")))
        // More time than has passed since Monday: not a number to show.
        assertNull(UsageMath.sinceMonday(buckets, monday, monday + 60 * 60_000L, setOf("tiktok", "yt")))
    }

    @Test fun `weekly hours and days a year`() {
        assertEquals(WeekNumber(21, false), WeekNumber.of(null, 3.0))
        assertEquals(46, WeekNumber(21, false).daysAYear) // 21 x 52 / 24 = 45.5
        assertEquals("At this pace: about 46 days a year. An estimate.", OnboardingV2Copy.daysAYear(46))
        assertEquals("At this pace: about 1 day a year. An estimate.", OnboardingV2Copy.daysAYear(1))
        assertNull(WeekNumber.of(null, null))
        assertEquals("1 h 20 min", appTime(80)); assertEquals("2 h", appTime(120)); assertEquals("40 min", appTime(40))
    }

    @Test fun `the wait maps to pauses the app offers`() {
        assertEquals(listOf(10, 30, 60), FirstWait.entries.map { it.seconds })
        assertTrue(FirstWait.entries.all { it.seconds in PauseRules.BREATHS })
    }

    @Test fun `the schedules are real ones, and making the plan again replaces them`() {
        val made = V2Plan.schedules(setOf(AutoLock.Night, AutoLock.Focus), emptyList(), 23 * 60 + 30, 7 * 60)
        assertEquals(listOf("first-run-night", "first-run-focus"), made.map { it.id })
        assertEquals(made, ScheduleMath.decode(ScheduleMath.encode(made)))
        val theirs = Schedule("x", setOf(1), 600, 660)
        val again = V2Plan.merge(V2Plan.merge(listOf(theirs), made), V2Plan.schedules(setOf(AutoLock.Me), emptyList(), 0, 60))
        assertEquals(listOf("x", "first-run-me"), again.map { it.id })
        assertEquals("not answered: Night is picked", setOf(AutoLock.Night), AutoLock.decode(null))
        assertEquals(emptySet<AutoLock>(), AutoLock.decode(emptySet()))
    }

    @Test fun `when you lose time ticks the schedule that fits, beside Night`() {
        assertEquals(setOf(AutoLock.Night), AutoLock.decode(null, WhenLost.Night))
        assertEquals(setOf(AutoLock.Night, AutoLock.Morning), AutoLock.decode(null, WhenLost.Morning))
        assertEquals(setOf(AutoLock.Night, AutoLock.Focus), AutoLock.decode(null, WhenLost.Working))
        assertEquals(setOf(AutoLock.Night), AutoLock.decode(null, WhenLost.OnTheGo))
        assertEquals("their own picks win", setOf(AutoLock.Me), AutoLock.decode(setOf("Me"), WhenLost.Working))
        assertEquals("a changed answer swaps only its own", setOf(AutoLock.Me, AutoLock.Morning), AutoLock.swap(setOf(AutoLock.Me, AutoLock.Focus), WhenLost.Working, WhenLost.Morning))
        assertEquals("the same answer again brings nothing back", setOf(AutoLock.Me), AutoLock.swap(setOf(AutoLock.Me), WhenLost.Working, WhenLost.Working))
        assertFalse(AutoLock.Morning in AutoLock.offered(setOf(AutoLock.Night), WhenLost.Night))
        assertTrue("unticked, still there to tick", AutoLock.Morning in AutoLock.offered(emptySet(), WhenLost.Morning))
    }

    @Test fun `the morning lock is 6 30 to 8, and starts when the night lock ends`() {
        fun start(bed: Int, wake: Int, night: Boolean) = V2Plan.of(AutoLock.Morning, bed, wake, night).startMin
        val bed = 23 * 60 + 30
        assertEquals(390, start(bed, 420, night = false))
        assertEquals("7:00, not 6:30 in the middle of the night lock", 420, start(bed, 420, night = true))
        assertEquals("up before 6:30", 390, start(bed, 360, night = true))
        assertEquals("up after 8: the night lock covers it", 390, start(bed, 540, night = true))
        val made = V2Plan.schedules(setOf(AutoLock.Night, AutoLock.Morning), emptyList(), bed, 420)
        assertEquals(made[0].endMin, made[1].startMin)
        assertEquals(480, made[1].endMin)
        assertEquals("Tomorrow, 7:00 am" to "Morning lock starts by itself.", V2Plan.steps(listOf(made[1]), null, at(14, 19), false, true)[0])
    }

    @Test fun `what was tried before has its own line`() {
        assertEquals(4, TriedBefore.entries.map { it.line }.toSet().size)
        assertEquals(TriedBefore.Deleting, TriedBefore.decode(setOf("Willpower", "Deleting")).first())
    }

    @Test fun `tonight only when it is`() {
        assertTrue(V2Plan.startsTonight(23 * 60 + 30, 7 * 60, at(14, 19)))
        assertTrue("half past midnight", V2Plan.startsTonight(30, 7 * 60, at(14, 19)))
        assertFalse("bedtime has passed", V2Plan.startsTonight(23 * 60 + 30, 7 * 60, at(14, 23, 45)))
    }

    @Test fun `what happens next`() {
        val night = V2Plan.schedules(setOf(AutoLock.Night), emptyList(), 23 * 60 + 30, 7 * 60)
        val s = V2Plan.steps(night, Goal.Studying, at(14, 19), is24h = false, exact = true)
        assertEquals("Tonight, 11:30 pm" to "Night lock starts by itself.", s[0])
        assertEquals("When you study" to "Hold to lock in. The parrot keeps watch.", s[1])
        assertEquals("Every Monday" to "See your week.", s[2])
        assertEquals("Tonight, 11:30 pm" to "We'll send a tap to start your night lock.", V2Plan.steps(night, null, at(14, 19), false, exact = false)[0])
        assertEquals("We'll send a tap to start your schedule.", V2Plan.steps(listOf(Schedule("mine", (1..7).toSet(), 600, 660)), null, at(14, 9), false, exact = false)[0].second)
        assertEquals("Tomorrow night, 11:30 pm", V2Plan.steps(night, null, at(14, 23, 45), false, true)[0].first)
        val focus = V2Plan.schedules(setOf(AutoLock.Focus), emptyList(), 0, 0)
        assertEquals("Today, 2:00 pm", V2Plan.steps(focus, null, at(14, 9), false, true)[0].first)
        assertEquals("Saturday to Monday", "Monday, 2:00 pm", V2Plan.steps(focus, null, at(19, 9), false, true)[0].first)
        assertEquals("nothing picked, no first step", 2, V2Plan.steps(emptyList(), null, at(14, 9), false, true).size)
    }

    @Test fun `the pause is outside sessions only, and no first-run line offers Open anyway`() {
        assertTrue(OnboardingV2Copy.WAIT_TITLE.startsWith("Outside a session"))
        assertTrue(OnboardingV2Copy.FOLLOW_PAUSE_BODY.startsWith("Outside sessions"))
        for (o in listOf(OnboardingV2Copy::class.java, Onboarding06Copy::class.java)) {
            for (f in o.declaredFields.filter { it.type == String::class.java }) {
                f.isAccessible = true
                assertFalse(f.name, (f.get(null) as String).contains("open anyway", ignoreCase = true))
            }
        }
        assertEquals(listOf("10 seconds", "30 seconds", "60 seconds"), FirstWait.entries.map { it.detail })
    }

    @Test fun `none of the banned claims`() {
        val words = OnboardingV2Copy::class.java.declaredFields.filter { it.type == String::class.java }.map { it.isAccessible = true; it.get(null) as String }
        assertTrue(words.size > 40)
        for (w in words) for (no in listOf("can't turn it off", "no override", "unbreakable", "iphone", "ipad", "mac", "l.white")) {
            assertFalse("$w says $no", w.contains(Regex("\\b${Regex.escape(no)}\\b", RegexOption.IGNORE_CASE)))
        }
    }
}
