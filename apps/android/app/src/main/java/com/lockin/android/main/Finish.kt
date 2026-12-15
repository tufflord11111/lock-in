package com.lockin.android.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lockin.android.domain.FinishA
import com.lockin.android.domain.FinishCopy
import com.lockin.android.domain.SameTime
import com.lockin.android.ui.arrive
import com.lockin.android.ui.pop
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.CardShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import com.lockin.android.domain.FinishKind
import com.lockin.android.domain.GoalCelebration
import com.lockin.android.ui.NotebookCard
import com.lockin.android.ui.PrimaryButton
import com.lockin.android.ui.SecondaryButton
import com.lockin.android.ui.StarSticker
import com.lockin.android.ui.isWide
import com.lockin.android.ui.SunSticker
import com.lockin.android.ui.paperGrid
import com.lockin.android.ui.theme.NotebookText

@Composable
private fun FinishPage(
    side: (@Composable () -> Unit)? = null,
    /** Pinned under the page, never scrolled away: the buttons and the backup line. */
    bottom: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    // A short entry: the screen settles first, then (completed, 2nd session on) Play may show its review card.
    // The content scrolls on its own; [bottom] sits right under it when it fits, at the foot of the screen when not.
    val main: @Composable androidx.compose.foundation.layout.ColumnScope.(Arrangement.Vertical) -> Unit = { gap ->
        Column(
            Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()).arrive(),
            verticalArrangement = gap,
        ) { content() }
        if (bottom != null) {
            Column(Modifier.fillMaxWidth().padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { bottom() }
        }
    }
    if (side == null) {
        Column(
            Modifier
                .fillMaxSize()
                .paperGrid()
                .safeDrawingPadding()
                .padding(horizontal = 22.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.Center,
        ) { main(Arrangement.spacedBy(14.dp)) }
        return
    }
    // Landscape: the headline, the minutes and the buttons on the left, so Done never needs a scroll; the rest right.
    Row(
        Modifier.fillMaxSize().paperGrid().safeDrawingPadding().padding(horizontal = 22.dp, vertical = 12.dp).arrive(),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
            main(Arrangement.spacedBy(10.dp))
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { side() }
    }
}

/** "Back up your sessions · sign in": the link is the only tap target. */
// A flow row: when large text leaves no room, "sign in" moves to its own line whole, never squeezed letter by letter.
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun BackupLine(onSignIn: () -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(FinishA.BACKUP + " ·", style = NotebookText.secondary)
        com.lockin.android.ui.TextLink(FinishA.SIGN_IN, onClick = onSignIn)
    }
}

/** "Same time tomorrow?", then two chips: weekdays or every day. */
@Composable
internal fun SameTimeOffer(detail: String, onPick: (Set<Int>) -> Unit) {
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    if (!open) {
        PrimaryButton(FinishA.SAME_TIME, onClick = { open = true })
        return
    }
    NotebookCard(Modifier.fillMaxWidth().arrive()) {
        Text("${FinishA.SAME_TIME} $detail", style = NotebookText.body)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            com.lockin.android.ui.Chip(FinishA.WEEKDAYS, selected = false) { onPick(SameTime.WEEKDAYS) }
            com.lockin.android.ui.Chip(FinishA.EVERY_DAY, selected = false) { onPick(SameTime.EVERY_DAY) }
        }
    }
}

/** After the finish screen of the session that reached the weekly goal, once per week. */
@Composable
fun GoalScreen(sessions: Int, showParrot: Boolean, onDone: () -> Unit) = FinishPage {
    // Whole on screen, branch and all: as big as fits the column, never past its edge (it used to bleed 22 dp).
    if (showParrot) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        com.lockin.android.parrot.FittedParrot(com.lockin.android.parrot.Act("happy"), maxScale = 1f)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(GoalCelebration.copy(sessions), style = NotebookText.h1, modifier = Modifier.weight(1f).semantics { heading() })
        SunSticker(width = 52.dp)
    }
    PrimaryButton(FinishCopy.DONE, onClick = onDone)
}
