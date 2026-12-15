package com.lockin.android.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.lockin.android.Permissions
import com.lockin.android.UsageWeek
import com.lockin.android.domain.AutoLock
import com.lockin.android.domain.DealCopy
import com.lockin.android.domain.FirstWait
import com.lockin.android.domain.Goal
import com.lockin.android.domain.LaptopTime
import com.lockin.android.domain.MeasuredWeek
import com.lockin.android.domain.Onboarding06Copy
import com.lockin.android.domain.OnboardingV2Copy
import com.lockin.android.domain.PackCopy
import com.lockin.android.domain.PlanText
import com.lockin.android.domain.Schedule
import com.lockin.android.domain.ScheduleMath
import com.lockin.android.domain.SessionText
import com.lockin.android.domain.TimeApp
import com.lockin.android.domain.TriedBefore
import com.lockin.android.domain.V2Plan
import com.lockin.android.domain.WeekNumber
import com.lockin.android.domain.WhenLost
import com.lockin.android.domain.appTime
import com.lockin.android.main.TimeRow
import com.lockin.android.main.pickTime
import com.lockin.android.parrot.Act
import com.lockin.android.parrot.Choreo
import com.lockin.android.parrot.LWhite
import com.lockin.android.parrot.ParrotMoment
import com.lockin.android.ui.ChoiceRow
import com.lockin.android.ui.HoldButton
import com.lockin.android.ui.Label
import com.lockin.android.ui.LocalBack
import com.lockin.android.ui.NotebookCard
import com.lockin.android.ui.PrimaryButton
import com.lockin.android.ui.SecondaryButton
import com.lockin.android.ui.TextLink
import com.lockin.android.ui.theme.CardShape
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.NotebookText
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// Onboarding V2 (Dec 2026): one question a screen. Every screen is drawn by Page: Back, the progress bar, the pinned
// button. The answers live in DataStore (OnboardingStore.v2Answers), so a killed app comes back where it was.

@Composable
private fun Title(text: String) = Text(text, style = NotebookText.h1, modifier = Modifier.semantics { heading() })

@Composable
private fun Question(title: String, progressStep: Int?, next: Boolean, onNext: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Page(
    progressStep,
    bottom = { PrimaryButton(Onboarding06Copy.NEXT, enabled = next, onClick = onNext) },
) {
    Title(title)
    content()
}

@Composable
private fun Parrot(show: Boolean, act: Act = Act("idle", fidgets = listOf("idle_blink", "idle_preen"))) {
    if (show) Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) { LWhite(act) }
}

/** 2. The first pick is the goal said back later. */
@Composable
fun GoalScreenV2(picks: List<Goal>, progressStep: Int?, onToggle: (Goal) -> Unit, onNext: () -> Unit) =
    Question(OnboardingV2Copy.GOAL_TITLE, progressStep, picks.isNotEmpty(), onNext) {
        Text(OnboardingV2Copy.PICK_ANY, style = NotebookText.secondary)
        for (g in Goal.entries) ChoiceRow(g.label, g in picks, multi = true) { onToggle(g) }
    }

/** 3. */
@Composable
fun TimeAppsScreen(picks: Set<TimeApp>, progressStep: Int?, onToggle: (TimeApp) -> Unit, onNext: () -> Unit) =
    Question(OnboardingV2Copy.APPS_TITLE, progressStep, picks.isNotEmpty(), onNext) {
        Text(OnboardingV2Copy.APPS_SMALL, style = NotebookText.secondary)
        for (a in TimeApp.entries) ChoiceRow(a.label, a in picks, multi = true) { onToggle(a) }
    }

/**
 * 4. The real number (usage access, then last week's time is added up once) or a guess on a slider, on the same
 * screen: Back from the slider returns to the question.
 */
@Composable
fun RealNumberScreen(
    guessed: Double?,
    progressStep: Int?,
    onMeasured: (MeasuredWeek) -> Unit,
    onGuess: (Double) -> Unit,
    measure: suspend (android.content.Context) -> MeasuredWeek? = { UsageWeek.measure(it) },
    startGuessing: Boolean = false,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var guessing by rememberSaveable { mutableStateOf(startGuessing) }
    var noHistory by rememberSaveable { mutableStateOf(false) }
    var asked by rememberSaveable { mutableStateOf(false) }
    var notYet by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    fun count() {
        if (busy) return
        busy = true
        scope.launch {
            val week = measure(context)
            busy = false
            if (week != null) onMeasured(week) else { noHistory = true; guessing = true }
        }
    }
    // Back from Android's usage-access page.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (asked) {
            asked = false
            if (Permissions.hasUsageAccess(context)) count() else notYet = true
        }
    }
    if (guessing) {
        val back = { guessing = false; noHistory = false }
        androidx.activity.compose.BackHandler(onBack = back)
        CompositionLocalProvider(LocalBack provides back) { GuessScreen(guessed, noHistory, progressStep, onGuess) }
        return
    }
    Page(
        progressStep,
        bottom = {
            PrimaryButton(OnboardingV2Copy.REAL_SHOW, enabled = !busy) {
                if (Permissions.hasUsageAccess(context)) count() else {
                    asked = true
                    context.startActivity(Permissions.usageAccessSettings())
                }
            }
            SecondaryButton(OnboardingV2Copy.REAL_GUESS) { guessing = true }
        },
    ) {
        Title(OnboardingV2Copy.REAL_TITLE)
        Text(OnboardingV2Copy.REAL_BODY, style = NotebookText.body)
        Text(OnboardingV2Copy.REAL_SMALL, style = NotebookText.secondary)
        if (notYet) Text(OnboardingV2Copy.REAL_NOT_YET, style = NotebookText.body, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

@Composable
private fun GuessScreen(stored: Double?, noHistory: Boolean, progressStep: Int?, onGuess: (Double) -> Unit) {
    var hours by rememberSaveable { mutableFloatStateOf(((stored ?: 3.0) * 2).roundToInt().coerceIn(2, 24) / 2f) }
    Question(OnboardingV2Copy.GUESS_TITLE, progressStep, next = true, onNext = { onGuess(hours.toDouble()) }) {
        if (noHistory) Text(OnboardingV2Copy.REAL_NO_HISTORY, style = NotebookText.body)
        val said = OnboardingV2Copy.aDay(hours.toDouble())
        Text(said, style = NotebookText.big)
        Slider(
            value = hours,
            onValueChange = { hours = (it * 2).roundToInt() / 2f },
            valueRange = 1f..12f,
            steps = 21,
            colors = SliderDefaults.colors(
                thumbColor = Ink.primary, activeTrackColor = Ink.primary, inactiveTrackColor = Ink.line,
                activeTickColor = Ink.primary, inactiveTickColor = Ink.line,
            ),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .semantics { contentDescription = OnboardingV2Copy.GUESS_A11Y; stateDescription = said },
        )
    }
}

/** 5. The week's hours, said to be measured or an estimate, the three biggest apps when measured, and the year. */
@Composable
fun YourNumberScreen(number: WeekNumber, top: List<Pair<String, Long>>, progressStep: Int?, onNext: () -> Unit) =
    Question(OnboardingV2Copy.NUMBER_TITLE, progressStep, next = true, onNext = onNext) {
        NotebookCard(Modifier.fillMaxWidth()) {
            Text(OnboardingV2Copy.hours(number.hours), style = NotebookText.big.copy(fontSize = 44.sp, lineHeight = 50.sp))
            Text(if (number.measured) OnboardingV2Copy.MEASURED else OnboardingV2Copy.ESTIMATE, style = NotebookText.secondary)
        }
        if (top.isNotEmpty()) NotebookCard(Modifier.fillMaxWidth()) {
            Label(OnboardingV2Copy.TOP_APPS)
            for ((name, min) in top) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(name, style = NotebookText.body, modifier = Modifier.weight(1f))
                Text(appTime(min), style = NotebookText.body)
            }
        }
        Text(OnboardingV2Copy.daysAYear(number.daysAYear), style = NotebookText.body)
    }

/** 6. */
@Composable
fun WhenLostScreen(pick: WhenLost?, progressStep: Int?, onPick: (WhenLost) -> Unit, onNext: () -> Unit) =
    Question(OnboardingV2Copy.WHEN_TITLE, progressStep, pick != null, onNext) {
        for (w in WhenLost.entries) ChoiceRow(w.label, w == pick) { onPick(w) }
    }

/** 7. [tonight]: the night lock's next start is tonight's (not once tonight's bedtime has passed). */
@Composable
fun QuietHoursScreen(
    bedtime: Int, wake: Int, is24h: Boolean, tonight: Boolean, progressStep: Int?,
    onBedtime: (Int) -> Unit, onWake: (Int) -> Unit, onNext: () -> Unit,
) = Question(OnboardingV2Copy.QUIET_TITLE, progressStep, V2Plan.lengthMin(bedtime, wake) >= 5, onNext) {
    val context = LocalContext.current
    NotebookCard(Modifier.fillMaxWidth()) {
        TimeRow(OnboardingV2Copy.QUIET_BEDTIME, bedtime, is24h) { pickTime(context, bedtime, is24h, onBedtime) }
        TimeRow(OnboardingV2Copy.QUIET_WAKE, wake, is24h) { pickTime(context, wake, is24h, onWake) }
    }
    Text(if (tonight) OnboardingV2Copy.QUIET_TONIGHT else OnboardingV2Copy.QUIET_TOMORROW, style = NotebookText.body)
    Text(OnboardingV2Copy.QUIET_SMALL, style = NotebookText.secondary)
}

/** 8. */
@Composable
fun LaptopTimeScreen(picks: Set<LaptopTime>, progressStep: Int?, onToggle: (LaptopTime) -> Unit, onNext: () -> Unit) =
    Question(OnboardingV2Copy.LAPTOP_TITLE, progressStep, picks.isNotEmpty(), onNext) {
        for (l in LaptopTime.entries) ChoiceRow(l.label, l in picks, multi = l != LaptopTime.No) { onToggle(l) }
    }

/** 9. */
@Composable
fun TriedBeforeScreen(picks: Set<TriedBefore>, progressStep: Int?, onToggle: (TriedBefore) -> Unit, onNext: () -> Unit) =
    Question(OnboardingV2Copy.TRIED_TITLE, progressStep, picks.isNotEmpty(), onNext) {
        Text(OnboardingV2Copy.PICK_ANY, style = NotebookText.secondary)
        for (t in TriedBefore.entries) ChoiceRow(t.label, t in picks, multi = true) { onToggle(t) }
    }

/** 10a. */
@Composable
fun OneLockScreen(laptop: Boolean, showParrot: Boolean, progressStep: Int?, onNext: () -> Unit) =
    Question(OnboardingV2Copy.ONE_LOCK_TITLE, progressStep, next = true, onNext = onNext) {
        Text(if (laptop) OnboardingV2Copy.ONE_LOCK_BODY else OnboardingV2Copy.ONE_LOCK_BODY_PHONE, style = NotebookText.body)
        Text(OnboardingV2Copy.ONE_LOCK_PARROT, style = NotebookText.body)
        if (laptop) LinkedDevicesArt(showParrot, Modifier.fillMaxWidth().padding(top = 24.dp)) else Parrot(showParrot)
    }

/** 10b. The first card starts with what was [tried] before, when that was answered. Both cards are whole without scrolling: smaller words at large text. */
@Composable
fun FollowThroughScreen(tried: TriedBefore?, progressStep: Int?, onNext: () -> Unit) =
    Page(progressStep, fits = 2, tightGap = 12.dp, bottom = { PrimaryButton(Onboarding06Copy.NEXT, onClick = onNext) }) {
        val small = LocalFit.current > 0
        Text(
            OnboardingV2Copy.FOLLOW_TITLE, style = if (small) NotebookText.h1.copy(fontSize = 28.sp, lineHeight = 32.sp) else NotebookText.h1,
            modifier = Modifier.semantics { heading() },
        )
        for ((head, lines) in listOf(
            OnboardingV2Copy.FOLLOW_PAUSE to listOfNotNull(tried?.line, OnboardingV2Copy.FOLLOW_PAUSE_BODY),
            OnboardingV2Copy.FOLLOW_PROGRESS to listOf(OnboardingV2Copy.FOLLOW_PROGRESS_BODY),
        )) NotebookCard(Modifier.fillMaxWidth()) {
            Text(head, style = NotebookText.button, color = Ink.ink)
            for (l in lines) Text(l, style = if (small) NotebookText.body.copy(fontSize = 18.sp, lineHeight = 23.sp) else NotebookText.body)
        }
    }

/** 11. The pause before opening (daily limits' page shows and changes it later). */
@Composable
fun FirstWaitScreen(pick: FirstWait?, progressStep: Int?, onPick: (FirstWait) -> Unit, onNext: () -> Unit) =
    Question(OnboardingV2Copy.WAIT_TITLE, progressStep, pick != null, onNext) {
        for (w in FirstWait.entries) ChoiceRow(w.label, w == pick, detail = w.detail) { onPick(w) }
        Text(OnboardingV2Copy.WAIT_SMALL, style = NotebookText.secondary)
    }

/** 12. [lost] (screen 6) has ticked its schedule already. The picked times become real schedules (OnboardingStore.makePlan). None picked is fine too. */
@Composable
fun AutoLockScreen(
    picks: Set<AutoLock>, lost: WhenLost?, own: List<Schedule>, bedtime: Int, wake: Int, is24h: Boolean, progressStep: Int?,
    onToggle: (AutoLock) -> Unit, onRemoveOwn: (String) -> Unit, onAdd: () -> Unit, onNext: () -> Unit,
) = Question(OnboardingV2Copy.AUTO_TITLE, progressStep, next = true, onNext = onNext) {
    fun times(s: Schedule) = "${PlanText.cap(ScheduleMath.daysLabel(s.days))} · ${ScheduleMath.range(s.startMin, s.endMin, is24h)}"
    Text(OnboardingV2Copy.AUTO_SMALL, style = NotebookText.secondary)
    for (a in AutoLock.offered(picks, lost)) ChoiceRow(a.label, a in picks, detail = times(V2Plan.of(a, bedtime, wake, AutoLock.Night in picks)), multi = true) { onToggle(a) }
    for (s in own) ChoiceRow(OnboardingV2Copy.AUTO_YOURS, selected = true, detail = times(s), multi = true) { onRemoveOwn(s.id) }
    SecondaryButton(OnboardingV2Copy.AUTO_ADD, onClick = onAdd)
}

/** 13. */
@Composable
fun PlanReadyScreen(steps: List<Pair<String, String>>, apps: List<String>, progressStep: Int?, onEditApps: () -> Unit, onNext: () -> Unit) =
    Question(OnboardingV2Copy.PLAN_TITLE, progressStep, next = true, onNext = onNext) {
        Text(OnboardingV2Copy.PLAN_NEXT, style = NotebookText.body)
        NotebookCard(Modifier.fillMaxWidth()) {
            steps.forEachIndexed { i, (head, body) ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                    Box(
                        Modifier.defaultMinSize(32.dp, 32.dp).clip(CardShape).background(Ink.accent).border(2.dp, Ink.ink, CardShape).padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("${i + 1}", style = NotebookText.body) }
                    Column(Modifier.weight(1f)) {
                        Text(head, style = NotebookText.button, color = Ink.ink)
                        Text(body, style = NotebookText.body)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(OnboardingV2Copy.blocking(SessionText.apps(apps)), style = NotebookText.body, modifier = Modifier.weight(1f))
            TextLink(OnboardingV2Copy.PLAN_EDIT, onClick = onEditApps)
        }
    }

/** 14. Held like the lock itself; then a tick, the parrot's happy hop, and on. */
@Composable
fun OfficialScreen(goal: String?, showParrot: Boolean, progressStep: Int?, onNext: () -> Unit) {
    var held by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val reduced = com.lockin.android.ui.LocalMotion.current.reduced
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(held) {
        if (!held) return@LaunchedEffect
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        val hop = if (reduced || !showParrot) 300L
        else Choreo.introMs(com.lockin.android.parrot.ParrotAssets.get(context).sheet, Choreo.act(ParrotMoment.Agreed))
        kotlinx.coroutines.delay(hop)
        onNext()
    }
    Page(progressStep, bottom = { HoldButton(OnboardingV2Copy.OFFICIAL_HOLD, DealCopy.HOLD_MS, OnboardingV2Copy.OFFICIAL_A11Y) { held = true } }) {
        Title(OnboardingV2Copy.OFFICIAL_TITLE)
        Text(OnboardingV2Copy.official(goal), style = NotebookText.body.copy(fontSize = 24.sp, lineHeight = 30.sp))
        Parrot(showParrot, if (held) Choreo.act(ParrotMoment.Agreed) else Act("idle", fidgets = listOf("idle_blink")))
    }
}

/** 18. Create your account, after the paywall (skipped when signed in). "Continue with email" opens the account form. */
@Composable
fun AccountStepScreen(laptop: Boolean, progressStep: Int?, onGoogleDone: () -> Unit, onEmail: () -> Unit, onLater: () -> Unit) = Page(
    progressStep,
    bottom = {
        com.lockin.android.main.ContinueWithGoogle(onGoogleDone)
        com.lockin.android.ui.SecondaryButton(OnboardingV2Copy.ACCOUNT_EMAIL, onClick = onEmail)
        com.lockin.android.ui.TextLink(OnboardingV2Copy.ACCOUNT_LATER, Modifier.fillMaxWidth(), onClick = onLater)
    },
) {
    Text(OnboardingV2Copy.ACCOUNT_TITLE, style = NotebookText.h1, modifier = Modifier.semantics { heading() })
    Text(if (laptop) OnboardingV2Copy.ACCOUNT_WHY else OnboardingV2Copy.ACCOUNT_WHY_PHONE, style = NotebookText.body)
}

/** 18b. Focus with friends, right after Create your account, for signed-in people only. Nothing here has to be done. */
@Composable
fun PackStepScreen(showParrot: Boolean, progressStep: Int?, onInvite: () -> Unit, onAdd: () -> Unit, onNext: () -> Unit) = Page(
    progressStep,
    bottom = {
        com.lockin.android.ui.PrimaryButton(PackCopy.INVITE, onClick = onInvite)
        com.lockin.android.ui.SecondaryButton(PackCopy.ADD, onClick = onAdd)
        com.lockin.android.ui.TextLink(PackCopy.SKIP, Modifier.fillMaxWidth(), onClick = onNext)
    },
) {
    Title(PackCopy.STEP_TITLE)
    Text(PackCopy.STEP_BODY, style = NotebookText.body)
    Parrot(showParrot)
}
