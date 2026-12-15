package com.lockin.android.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.lockin.android.cloud.DeviceLinks
import com.lockin.android.domain.SessionCopy06
import com.lockin.android.domain.SessionText
import com.lockin.android.parrot.Choreo
import com.lockin.android.parrot.LWhite
import com.lockin.android.parrot.ParrotMoment
import com.lockin.android.ui.DeviceRow
import com.lockin.android.ui.Ring
import com.lockin.android.ui.isWide
import com.lockin.android.ui.paperGrid
import com.lockin.android.ui.theme.NotebookText

/**
 * 0.6 session (docs/redesign/0.6-REDESIGN.md, "Session"): the ring with the time and "until 10:12 am", L.White asleep
 * on top of it (it flies in right after "Lock in"), the why, the device row with the device status flag on, and the
 * break as one quiet link. The break sheet and its hold are the pre-0.6 ones.
 */
@Composable
fun Session06Screen(
    lengthMs: Long,
    remainingMs: Long,
    endsAt: String,
    bailOutsLeft: Int,
    showParrot: Boolean,
    refusal: String?,
    onBail: () -> Unit,
    onBack: (() -> Unit)? = null,
    note: String? = null,
    bailWarning: String? = null,
    rideOut: String? = null,
    /** "for study"; null with no why. */
    whyLine: String? = null,
    /** RingStart right after "Lock in" (Choreo.session06), CameBack after "keep going", else Session. */
    parrot: ParrotMoment = ParrotMoment.Session,
    /** Null with the device status flag off: no device row. */
    laptop: DeviceLinks.Laptop? = null,
) {
    val moment = rememberSaveable { parrot }
    val act = Choreo.act(moment)
    val confirm = rememberSaveable { mutableStateOf(false) }
    val short = shortScreen()

    // The ring with L.White on top: the bird's feet sit on the ring's top edge.
    val ringWithBird = @Composable { ringSize: Dp ->
        val birdScale = if (short) 0.55f else 0.7f
        // Sleeping on the ring: his feet exactly on its outer edge (3 dp inside the ring's box), centred over it.
        val stand = com.lockin.android.parrot.lwhiteStand(scale = birdScale, row = act.base)
        val feet = stand.feetY - RING_EDGE
        Box(contentAlignment = Alignment.TopCenter) {
            Ring(
                fraction = remainingMs.toFloat() / lengthMs.coerceAtLeast(1),
                modifier = Modifier
                    .padding(top = if (showParrot) feet else 0.dp)
                    .size(ringSize)
                    .semantics(mergeDescendants = true) { contentDescription = SessionText.minutesLeft(remainingMs) },
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(SessionText.countdown(remainingMs), style = NotebookText.big, textAlign = TextAlign.Center)
                    Text(
                        SessionCopy06.until(endsAt),
                        style = NotebookText.secondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            if (showParrot) LWhite(
                act,
                screen = "session",
                perched = false,
                modifier = Modifier.offset(x = stand.width / 2 - stand.feetX),
                scale = birdScale,
                // Flies in from low on the left, over the time, onto the ring.
                flyFrom = if (moment == ParrotMoment.RingStart) DpOffset((-220).dp, 320.dp) else null,
            )
        }
    }
    val lines = @Composable { align: TextAlign ->
        if (whyLine != null) Text(whyLine, style = NotebookText.body, textAlign = align, modifier = Modifier.fillMaxWidth())
        if (note != null) Text(note, style = NotebookText.secondary, textAlign = align, modifier = Modifier.fillMaxWidth())
    }
    val foot = @Composable { align: Alignment ->
        if (laptop != null) DeviceRow(laptop, locked = true)
        if (rideOut != null) {
            Text(rideOut, style = NotebookText.body, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite })
        } else {
            NeedABreak(onBail, confirm, bailOutsLeft, bailWarning, align, showParrot)
        }
        if (refusal != null) {
            Text(refusal, style = NotebookText.body, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite })
        }
    }

    if (isWide()) {
        Row(
            Modifier.fillMaxSize().paperGrid().safeDrawingPadding().padding(horizontal = 22.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                ringWithBird(minOf(maxWidth, maxHeight - 90.dp, 240.dp).coerceAtLeast(120.dp))
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onBack != null) BackToApp(onBack)
                lines(TextAlign.Start)
                foot(Alignment.CenterStart)
            }
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize().paperGrid().safeDrawingPadding()) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(horizontal = 22.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (short) 10.dp else 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (onBack != null) BackToApp(onBack)
            Spacer(Modifier.weight(1f))
            ringWithBird(if (short) 210.dp else 250.dp)
            lines(TextAlign.Center)
            Spacer(Modifier.weight(1f))
            foot(Alignment.Center)
        }
    }
}

/** The ring's outer edge sits this far inside its box (Components.Ring: the stroke's inset, less half the stroke). */
private val RING_EDGE = 3.dp
