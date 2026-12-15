package com.lockin.android.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lockin.android.domain.FinishCopy06
import com.lockin.android.domain.FinishKind
import com.lockin.android.parrot.Act
import com.lockin.android.parrot.Choreo
import com.lockin.android.parrot.LWhite
import com.lockin.android.parrot.ParrotMoment
import com.lockin.android.ui.PrimaryButton
import com.lockin.android.ui.TextLink
import com.lockin.android.ui.arrive
import com.lockin.android.ui.paperGrid
import com.lockin.android.ui.theme.NotebookText

/**
 * 0.6 finish (docs/redesign/0.6-REDESIGN.md, "Finish"). Completed: L.White wakes, hops and flies back; "Locked in.",
 * "25 minutes for study", the devices line (device status on: "Locked in on 2 devices", or plainly "Phone only" with
 * a quiet "Connect your laptop"), the streak with L.White's name, "Same time tomorrow?" and a quiet Done. After a
 * break: one calm line, L.White droopy. Stopped early: the minutes that still count.
 */
@Composable
fun Finish06Screen(
    kind: FinishKind,
    minutes: Long,
    why: String?,
    /** Device status off: null, no devices line. */
    devices: Int?,
    /** Days in a row, shown from 2. */
    streakDays: Int,
    showParrot: Boolean,
    showBackup: Boolean,
    onBackUp: () -> Unit,
    onConnect: () -> Unit,
    onDone: () -> Unit,
    sameTime: String? = null,
    onSameTime: (Set<Int>) -> Unit = {},
) {
    val completed = kind == FinishKind.Completed
    Column(
        Modifier.fillMaxSize().paperGrid().safeDrawingPadding().padding(horizontal = 22.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Column(
            Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()).arrive(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (showParrot) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                LWhite(
                    when (kind) {
                        FinishKind.Completed -> Choreo.act(ParrotMoment.Finish)
                        FinishKind.NotCounted -> Choreo.act(ParrotMoment.AfterBreak)
                        is FinishKind.StoppedEarly -> Act("idle")
                    },
                    screen = "finish",
                    scale = 0.9f,
                )
            }
            when (kind) {
                FinishKind.Completed -> {
                    Text(FinishCopy06.LOCKED_IN, style = NotebookText.h1, modifier = Modifier.semantics { heading() })
                    val shown = com.lockin.android.ui.countUp(minutes)
                    Text(
                        FinishCopy06.minutesFor(shown, why),
                        style = NotebookText.big.copy(fontSize = 40.sp, lineHeight = 44.sp),
                        modifier = Modifier.semantics { contentDescription = FinishCopy06.minutesFor(minutes, why) },
                    )
                    if (devices != null) {
                        Text(FinishCopy06.devices(devices), style = NotebookText.body)
                        // No guilt: one quiet way to add the laptop next time.
                        if (devices <= 1) TextLink(FinishCopy06.CONNECT, Modifier.padding(start = 0.dp), onClick = onConnect)
                    }
                    if (streakDays >= 2) Text(FinishCopy06.streak(streakDays), style = NotebookText.secondary)
                }
                FinishKind.NotCounted -> Text(FinishCopy06.NOT_COUNTED, style = NotebookText.h1, modifier = Modifier.semantics { heading() })
                is FinishKind.StoppedEarly -> Text(FinishCopy06.stoppedEarly(kind.countedMinutes), style = NotebookText.h1, modifier = Modifier.semantics { heading() })
            }
        }
        Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (completed && sameTime != null) {
                SameTimeOffer(sameTime, onSameTime)
                TextLink(FinishCopy06.DONE, Modifier.fillMaxWidth(), onClick = onDone)
            } else {
                PrimaryButton(FinishCopy06.DONE, onClick = onDone)
            }
            if (showBackup) BackupLine(onBackUp)
        }
    }
}
