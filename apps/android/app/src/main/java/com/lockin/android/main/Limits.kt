package com.lockin.android.main

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.lockin.android.domain.GroupKind
import com.lockin.android.domain.LimitRule
import com.lockin.android.domain.LimitStatus
import com.lockin.android.domain.PauseRules
import com.lockin.android.domain.Schedule
import com.lockin.android.domain.ScheduleMath
import com.lockin.android.domain.TodayModel
import com.lockin.android.domain.TodayView
import com.lockin.android.domain.WeekRecap
import com.lockin.android.onboarding.AppPicker
import com.lockin.android.ui.Chip
import com.lockin.android.ui.DashedNote
import com.lockin.android.ui.Label
import com.lockin.android.ui.NotebookCard
import com.lockin.android.ui.PrimaryButton
import com.lockin.android.ui.SecondaryButton
import com.lockin.android.ui.TextLink
import com.lockin.android.ui.paperGrid
import com.lockin.android.ui.theme.NotebookText

// ─ Limits & pause

/** One row on the limits screen: an app or a group, with what's set today and from tomorrow. */
data class LimitItem(val target: String, val name: String, val today: LimitRule?, val tomorrow: LimitRule?, val pauseS: Int?, val detail: String? = null)

/** Pick apps: a group's members, or an app to give a limit or a pause. */
@Composable
fun AppChooserScreen(
    title: String,
    note: String,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onDone: () -> Unit,
    canToggle: (String) -> Boolean = { true },
) {
    Column(Modifier.fillMaxSize().paperGrid().safeDrawingPadding().padding(horizontal = 22.dp, vertical = 16.dp)) {
        AppPicker(
            selected, onToggle, Modifier.weight(1f), canToggle,
            header = {
                Text(title, style = NotebookText.h1, modifier = Modifier.semantics { heading() })
                Text(note, style = NotebookText.secondary)
                Spacer(Modifier.height(12.dp))
            },
            footer = {
                Spacer(Modifier.height(8.dp))
                PrimaryButton("Done", onClick = onDone)
            },
        )
    }
}

// ─ Schedules

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScheduleEditScreen(
    schedule: Schedule?,
    is24h: Boolean,
    onSave: (Schedule) -> Unit,
    onDelete: (() -> Unit)?,
    inSession: Boolean = false,
) = SettingsPage(if (schedule == null) "New schedule" else "Schedule") {
    val context = LocalContext.current
    var days by rememberSaveable { mutableStateOf((schedule?.days ?: setOf(1, 2, 3, 4, 5)).toList()) }
    var start by rememberSaveable { mutableIntStateOf(schedule?.startMin ?: 9 * 60) }
    var end by rememberSaveable { mutableIntStateOf(schedule?.endMin ?: 10 * 60) }
    NotebookCard(Modifier.fillMaxWidth()) {
        Label("Days")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (d in 1..7) {
                Chip(ScheduleMath.dayName(java.time.DayOfWeek.of(d)), d in days) { days = if (d in days) days - d else days + d }
            }
        }
    }
    NotebookCard(Modifier.fillMaxWidth()) {
        TimeRow("starts", start, is24h) { pickTime(context, start, is24h) { start = it } }
        TimeRow("ends", end, is24h) { pickTime(context, end, is24h) { end = it } }
        if (end <= start && end != start) Text("Ends the next day", style = NotebookText.secondary)
        val length = ((end - start + 24 * 60) % (24 * 60))
        if (length in 1..4) Text("A session needs at least 5 minutes", style = NotebookText.secondary)
    }
    val length = ((end - start + 24 * 60) % (24 * 60))
    val candidate = Schedule(schedule?.id ?: java.util.UUID.randomUUID().toString(), days.toSet(), start, end, schedule?.enabled ?: true)
    // During a session a schedule can grow (more days, earlier start, later end), not shrink or move.
    val sessionOk = !inSession || com.lockin.android.domain.SessionEdits.scheduleEdit(schedule, candidate)
    PrimaryButton("Save", enabled = days.isNotEmpty() && length >= 5 && sessionOk) { onSave(candidate) }
    if (!sessionOk) Text("Blocks less than before. ${com.lockin.android.domain.SessionEdits.LATER}.", style = NotebookText.secondary)
    if (onDelete != null) {
        if (inSession) Text("Delete this schedule · ${com.lockin.android.domain.SessionEdits.LATER}", style = NotebookText.secondary)
        else TextLink("Delete this schedule", onClick = onDelete)
    }
}

@Composable
internal fun TimeRow(label: String, minute: Int, is24h: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "change", onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = NotebookText.body, modifier = Modifier.weight(1f))
        Text(ScheduleMath.clock(minute, is24h), style = NotebookText.body)
    }
}

internal fun pickTime(context: android.content.Context, minute: Int, is24h: Boolean, onPick: (Int) -> Unit) {
    android.app.TimePickerDialog(context, { _, h, m -> onPick(h * 60 + m) }, minute / 60, minute % 60, is24h).show()
}

// ─ The weekly recap

@Composable
fun RecapScreen(r: WeekRecap, onDone: () -> Unit) = SettingsPage("Your week") {
    Text(com.lockin.android.domain.Recap.dates(r.weekStart), style = NotebookText.secondary)
    NotebookCard(Modifier.fillMaxWidth()) {
        Text("${r.focusedMin} min focused", style = NotebookText.big)
        Text("${r.sessions} ${if (r.sessions == 1) "session" else "sessions"}, ${r.completed} done", style = NotebookText.body)
    }
    if (r.kept.isNotEmpty()) NotebookCard(Modifier.fillMaxWidth()) { for (line in r.kept) Text(line, style = NotebookText.body) }
    NotebookCard(Modifier.fillMaxWidth()) {
        Text("Limits kept: ${r.limitsKept}", style = NotebookText.body)
        Text("Limits broken: ${r.limitsBroken}", style = NotebookText.body)
        Text("Pauses won: ${r.pausesWon}", style = NotebookText.body)
    }
    if (r.empty) Text("A quiet week. This week's a fresh page.", style = NotebookText.secondary)
    PrimaryButton("Done", onClick = onDone)
}

/** The groups as limits-screen rows. */
fun groupItems(
    members: Map<GroupKind, Set<String>>,
    today: Map<String, LimitRule>,
    tomorrow: Map<String, LimitRule>,
): List<LimitItem> = GroupKind.entries.map { k ->
    val t = com.lockin.android.domain.Groups.target(k)
    LimitItem(t, k.label, today[t], tomorrow[t], null, "${members[k]?.size ?: 0} apps")
}
