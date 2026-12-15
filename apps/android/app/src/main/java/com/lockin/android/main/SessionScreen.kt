package com.lockin.android.main

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.fillMaxHeight
import com.lockin.android.ui.isWide
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import com.lockin.android.HOLD_MS
import com.lockin.android.parrot.Choreo
import com.lockin.android.parrot.FittedParrot
import com.lockin.android.parrot.Parrot
import com.lockin.android.parrot.ParrotMoment
import com.lockin.android.ui.DashedNote
import com.lockin.android.ui.NotebookCard
import com.lockin.android.ui.PrimaryButton
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lockin.android.LaunchableApps
import com.lockin.android.domain.PickableApp
import com.lockin.android.domain.SessionText
import com.lockin.android.ui.Label
import com.lockin.android.ui.Ring
import com.lockin.android.ui.paperGrid
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.NotebookText

// 11 ─ Session

/**
 * A phone on its side: [ring] on the left, sized to the height it has, and [content] on the right. The right side
 * scrolls only if very large text needs it.
 */
@Composable
private fun WideSession(ring: @Composable (androidx.compose.ui.unit.Dp) -> Unit, scroll: androidx.compose.foundation.ScrollState, content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxSize().paperGrid().safeDrawingPadding().padding(horizontal = 22.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            ring(minOf(maxWidth, maxHeight, 260.dp))
        }
        Column(
            Modifier.weight(1f).verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { content() }
    }
}

/**
 * "need a break?": a small link at the foot of the session. It opens the confirm sheet, which says what a bail-out
 * costs in plain words and holds the dashed hold button. The sheet comes back after a rotation; a hold does not.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun NeedABreak(
    onBail: () -> Unit,
    confirmState: androidx.compose.runtime.MutableState<Boolean>,
    left: Int,
    warning: String?,
    align: Alignment,
    showParrot: Boolean,
) {
    var confirm by confirmState
    Box(Modifier.fillMaxWidth(), contentAlignment = align) {
        com.lockin.android.ui.TextLink(SessionText.NEED_A_BREAK, onClick = { confirm = true })
    }
    if (!confirm) return
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = { confirm = false },
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Ink.card,
        // Material's handle is 32 dp wide; 8 dp each side (outside the pill, so it looks the same) makes its tap
        // target 48 × 48 dp.
        dragHandle = { androidx.compose.material3.BottomSheetDefaults.DragHandle(Modifier.padding(horizontal = 8.dp)) },
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    SessionText.BREAK_TITLE,
                    style = NotebookText.h1.copy(fontSize = 28.sp, lineHeight = 32.sp),
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                // It doesn't want you to go.
                if (showParrot) Parrot(Choreo.act(ParrotMoment.BailSheet), scale = 0.45f)
            }
            Text(SessionText.breakSheet(left), style = NotebookText.body)
            Text(SessionText.BREAK_RULES, style = NotebookText.secondary)
            // A bail-out that goes to the account: said before the hold.
            if (warning != null) Text(warning, style = NotebookText.secondary)
            HoldToBailOut(onBail = { confirm = false; onBail() })
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                com.lockin.android.ui.TextLink(SessionText.KEEP_GOING, onClick = { confirm = false })
            }
        }
    }
}

/**
 * The dashed "hold to take a break" button: holding fills it over [HOLD_MS], letting go early empties it. The hold has an
 * accessible alternative: a custom action "take a break" (this button only shows in the confirm sheet, so it was asked).
 */
@Composable
private fun HoldToBailOut(onBail: () -> Unit) {
    var progress by remember { mutableFloatStateOf(0f) }
    // The hold lives only as long as this screen: a rotation drops it (the job is cancelled with the composition) and
    // it starts again from empty. Never completed by a rotation. The confirm sheet does come back.
    val scope = rememberCoroutineScope()
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(CircleShape)
            .background(Ink.card)
            .drawBehind {
                drawRect(Ink.orange.copy(alpha = 0.45f), size = size.copy(width = size.width * progress))
                val w = 2.5.dp.toPx()
                drawRoundRect(
                    Ink.ink,
                    topLeft = Offset(w / 2, w / 2),
                    size = Size(size.width - w, size.height - w),
                    cornerRadius = CornerRadius(size.height / 2),
                    style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 7.dp.toPx()))),
                )
            }
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    val hold = scope.launch {
                        val start = withFrameMillis { it }
                        while (progress < 1f) withFrameMillis { t -> progress = ((t - start) / HOLD_MS.toFloat()).coerceAtMost(1f) }
                        onBail()
                    }
                    tryAwaitRelease()
                    hold.cancel()
                    progress = 0f
                })
            }
            .semantics {
                role = Role.Button
                customActions = listOf(CustomAccessibilityAction("Take a break") { onBail(); true })
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(SessionText.HOLD_BREAK, style = NotebookText.button, color = Ink.ink)
    }
}

/** "‹ Back to app": the session keeps running; the tabs show it in a bar at the top. */
@Composable
internal fun BackToApp(onBack: () -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        Box(
            Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onBack).padding(end = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text("‹ Back to app", style = NotebookText.body.copy(color = Ink.label))
        }
    }
}

// 12 ─ Bail-out fuse

/**
 * The fuse: the orange ring, "Keep going" right under it (in view at any text size), and two short lines. The rules
 * (what doesn't count, keeping today's break) were said in the confirm sheet before the hold.
 */
@Composable
fun FuseScreen(
    fuseMs: Long,
    endsInMs: Long,
    showParrot: Boolean,
    onKeepGoing: () -> Unit,
    onBack: (() -> Unit)? = null,
    /** The fuse is on the account: the rules hold bailoutEnd, so this replaces "keep going". */
    sharedNote: String? = null,
) {
    val short = shortScreen()
    val scroll = rememberScrollState()
    val ring = @Composable { size: androidx.compose.ui.unit.Dp ->
        Ring(
            fraction = endsInMs.toFloat() / fuseMs.coerceAtLeast(1),
            color = Ink.orange,
            modifier = Modifier.size(size).semantics(mergeDescendants = true) { contentDescription = SessionText.fuseLabel(endsInMs) },
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(SessionText.countdown(endsInMs), style = NotebookText.big, textAlign = TextAlign.Center)
                Text("Until it ends", style = NotebookText.body, textAlign = TextAlign.Center)
            }
        }
    }
    val action = @Composable { center: Boolean ->
        val align = if (center) TextAlign.Center else TextAlign.Start
        if (sharedNote != null) {
            // On the account: the rules hold bailoutEnd, so there's no honest "keep going" to offer.
            Text(sharedNote, style = NotebookText.secondary, textAlign = align)
        } else {
            PrimaryButton(SessionText.KEEP_GOING, onClick = onKeepGoing)
        }
        Text(
            SessionText.appsOpenIn(endsInMs),
            style = NotebookText.body,
            textAlign = align,
            modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        )
        Text(SessionText.FUSE_STILL_THERE, style = NotebookText.secondary, textAlign = align, modifier = Modifier.fillMaxWidth())
    }
    if (isWide()) {
        WideSession(ring = { size -> ring(size) }, scroll = scroll) {
            if (onBack != null) BackToApp(onBack)
            Label("Taking a break", Modifier.fillMaxWidth().semantics { heading() })
            action(false)
        }
        return
    }
    Column(
        Modifier
            .fillMaxSize()
            .paperGrid()
            .safeDrawingPadding()
            .verticalScroll(scroll)
            .padding(horizontal = 22.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(if (short) 12.dp else 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (onBack != null) BackToApp(onBack)
        Label("Taking a break", Modifier.fillMaxWidth().semantics { heading() })
        if (short) {
            // Short screen or large text: a smaller ring, the parrot beside it only if it fits whole.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
                // 204dp: at 1.3 the "until it ends" line still clears the ring's inner edge.
                ring(204.dp)
                if (showParrot) FittedParrot(Choreo.act(ParrotMoment.Fuse), maxScale = 0.5f)
            }
        } else {
            ring(240.dp)
        }
        action(true)
        if (showParrot && !short) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { Parrot(Choreo.act(ParrotMoment.Fuse), bleedEnd = 22.dp) }
    }
}

/** The height the full session layout (260 ring, the big parrot, the link at the foot) needs to show whole. */

/**
 * Under 720dp tall (a 360×640 phone), or large text (Android's 1.3 and up) that makes the screen short: the compact
 * layout that keeps the hold in view.
 */
@Composable
internal fun shortScreen(): Boolean =
    androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 720 ||
        androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.3f
