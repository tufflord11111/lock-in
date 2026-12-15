package com.lockin.android.domain

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.lockin.android.data.AppKeys
import com.lockin.android.data.OnboardingKeys
import com.lockin.android.data.migrateOnboarding
import com.lockin.android.data.whyAnswer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WhyAnswerTest {

    @Test fun `picks keep their tap order and stop at three`() {
        var picks = emptyList<Why>()
        for (w in listOf(Why.Sleep, Why.Study, Why.Train, Why.People)) picks = WhyAnswer.toggle(picks, w)
        assertEquals(listOf(Why.Sleep, Why.Study, Why.Train), picks)
        // Untapping frees a place; the next pick goes to the end.
        picks = WhyAnswer.toggle(picks, Why.Sleep)
        picks = WhyAnswer.toggle(picks, Why.People)
        assertEquals(listOf(Why.Study, Why.Train, Why.People), picks)
    }

    @Test fun `encoded picks read back, junk and repeats are dropped`() {
        val picks = listOf(Why.Build, Why.Other, Why.Study)
        assertEquals(picks, WhyAnswer.decodePicks(WhyAnswer.encode(picks)))
        assertEquals(listOf(Why.Study, Why.Sleep), WhyAnswer.decodePicks("Study,Nope,Study,Sleep"))
        assertEquals(listOf(Why.Study, Why.Sleep, Why.Train), WhyAnswer.decodePicks("Study,Sleep,Train,People"))
        assertEquals(emptyList<Why>(), WhyAnswer.decodePicks(null))
        assertEquals(emptyList<Why>(), WhyAnswer.decodePicks(""))
    }

    @Test fun `something else reads as its words, and without words it is left out`() {
        val typed = WhyAnswer(listOf(Why.Other, Why.Study), "  my band ")
        assertEquals(listOf("my band", "study"), typed.words)
        assertEquals("my band", typed.first)
        val blank = WhyAnswer(listOf(Why.Other, Why.Study), "   ")
        assertEquals("study", blank.first)
        assertNull(WhyAnswer(listOf(Why.Other), null).first)
    }

    @Test fun `custom words are one line of at most 24 characters`() {
        assertEquals(24, WhyAnswer.cleanCustom("a".repeat(40)).length)
        assertEquals("two lines", WhyAnswer.cleanCustom("two\nlines"))
        assertEquals("", WhyAnswer.cleanCustom(null))
    }

    @Test fun `no picks means nothing said back`() {
        val none = WhyAnswer()
        assertNull(none.first)
        assertNull(WhyCopy.blockLine(none, 0))
    }

    @Test fun `the first pick is said back`() {
        val a = WhyAnswer(listOf(Why.Study, Why.Sleep))
        assertEquals("study", a.first)
        assertEquals("Study's waiting.", WhyCopy.blockLine(a, 0))
    }

    @Test fun `the block screen says it only the first time in a session`() {
        val a = WhyAnswer(listOf(Why.Train))
        assertEquals("Train's waiting.", WhyCopy.blockLine(a, showsSoFar = 0))
        assertNull(WhyCopy.blockLine(a, showsSoFar = 1))
        assertNull(WhyCopy.blockLine(a, showsSoFar = 7))
    }

    @Test fun `an install from before 0_6 keeps its one pick as the first`() {
        val p = mutablePreferencesOf(OnboardingKeys.WHY to "Sleep")
        assertEquals(listOf(Why.Sleep), p.whyAnswer().picks)
        p.migrateOnboarding()
        assertEquals("Sleep", p[AppKeys.WHY_PICKS])
        assertNull(p[OnboardingKeys.WHY])
        assertEquals("sleep", p.whyAnswer().first)
        // Repeating it changes nothing.
        p.migrateOnboarding()
        assertEquals(listOf(Why.Sleep), p.whyAnswer().picks)
    }

    @Test fun `an old install with no pick has nothing to say back, and nothing is written`() {
        val p = mutablePreferencesOf()
        p.migrateOnboarding()
        assertNull(p[AppKeys.WHY_PICKS])
        assertEquals(WhyAnswer(), p.whyAnswer())
        assertNull(p.whyAnswer().first)
    }

    @Test fun `the pre-0_6 something else had no words, so it says nothing`() {
        val p = mutablePreferencesOf(OnboardingKeys.WHY to "Other")
        p.migrateOnboarding()
        assertEquals(listOf(Why.Other), p.whyAnswer().picks)
        assertNull(p.whyAnswer().first)
    }

    @Test fun `new picks win over a leftover old one`() {
        val p = mutablePreferencesOf(OnboardingKeys.WHY to "Sleep", AppKeys.WHY_PICKS to "Build,Study", AppKeys.WHY_CUSTOM to "x")
        assertEquals(listOf(Why.Build, Why.Study), p.whyAnswer().picks)
        p.migrateOnboarding()
        assertEquals("Build,Study", p[AppKeys.WHY_PICKS])
        assertEquals("x", p.whyAnswer().custom)
    }

    @Test fun `hours and goal still read from their keys`() {
        val p = mutablePreferencesOf(OnboardingKeys.BASELINE_HOURS to 3.0, OnboardingKeys.WEEKLY_GOAL to 5)
        assertEquals(BaselineOption.TwoToFour, BaselineOption.forHours(p[OnboardingKeys.BASELINE_HOURS]))
        assertEquals(WeeklyGoal.Weekdays, WeeklyGoal.forSessions(p[OnboardingKeys.WEEKLY_GOAL]))
    }
}
