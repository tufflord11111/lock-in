package com.lockin.android.onboarding

import com.lockin.android.domain.PhoneMaker
import com.lockin.android.domain.WhereElse
import com.lockin.android.ui.BILLING_FIRST_RUN_ORDER
import com.lockin.android.ui.FIRST_RUN_ORDER
import com.lockin.android.ui.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** First run's order, the phone-maker list and the words kept from 0.6. */
class Onboarding06Test {
    @Test fun `the order, with the paywall only when billing is on`() {
        assertEquals(
            listOf(
                Route.Welcome, Route.Goals, Route.TimeApps, Route.Picker, Route.RealNumber, Route.YourNumber, Route.WhenLost,
                Route.QuietHours, Route.LaptopTime, Route.TriedBefore, Route.OneLock, Route.FollowThrough, Route.FirstWait,
                Route.AutoLock, Route.PlanReady, Route.Official, Route.Permissions, Route.Account, Route.PackStep, Route.FirstSession,
            ),
            FIRST_RUN_ORDER,
        )
        assertEquals(
            listOf(Route.Permissions, Route.FreeWeek, Route.Paywall, Route.TrialStarted, Route.Account, Route.PackStep, Route.FirstSession),
            BILLING_FIRST_RUN_ORDER.takeLast(7),
        )
        // 18b: the Pack step shows Create account's place and adds none to the bar.
        assertEquals(18, com.lockin.android.ui.firstRunSteps(FIRST_RUN_ORDER))
        assertEquals(listOf(17, 17, 18), listOf(Route.Account, Route.PackStep, Route.FirstSession).map { com.lockin.android.ui.firstRunStep(FIRST_RUN_ORDER, it) })
        // The questions before V2 are gone, routes and all.
        for (gone in listOf("Question", "Reflection", "Commit", "Deal", "WhereElse", "GetBack", "YourPlan", "Relief", "Plan")) {
            assertFalse(gone, Route.entries.any { it.name == gone })
        }
    }

    @Test fun `an answer from before V2 still says whether there's a laptop`() {
        assertTrue(WhereElse.laptop(setOf("LaptopBrowser", "OtherPhone")))
        assertFalse(WhereElse.laptop(setOf("Nowhere")))
        assertFalse(WhereElse.laptop(null))
    }

    @Test fun `the phone-maker step for the five brands only, and the pre-0_6 detection unchanged`() {
        assertEquals(PhoneMaker.Oppo, PhoneMaker.detect06("OPPO", "OPPO"))
        assertEquals(PhoneMaker.Oppo, PhoneMaker.detect06("realme", "realme"))
        assertEquals(PhoneMaker.Vivo, PhoneMaker.detect06("vivo", "iQOO"))
        assertEquals(PhoneMaker.Xiaomi, PhoneMaker.detect06("Xiaomi", "Redmi"))
        assertEquals(PhoneMaker.Huawei, PhoneMaker.detect06("HUAWEI", "HONOR"))
        assertEquals(PhoneMaker.Samsung, PhoneMaker.detect06("samsung", "samsung"))
        assertNull(PhoneMaker.detect06("Google", "google"))
        assertNull(PhoneMaker.detect("OPPO", "OPPO"))
        assertNull(PhoneMaker.detect("vivo", "vivo"))
        // No own screen to open: Lock-In's settings page instead.
        assertTrue(phoneSettingsScreens(PhoneMaker.Oppo).isEmpty())
    }

    @Test fun `phone maker - brand in proper case, each family its own steps, Pixel and unknown skip`() {
        val pm = PhoneMaker
        assertEquals("Oppo", pm.brandName(PhoneMaker.Oppo, "OPPO", "OPPO"))
        assertEquals("Realme", pm.brandName(PhoneMaker.Oppo, "realme", "realme"))
        assertEquals("OnePlus", pm.brandName(PhoneMaker.Oppo, "OnePlus", "OnePlus"))
        assertEquals(PhoneMaker.Oppo, pm.detect06("OnePlus", "OnePlus"))
        assertEquals("Huawei", pm.brandName(PhoneMaker.Huawei, "HUAWEI", "HUAWEI"))
        assertEquals("Honor", pm.brandName(PhoneMaker.Huawei, "HUAWEI", "HONOR"))
        assertEquals("Redmi", pm.brandName(PhoneMaker.Xiaomi, "Xiaomi", "Redmi"))
        assertEquals("Poco", pm.brandName(PhoneMaker.Xiaomi, "Xiaomi", "POCO"))
        assertEquals("iQOO", pm.brandName(PhoneMaker.Vivo, "vivo", "iQOO"))
        assertEquals("Samsung", pm.brandName(PhoneMaker.Samsung, "samsung", "samsung"))
        assertNull(pm.detect06("Google", "google"))
        assertNull(pm.detect06("motorola", "motorola"))
        assertEquals("Keep Lock-In running on your Oppo", com.lockin.android.domain.PhoneMakerCopy06.title("Oppo"))
        assertEquals("Oppo phones close apps in the background to save battery. That would stop your blocks.", com.lockin.android.domain.PhoneMakerCopy06.line("Oppo"))
        assertEquals(5, PhoneMaker.entries.map { pm.steps06(it) }.distinct().size)
        assertTrue(PhoneMaker.entries.all { pm.steps06(it).size in 2..3 })
    }

    @Test fun `time back for - six chips, said back plainly, typed words in quotes`() {

        assertEquals(listOf("Study", "Work", "Training", "Family", "Sleep", "Something else"), com.lockin.android.domain.Why.ORDER_06.map { it.chip06 })
        val training = com.lockin.android.domain.WhyAnswer(listOf(com.lockin.android.domain.Why.Train))
        assertEquals("About 17 h a week back for training", com.lockin.android.billing.OfferCopy.back(17, training.first06))
        val typed = com.lockin.android.domain.WhyAnswer(listOf(com.lockin.android.domain.Why.Other), " my novel ")
        assertEquals("About 17 h a week back for “my novel”", com.lockin.android.billing.OfferCopy.back(17, typed.first06))
        assertNull(com.lockin.android.domain.WhyAnswer(listOf(com.lockin.android.domain.Why.Other)).first06)
        assertEquals("work", com.lockin.android.domain.WhyAnswer(listOf(com.lockin.android.domain.Why.Build, com.lockin.android.domain.Why.Sleep)).first06)
    }
}
