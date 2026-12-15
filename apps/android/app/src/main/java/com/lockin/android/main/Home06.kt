package com.lockin.android.main

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lockin.android.cloud.DeviceLinks
import com.lockin.android.domain.FocusLengths
import com.lockin.android.domain.HomeCopy06
import com.lockin.android.domain.SessionLength
import com.lockin.android.parrot.HomeParrot
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onLongClick
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.lockin.android.ui.DeviceRow
import com.lockin.android.ui.PrimaryButton
import com.lockin.android.ui.TextLink
import com.lockin.android.ui.isWide
import com.lockin.android.ui.pressScale
import com.lockin.android.ui.theme.CardBorder
import com.lockin.android.ui.theme.CardShape
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.NotebookText

/**
 * 0.6 Home (docs/redesign/0.6-REDESIGN.md, "Home"): the parrot, the lengths, one "Hold to lock in" button and, with the device
 * status flag on, the device row. The lengths are four boxes over the button.
 */
@Composable
fun Home06Screen(
    /** By the clock: "Good evening" (Greeting.now). */
    greeting: String,
    profile: Profile,
    /** The photo, top right: the You page. */
    onYou: () -> Unit,
    lengths: List<SessionLength>,
    minutes: Int,
    showParrot: Boolean,
    onMinutes: (Int) -> Unit,
    onStart: () -> Unit,
    /** No apps picked yet: Lock in waits, and one link opens the picker. */
    canStart: Boolean,
    onPickApps: () -> Unit,
    inSession: Boolean = false,
    /** The streak line, once per milestone (HomeCopy06.streak); null otherwise. */
    streakLine: String? = null,
    /** Null with the device status flag off: no device row. */
    laptop: DeviceLinks.Laptop? = null,
    onLaptop: (() -> Unit)? = null,
    /** The free-week reminder card, as before. */
    trialCard: (@Composable () -> Unit)? = null,
    /** The one-time phone-maker nudge (HomeGates06.makerNudge): open phone settings, or put it off. Null: not shown. */
    nudge: PhoneNudge? = null,
    /** What L.White says now (ParrotLines), until [onSaid]. */
    line: String? = null,
    onSaid: () -> Unit = {},
) {
    var customOpen by rememberSaveable { mutableStateOf(false) }
    val wide = isWide()
    // Upright, the middle uses the whole width (he walks along it); its words keep to the page's sides.
    val side = if (wide) 0.dp else 22.dp

    val header = @Composable {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(greeting, style = NotebookText.h1.copy(fontSize = 26.sp, lineHeight = 30.sp), modifier = Modifier.weight(1f).semantics { heading() })
            ProfileButton(profile, onYou)
        }
    }
    val middle = @Composable { room: androidx.compose.ui.unit.Dp ->
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (showParrot) Box(Modifier.testTag(FocusHome.PARROT_TAG)) {
                // L.White: tap for a hop, long-press to pet, drag it anywhere (remembered for Home).
                HomeParrot(
                    line, onSaid,
                    remember { com.lockin.android.parrot.Act("idle", fidgets = FocusHero.FIDGETS, fidgetEveryMs = FocusHero.FIDGET_EVERY_MS) },
                    room,
                )
            }
            if (streakLine != null) {
                Text(
                    streakLine,
                    style = NotebookText.body,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = side).clip(CardShape).background(Ink.accent).padding(horizontal = 14.dp, vertical = 8.dp),
                )
            } else if (!inSession && !showParrot) {
                Text(HomeCopy06.READY, style = NotebookText.h1.copy(fontSize = 28.sp, lineHeight = 32.sp), textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = side))
            }
            // In the part that scrolls, so the pinned button stays whole at any text size.
            if (nudge != null) Box(Modifier.padding(horizontal = side)) { PhoneNudgeCard(nudge) }
        }
    }
    val bottom = @Composable {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (inSession) {
                PrimaryButton(HomeCopy06.BACK_TO_SESSION, onClick = onStart)
            } else {
                // 15 · 25 · 50 · +: a tap picks it. A length picked behind the + shows in the + box.
                Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (l in lengths) LengthBox("${l.minutes}", selected = l.minutes == minutes, Modifier.weight(1f), "${l.minutes} minutes") { onMinutes(l.minutes) }
                    val custom = lengths.none { it.minutes == minutes }
                    LengthBox(if (custom) "$minutes" else "+", selected = custom, Modifier.weight(1f), if (custom) "$minutes minutes, ${HomeCopy06.CUSTOM_A11Y}" else HomeCopy06.CUSTOM_A11Y) { customOpen = true }
                }
                HoldToLockIn(minutes, enabled = canStart, onStart = onStart)
                if (!canStart) TextLink(HomeCopy06.PICK_APPS, onClick = onPickApps)
            }
            if (laptop != null) DeviceRow(laptop, Modifier.padding(top = 6.dp), locked = inSession, onLaptop = onLaptop)
            trialCard?.invoke()
        }
    }

    if (customOpen) {
        CustomLengthDialog(
            start = FocusLengths.customStart(minutes, false),
            onSet = {
                customOpen = false
                onMinutes(it)
            },
            onCancel = { customOpen = false },
        )
    }

    if (wide) {
        // On its side: the parrot on the left, the button and the devices on the right, each whole.
        Row(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                val room = maxHeight - 60.dp
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    header()
                    middle(room)
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
                bottom()
            }
        }
        return
    }
    // Upright: the middle scrolls if it must; the button and the devices stay pinned at the bottom.
    Column(Modifier.fillMaxSize().padding(vertical = 12.dp)) {
        Box(Modifier.padding(horizontal = 22.dp)) { header() }
        // L.White may be dragged anywhere in this part (it clips him), never over the header or the button.
        val parrotArea = remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { parrotArea.value = it.boundsInWindow() }) {
            val room = maxHeight
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
                CompositionLocalProvider(com.lockin.android.parrot.LocalParrotArea provides parrotArea) { middle(room) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.padding(horizontal = 22.dp)) { bottom() }
    }
}

/** How long the main button must be held to start a session. */
const val HOLD_TO_START_MS = 1_500L

/** What the phone-maker nudge's two links do. Either one ends it. */
class PhoneNudge(val onOpen: () -> Unit, val onLater: () -> Unit)

@Composable
private fun PhoneNudgeCard(nudge: PhoneNudge) {
    com.lockin.android.ui.NotebookCard(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Text(HomeCopy06.NUDGE_TITLE, style = NotebookText.body, modifier = Modifier.semantics { heading() })
        Text("${HomeCopy06.NUDGE_BODY} ${HomeCopy06.NUDGE_SMALL}", style = NotebookText.secondary)
        // Two links, not a second button: Home's one button is Lock in.
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextLink(HomeCopy06.NUDGE_OPEN, Modifier.weight(1f), onClick = nudge.onOpen)
            TextLink(HomeCopy06.NUDGE_LATER, onClick = nudge.onLater)
        }
    }
}

/**
 * "Hold to lock in": held about 1.5 s, a ring fills and [onStart] runs with a haptic tick; let go early and nothing
 * happens. TalkBack: double-tap and hold, a long-click action. Home and the first session use this one button.
 */
@Composable
fun HoldToLockIn(minutes: Int, enabled: Boolean, onStart: () -> Unit) {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val press = remember { MutableInteractionSource() }
    val progress = remember { androidx.compose.animation.core.Animatable(0f) }
    val text = if (enabled) Ink.onPrimary else Ink.secondary
    val start = {
        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
        onStart()
    }
    Row(
        Modifier
            .pressScale(press)
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(CircleShape)
            .background(if (enabled) Ink.primary else Ink.line)
            .border(CardBorder, if (enabled) Ink.ink else Ink.secondary, CircleShape)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(onPress = { offset ->
                    val p = androidx.compose.foundation.interaction.PressInteraction.Press(offset)
                    press.tryEmit(p)
                    val hold = scope.launch {
                        progress.snapTo(0f)
                        progress.animateTo(1f, androidx.compose.animation.core.tween(HOLD_TO_START_MS.toInt(), easing = androidx.compose.animation.core.LinearEasing))
                        start()
                    }
                    tryAwaitRelease()
                    press.tryEmit(androidx.compose.foundation.interaction.PressInteraction.Release(p))
                    if (progress.value < 1f) {
                        hold.cancel()
                        scope.launch { progress.animateTo(0f, androidx.compose.animation.core.tween(150)) }
                    } else {
                        scope.launch { progress.snapTo(0f) }
                    }
                })
            }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = HomeCopy06.HOLD_LOCK_IN
                if (enabled) onLongClick(label = HomeCopy06.holdA11y(minutes)) { start(); true } else disabled()
            }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        // The ring: an empty circle that fills clockwise while held.
        androidx.compose.foundation.Canvas(Modifier.size(22.dp)) {
            val stroke = 3.dp.toPx()
            val inset = stroke / 2
            val arc = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
            val at = androidx.compose.ui.geometry.Offset(inset, inset)
            drawArc(text.copy(alpha = 0.35f), 0f, 360f, false, at, arc, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
            drawArc(text, -90f, 360f * progress.value, false, at, arc, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }
        Spacer(Modifier.size(10.dp))
        Text(HomeCopy06.HOLD_LOCK_IN, style = NotebookText.button, color = text)
    }
}
