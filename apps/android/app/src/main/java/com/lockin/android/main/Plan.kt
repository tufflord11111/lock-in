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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.lockin.android.domain.FreeCopy
import com.lockin.android.domain.LimitChoice
import com.lockin.android.domain.LimitStatus
import com.lockin.android.domain.PauseRules
import com.lockin.android.domain.PlanText
import com.lockin.android.domain.Schedule
import com.lockin.android.domain.ScheduleMath
import com.lockin.android.domain.SessionEdits
import com.lockin.android.domain.TodayCopy
import com.lockin.android.domain.TodayPlan
import com.lockin.android.onboarding.AppPicker
import com.lockin.android.ui.Chip
import com.lockin.android.ui.Label
import com.lockin.android.ui.NotebookCard
import com.lockin.android.ui.NotebookField
import com.lockin.android.ui.PrimaryButton
import com.lockin.android.ui.SecondaryButton
import com.lockin.android.ui.SmallButton
import com.lockin.android.ui.TextLink
import com.lockin.android.ui.paperGrid
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.NotebookText

// Plan (tab 2): every rule in one place. Session blocking is set here, in "Blocked during sessions", and nowhere else.

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlanScreen(
    blockedLabels: List<String>,
    onBlocklist: () -> Unit,
    schedules: List<Schedule>,
    is24h: Boolean,
    canExact: Boolean,
    onSchedule: (String?) -> Unit,
    onToggleSchedule: (String, Boolean) -> Unit,
    onAllowExact: () -> Unit,
    groups: List<LimitItem>,
    groupSize: (String) -> Int,
    apps: List<LimitItem>,
    canWatch: Boolean,
    browserTip: String?,
    onLimit: (String) -> Unit,
    onGroupApps: (String) -> Unit,
    onAddApp: () -> Unit,
    onPermissions: () -> Unit,
    inSession: Boolean = false,
    /** The free version: schedules and limits are kept and marked "Paused — Pro"; a tap opens the upgrade sheet. */
    free: Boolean = false,
    /** The free version with more apps than it blocks (FreeCopy.appsNote). */
    appsNote: String? = null,
    /** Today's schedules, in order (TodayPlan.rows). */
    today: List<TodayPlan.Row> = emptyList(),
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Plan", style = NotebookText.h1, modifier = Modifier.semantics { heading() })

        // 0. Today, and the way to add to it
        NotebookCard(Modifier.fillMaxWidth()) {
            CardTitle(TodayCopy.TITLE)
            if (today.isEmpty()) Text(TodayCopy.NONE, style = NotebookText.secondary)
            else Column {
                today.forEachIndexed { i, row -> TodayRow(row, first = i == 0, last = i == today.lastIndex, free = free) { onSchedule(row.id) } }
            }
            TextLink(TodayCopy.NEW) { onSchedule(null) }
        }

        // 1. Blocked during sessions
        NotebookCard(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Edit blocked apps", onClick = onBlocklist)) {
            CardTitle("Blocked during sessions", chevron = true)
            Text(PlanText.blocked(blockedLabels), style = NotebookText.secondary)
            if (appsNote != null) Text(appsNote, style = NotebookText.secondary)
        }

        // 2. Schedules
        NotebookCard(Modifier.fillMaxWidth()) {
            CardTitle("Schedules")
            if (schedules.isEmpty()) Text("A schedule starts a session on its own.", style = NotebookText.secondary)
            for (s in schedules) {
                // During a session a schedule can be turned on, not off: the locked switch says so when tapped.
                val locked = inSession && !SessionEdits.scheduleSwitch(!s.enabled)
                var told by androidx.compose.runtime.saveable.rememberSaveable(s.id) { androidx.compose.runtime.mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(
                        Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Edit schedule") { onSchedule(s.id) },
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            "${PlanText.cap(ScheduleMath.daysLabel(s.days))} · ${ScheduleMath.range(s.startMin, s.endMin, is24h)}",
                            style = NotebookText.body,
                        )
                        if (s.overnight) Text("Ends the next day", style = NotebookText.secondary)
                        if (free) Text(FreeCopy.PAUSED, style = NotebookText.secondary)
                    }
                    androidx.compose.foundation.layout.Box {
                    androidx.compose.material3.Switch(
                        checked = s.enabled && !free,
                        onCheckedChange = { onToggleSchedule(s.id, it) },
                        enabled = !locked,
                        modifier = Modifier.semantics { this.contentDescription = "Schedule on" }.heightIn(min = 48.dp),
                        colors = androidx.compose.material3.SwitchDefaults.colors(
                            checkedTrackColor = Ink.primary, checkedThumbColor = Ink.card, checkedBorderColor = Ink.ink,
                            uncheckedTrackColor = Ink.card, uncheckedThumbColor = Ink.secondary, uncheckedBorderColor = Ink.ink,
                            // Locked during a session: still clearly on (the blue track, the thumb across), a little paler.
                            disabledCheckedTrackColor = LOCKED_ON, disabledCheckedThumbColor = Ink.card, disabledCheckedBorderColor = Ink.ink,
                        ),
                    )
                    // A disabled switch takes no taps: this does, and explains.
                    if (locked) androidx.compose.foundation.layout.Box(
                        Modifier.matchParentSize().clickable(role = Role.Switch, onClickLabel = "Why it's locked") { told = true },
                    )
                    }
                }
                if (locked && told) Text(
                    SessionEdits.AFTER_SESSION,
                    style = NotebookText.secondary,
                    modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
                )
            }
            if (inSession && schedules.any { it.enabled }) Text("Turning off or deleting: ${SessionEdits.LATER.lowercase()}", style = NotebookText.secondary)
            if (schedules.isNotEmpty() && !canExact && !free) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Without \"alarms & reminders\" you get a tap-to-start notification.", style = NotebookText.secondary, modifier = Modifier.weight(1f))
                    SmallButton("Allow", onClick = onAllowExact)
                }
            }
        }

        // 3. Daily limits & pauses
        NotebookCard(Modifier.fillMaxWidth()) {
            CardTitle("Daily limits & pauses")
            if (!canWatch) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Needs usage access and display over other apps.", style = NotebookText.secondary, modifier = Modifier.weight(1f))
                    SmallButton("Turn on", onClick = onPermissions)
                }
            }
            for (g in groups) {
                val size = groupSize(g.target)
                // A group with no apps has nothing to limit yet: the row goes straight to its app picker.
                LimitRow(paused(PlanText.groupRow(g.name, g.today, g.tomorrow, size), free && size > 0 && (g.today != null || g.tomorrow != null))) { if (size == 0) onGroupApps(g.target) else onLimit(g.target) }
            }
            for (a in apps) LimitRow(paused(PlanText.appRow(a.name, a.today, a.tomorrow, a.pauseS), free && (a.today != null || a.tomorrow != null))) { onLimit(a.target) }
            TextLink("+ Add an app", onClick = onAddApp)
            if (browserTip != null) Text(browserTip, style = NotebookText.secondary)
        }
    }
}

/** A switch that is on and can't be turned off now: [Ink.primary], half way to the card. */
internal val LOCKED_ON = androidx.compose.ui.graphics.lerp(Ink.primary, Ink.card, 0.35f)

/** One stop on today's line: the time and name, and where it stands (or "Paused — Pro": it won't start). */
@Composable
private fun TodayRow(row: TodayPlan.Row, first: Boolean, last: Boolean, free: Boolean, onClick: () -> Unit) {
    val past = row.label == TodayCopy.EARLIER
    val now = row.label == TodayCopy.NOW && !free
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Edit schedule", onClick = onClick)
            .drawBehind {
                val x = 8.dp.toPx()
                val y = size.height / 2
                if (!first) drawLine(Ink.ink, Offset(x, 0f), Offset(x, y), 2.dp.toPx())
                if (!last) drawLine(Ink.ink, Offset(x, y), Offset(x, size.height), 2.dp.toPx())
                drawCircle(Ink.ink, 8.dp.toPx(), Offset(x, y))
                drawCircle(if (now) Ink.accent else if (past) Ink.ink else Ink.card, 6.dp.toPx(), Offset(x, y))
            }
            .padding(start = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(row.time, style = NotebookText.body)
            Text(row.name, style = NotebookText.secondary)
        }
        val label = if (free) FreeCopy.PAUSED else row.label
        if (label != null) Text(label, style = if (now) NotebookText.body else NotebookText.secondary)
    }
}

/** A daily limit kept but not counting on the free version. The pause before opening still works. */
private fun paused(row: String, paused: Boolean): String = if (paused) "$row · limit ${FreeCopy.PAUSED.replaceFirstChar { it.lowercase() }}" else row

@Composable
private fun CardTitle(text: String, chevron: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = NotebookText.body, modifier = Modifier.weight(1f).semantics { heading() })
        if (chevron) Text("›", style = NotebookText.h1.copy(color = Ink.label))
    }
}

@Composable
private fun LimitRow(text: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = NotebookText.secondary.copy(color = Ink.ink), modifier = Modifier.weight(1f))
        Text("›", style = NotebookText.body.copy(color = Ink.label))
    }
}

/**
 * The session blocklist: search, Suggested, All apps; the can't-block note at the bottom. During a session apps can be
 * added (blocked at once) but not taken off.
 */
@Composable
fun BlocklistScreen(blocked: Set<String>, inSession: Boolean, onToggle: (String) -> Unit, onDone: () -> Unit, note: String? = null) {
    Column(Modifier.fillMaxSize().paperGrid().safeDrawingPadding().padding(horizontal = 22.dp, vertical = 16.dp)) {
        AppPicker(
            blocked, onToggle, Modifier.weight(1f),
            canToggle = { !inSession || SessionEdits.blockApp(it in blocked) },
            header = {
                Text("Blocked during sessions", style = NotebookText.h1, modifier = Modifier.semantics { heading() })
                Text(note ?: com.lockin.android.domain.SessionText.blocking(blocked.size), style = NotebookText.secondary)
                if (inSession) Text("Adding an app blocks it now. Taking one off: ${SessionEdits.LATER.lowercase()}.", style = NotebookText.secondary)
                Spacer(Modifier.height(12.dp))
            },
            footer = {
                Spacer(Modifier.height(8.dp))
                PrimaryButton("Done", onClick = onDone)
            },
        )
    }
}

/** One app's or group's daily limit; for an app, its pause too. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LimitEditScreen(
    item: LimitItem,
    usedMin: Long,
    isGroup: Boolean,
    members: List<String>,
    cooldownMin: Int,
    onLimit: (Int?) -> Unit,
    onPause: (Int?) -> Unit,
    onCooldown: (Int) -> Unit,
    onMembers: () -> Unit,
    onDone: () -> Unit,
    inSession: Boolean = false,
) = SettingsPage(PlanText.cap(item.name)) {
    // During a session: a limit can be added or lowered, a pause turned on or lengthened, never the other way.
    val limitOk = { m: Int? -> !inSession || SessionEdits.limit(item.tomorrow?.minutes, m) }
    val pauseOk = { s: Int? -> !inSession || SessionEdits.pause(item.pauseS, s) }
    val cooldownOk = { m: Int -> !inSession || SessionEdits.cooldown(cooldownMin, m) }
    val chosen = item.tomorrow?.minutes
    var custom by rememberSaveable { mutableStateOf(LimitChoice.isCustom(chosen)) }
    var text by rememberSaveable { mutableStateOf(if (LimitChoice.isCustom(chosen)) chosen.toString() else "") }
    NotebookCard(Modifier.fillMaxWidth()) {
        Label("Daily limit")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Off", chosen == null && !custom, enabled = limitOk(null)) { custom = false; onLimit(null) }
            for (m in LimitChoice.PRESETS) Chip("$m min", m == chosen && !custom, enabled = limitOk(m)) { custom = false; onLimit(m) }
            Chip(if (LimitChoice.isCustom(chosen)) "Custom ($chosen min)" else "Custom", custom) { custom = true }
        }
        if (custom) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NotebookField("Minutes a day", text, { text = it.filter(Char::isDigit).take(3) }, number = true, modifier = Modifier.weight(1f))
                val m = LimitChoice.parse(text)
                SmallButton("Set") { if (m != null && limitOk(m)) onLimit(m) }
            }
            val typed = LimitChoice.parse(text)
            if (typed != null && !limitOk(typed)) Text("More time: ${SessionEdits.LATER.lowercase()}.", style = NotebookText.secondary)
        }
        Text("${LimitStatus.line(item.today, item.tomorrow)} · used today: $usedMin min", style = NotebookText.secondary)
        if (LimitChoice.waitsForTomorrow(item.today, item.tomorrow)) Text(LimitChoice.TOMORROW_LINE, style = NotebookText.secondary)
        if (inSession && item.tomorrow != null) Text("More time or off: ${SessionEdits.LATER.lowercase()}.", style = NotebookText.secondary)
    }
    if (!isGroup) {
        NotebookCard(Modifier.fillMaxWidth()) {
            ToggleRow("Pause before opening", item.pauseS != null, enabled = pauseOk(null) || item.pauseS == null) { on -> onPause(if (on) PauseRules.BREATHS.first() else null) }
            if (item.pauseS != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (s in PauseRules.BREATHS) Chip("$s s", s == item.pauseS, enabled = pauseOk(s)) { onPause(s) }
                }
                // One setting for every paused app (same key as before), shown where the pause is set.
                Label(com.lockin.android.domain.PlanText.SKIP_PAUSE, Modifier.padding(top = 6.dp).semantics { heading() })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (m in PauseRules.COOLDOWNS) Chip("$m min", m == cooldownMin, enabled = cooldownOk(m)) { onCooldown(m) }
                }
                if (inSession) Text("Turning the pause off, a shorter pause or a longer wait-free time: ${SessionEdits.LATER.lowercase()}.", style = NotebookText.secondary)
            }
        }
    } else {
        NotebookCard(Modifier.fillMaxWidth()) {
            Label("Apps in this group")
            Text(if (members.isEmpty()) "None yet." else members.joinToString(", "), style = NotebookText.secondary)
        }
        SecondaryButton("Edit apps (${members.size})", onClick = onMembers)
    }
    PrimaryButton("Done", onClick = onDone)
}
