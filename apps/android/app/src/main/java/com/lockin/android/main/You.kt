package com.lockin.android.main

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lockin.android.domain.ProgressDay
import com.lockin.android.domain.ProgressRow
import com.lockin.android.domain.Status
import com.lockin.android.domain.TodayModel
import com.lockin.android.domain.TodayView
import com.lockin.android.domain.WeekBars
import com.lockin.android.domain.YouCopy
import com.lockin.android.ui.Label
import com.lockin.android.ui.NotebookCard
import com.lockin.android.ui.paperGrid
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.NotebookText

/** Who the round button on Home is: their [photo], else their [initial], else (signed out) a plain figure. */
class Profile(val photo: ImageBitmap? = null, val initial: String? = null)

/** The round photo. Decorative: what holds it says what it is. */
@Composable
fun ProfilePicture(profile: Profile, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(CircleShape).background(Ink.accent).border(2.dp, Ink.ink, CircleShape).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        when {
            profile.photo != null -> Image(profile.photo, null, Modifier.fillMaxSize().clip(CircleShape), contentScale = ContentScale.Crop)
            // Sized by the circle, not by the phone's text size, so it never outgrows it.
            profile.initial != null -> {
                val letter = with(LocalDensity.current) { (size * 0.5f).toSp() }
                Text(profile.initial, style = NotebookText.h1.copy(fontSize = letter, lineHeight = letter * 1.1f))
            }
            else -> Canvas(Modifier.fillMaxSize()) {
                val w = this.size.width
                drawCircle(Ink.ink, w * 0.16f, Offset(w / 2, w * 0.37f))
                drawArc(Ink.ink, 180f, 180f, true, Offset(w * 0.22f, w * 0.59f), Size(w * 0.56f, w * 0.5f))
            }
        }
    }
}

/** Home's top right: the photo, a 48 dp target, opening the You page. */
@Composable
fun ProfileButton(profile: Profile, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = YouCopy.OPEN, onClick = onClick)
            .semantics { contentDescription = YouCopy.TITLE },
        contentAlignment = Alignment.Center,
    ) { ProfilePicture(profile, 44.dp) }
}

/** The You page's ways on. [onSubscription] null: billing is off, so there is nothing to subscribe to and no row. */
class YouLinks(val onBlockedApps: () -> Unit, val onSettings: () -> Unit, val onSubscription: (() -> Unit)? = null, val onRecap: () -> Unit = {})

/** This week's phone time, measured on this phone: [minutes] (null: nothing measured yet), or [turnOn] without usage access. */
class PhoneTime(val minutes: Long? = null, val turnOn: (() -> Unit)? = null)

@Composable
internal fun YouLinksCard(links: YouLinks) = NotebookCard(Modifier.fillMaxWidth()) {
    SettingsRow(YouCopy.RECAP, onClick = links.onRecap)
    SettingsRow(YouCopy.BLOCKED_APPS, onClick = links.onBlockedApps)
    if (links.onSubscription != null) SettingsRow(YouCopy.SUBSCRIPTION, onClick = links.onSubscription)
    SettingsRow(YouCopy.SETTINGS, onClick = links.onSettings)
}

/**
 * You, opened from the photo on Home (Progress, the third tab, until Phase 2): the week and the streak first, the ways
 * on, limits today, then today's sessions (or the last 5) as compact rows and the way to the rest (HistoryScreen).
 * Plain words only: no raw records, timestamps, exit codes or pids.
 */
@Composable
fun YouScreen(
    profile: Profile,
    links: YouLinks,
    streak: String,
    bars: List<WeekBars.Bar>,
    /** This week's counted session minutes: "1 h 40 min". */
    weekTotal: String,
    goal: String,
    bailOuts: String,
    limits: TodayModel,
    label: (String) -> String,
    days: List<ProgressDay>,
    /** 0.6 with device status on: "Honest minutes: 75", what that means, "Phone only: 25 min". Null: not shown. */
    honest: List<String>? = null,
    /** 0.6: the weekly-goal question, once (HomeGates06.askGoal). Null: not asked. A goal, or null for Not now. */
    onGoal: ((com.lockin.android.domain.WeeklyGoal?) -> Unit)? = null,
    /** The free version: one Pro row instead of the week's bars, total and goal. Null: the week. */
    onWeekPro: (() -> Unit)? = null,
    /** Null: not read yet. */
    phone: PhoneTime? = null,
    /** "Night lock kept: 6 of 7 nights": what schedules ran this week, apart from the total (Scheduled.lines), in the sheet [keptTotal] opens. */
    kept: List<String> = emptyList(),
    /** Kept and ran this week, every schedule together (KeptSummary): "Schedules kept: 6 of 8 ›". Null: no schedule ran. */
    keptTotal: Pair<Int, Int>? = null,
    /** The goal now, highlighted in the sheet a tap on it opens. */
    goalNow: com.lockin.android.domain.WeeklyGoal? = null,
    /** "Goal 5 · drops to 3 from Mon" while a lower goal waits for Monday (GoalChange). Null: nothing waits. */
    goalDrop: String? = null,
    /** A goal picked in that sheet, or null for None. Null: the goal is only shown. */
    onPickGoal: ((com.lockin.android.domain.WeeklyGoal?) -> Unit)? = null,
    /** "See all history ›" under [days] (today's sessions, or the last 5: RecentSessions). Null: no row. */
    onAllHistory: (() -> Unit)? = null,
) {
    var picking by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    var schedules by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    // Above the branch, so the list keeps its place through a rotation.
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val side = androidx.compose.foundation.rememberScrollState()
    val wide = com.lockin.android.ui.isWide()
    val title = @Composable {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            ProfilePicture(profile, if (wide) 44.dp else 64.dp)
            Text(YouCopy.TITLE, style = NotebookText.h1, modifier = Modifier.semantics { heading() })
        }
    }
    val week = @Composable { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (onGoal != null) GoalQuestion06(onGoal)
        if (honest != null) NotebookCard(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
            // Same weight for both numbers, no colour coding: phone only is never a failure.
            Text(honest[0], style = NotebookText.body)
            Text(honest[1], style = NotebookText.secondary)
            Text(honest[2], style = NotebookText.body)
        }
        NotebookCard(Modifier.fillMaxWidth()) {
            if (onWeekPro == null) {
                Label(YouCopy.LOCKED_IN)
                Text(weekTotal, style = NotebookText.h1)
                Text(streak, style = NotebookText.body)
            } else Text(streak, style = NotebookText.h1.copy(fontSize = 28.sp, lineHeight = 32.sp))
            // On its side the bars are shorter, so the whole card fits the short screen without a scroll.
            if (onWeekPro != null) Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onWeekPro),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(com.lockin.android.domain.FreeCopy.WEEK_ROW, style = NotebookText.body, modifier = Modifier.weight(1f))
                Text("${com.lockin.android.domain.FreeCopy.PRO} ›", style = NotebookText.body.copy(color = Ink.label))
            }
            else WeekBarRow(bars, maxBar = if (wide) 30f else 56f)
            if (keptTotal != null) Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { schedules = true },
                verticalAlignment = Alignment.CenterVertically,
            ) { Text(YouCopy.kept(keptTotal.first, keptTotal.second), style = NotebookText.body) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = if (wide) 0.dp else 4.dp)) {
                if (onWeekPro == null) Column(
                    Modifier.weight(1f).then(
                        if (onPickGoal == null) Modifier
                        else Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { picking = true },
                    ),
                ) {
                    Label("This week")
                    Text(goal, style = NotebookText.body)
                    val copy = com.lockin.android.domain.ProgressCopy06
                    if (goalDrop != null) Text(goalDrop, style = NotebookText.secondary)
                    else if (onPickGoal != null) Text(if (goalNow == null) copy.GOAL_SET else copy.GOAL_CHANGE, style = NotebookText.secondary)
                }
                Column(Modifier.weight(1f)) {
                    Label("Breaks")
                    Text(bailOuts, style = NotebookText.body)
                }
            }
        }
        if (phone != null) PhoneTimeCard(phone)
    } }
    val hasLimits = limits.rows.isNotEmpty() || limits.breaks.isNotEmpty() || limits.pausesWon > 0
    val limitsToday = @Composable {
        Column(Modifier.padding(top = 6.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Label("Limits today", Modifier.semantics { heading() })
            for (r in limits.rows) Text("${label(r.pkg)} · ${TodayView.rowLine(r)}", style = NotebookText.secondary.copy(color = Ink.ink))
            if (limits.pausesWon > 0) Text("Pauses won: ${limits.pausesWon}", style = NotebookText.secondary)
            for (b in limits.breaks) Text(b, style = NotebookText.secondary)
        }
    }
    val sessions: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
        if (com.lockin.android.domain.ProgressModel.noSessions(days, bars)) item { Text(YouCopy.NO_SESSIONS, style = NotebookText.secondary) }
        for (day in days) {
            item(key = "day-${day.label}") {
                Label(day.label, Modifier.padding(top = 10.dp).semantics { heading() })
            }
            items(day.rows) { SessionRow(it) }
        }
        if (onAllHistory != null) item(key = "all") {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onAllHistory),
                verticalAlignment = Alignment.CenterVertically,
            ) { Text(YouCopy.SEE_ALL, style = NotebookText.body.copy(color = Ink.label)) }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
    YouPage { if (wide) {
        // On its side: the week card on the left, the sessions beside it, each scrolling on its own.
        Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(
                Modifier.weight(1f).fillMaxHeight().verticalScroll(side).padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                title()
                week()
                YouLinksCard(links)
                if (hasLimits) limitsToday()
            }
            LazyColumn(Modifier.weight(1f).fillMaxHeight(), state = list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Spacer(Modifier.height(2.dp)) }
                sessions()
            }
        }
    } else LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 22.dp),
        state = list,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { title() }
        item(key = "week") { week() }
        item(key = "links") { YouLinksCard(links) }
        if (hasLimits) item(key = "limits") { limitsToday() }
        sessions()
    } }
    if (picking && onPickGoal != null) GoalSheet(goalNow, onClose = { picking = false }) { picking = false; onPickGoal(it) }
    if (schedules && keptTotal != null) KeptSheet(kept) { schedules = false }
}

/** Each schedule that ran this week, kept out of ran: "Night lock kept: 6 of 7 nights". */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun KeptSheet(lines: List<String>, onClose: () -> Unit) {
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Ink.card,
        dragHandle = { androidx.compose.material3.BottomSheetDefaults.DragHandle(Modifier.padding(horizontal = 8.dp)) },
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(start = 22.dp, end = 22.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(YouCopy.KEPT_SHEET, style = NotebookText.h1.copy(fontSize = 28.sp, lineHeight = 32.sp), modifier = Modifier.semantics { heading() })
            for (line in lines) Text(line, style = NotebookText.body)
        }
    }
}

/** None, 3, 5 or 7 sessions a week: a tap picks it and closes. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun GoalSheet(now: com.lockin.android.domain.WeeklyGoal?, onClose: () -> Unit, onPick: (com.lockin.android.domain.WeeklyGoal?) -> Unit) {
    val copy = com.lockin.android.domain.ProgressCopy06
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Ink.card,
        // As on the break sheet: the padding makes the handle's tap target 48 dp.
        dragHandle = { androidx.compose.material3.BottomSheetDefaults.DragHandle(Modifier.padding(horizontal = 8.dp)) },
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(start = 22.dp, end = 22.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(copy.GOAL_SHEET, style = NotebookText.h1.copy(fontSize = 28.sp, lineHeight = 32.sp), modifier = Modifier.semantics { heading() })
            Text(copy.GOAL_RULE, style = NotebookText.secondary)
            com.lockin.android.ui.ChoiceRow(copy.GOAL_NONE, selected = now == null) { onPick(null) }
            for (g in com.lockin.android.domain.WeeklyGoal.entries) com.lockin.android.ui.ChoiceRow(copy.goalOption(g), selected = g == now) { onPick(g) }
        }
    }
}

@Composable
private fun PhoneTimeCard(phone: PhoneTime) = NotebookCard(Modifier.fillMaxWidth()) {
    Label(YouCopy.PHONE_TIME)
    when {
        phone.turnOn != null -> {
            Text(YouCopy.PHONE_TIME_OFF, style = NotebookText.secondary)
            com.lockin.android.ui.TextLink(YouCopy.PHONE_TIME_ON, onClick = phone.turnOn)
        }
        phone.minutes == null -> Text(YouCopy.PHONE_TIME_NONE, style = NotebookText.secondary)
        else -> {
            Text(com.lockin.android.domain.appTime(phone.minutes), style = NotebookText.h1.copy(fontSize = 28.sp, lineHeight = 32.sp))
            Text(YouCopy.PHONE_TIME_NOTE, style = NotebookText.secondary)
        }
    }
}

/** The page: Back stays on top while the rest scrolls. */
@Composable
private fun YouPage(content: @Composable () -> Unit) = Column(
    Modifier.fillMaxSize().paperGrid().safeDrawingPadding(),
) {
    com.lockin.android.ui.LocalBack.current?.let { Box(Modifier.padding(start = 22.dp, end = 22.dp, top = 8.dp)) { com.lockin.android.ui.BackLink(it) } }
    Box(Modifier.weight(1f)) { content() }
}

/** This week, Monday to Sunday: focused minutes per day, today in yellow, days still to come as a light empty bar. */
@Composable
private fun WeekBarRow(bars: List<WeekBars.Bar>, maxBar: Float = 56f) {
    val max = (bars.maxOfOrNull { it.minutes } ?: 0L).coerceAtLeast(1L)
    val today = bars.indexOfLast { !it.future }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
        for ((i, b) in bars.withIndex()) {
            val day = com.lockin.android.domain.ScheduleMath.dayName(b.day.dayOfWeek)
            Column(
                Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = if (b.future) "$day: still to come" else "$day: ${b.minutes} min" },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val h = if (b.minutes == 0L) 3.dp else (maxBar * b.minutes / max).coerceAtLeast(6f).dp
                // Minutes above any bar with some; the merged contentDescription already reads them.
                if (b.minutes > 0) Text("${b.minutes}", style = NotebookText.label.copy(color = Ink.ink), maxLines = 1, modifier = Modifier.padding(bottom = 2.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(h)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            when {
                                b.future -> Ink.line
                                i == today -> Ink.accent
                                else -> Ink.primary
                            },
                        )
                        .then(if (b.minutes > 0) Modifier.border(1.5.dp, Ink.ink, RoundedCornerShape(4.dp)) else Modifier),
                )
                Text(day.take(1).uppercase(), style = NotebookText.label.copy(color = Ink.ink), modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

@Composable
internal fun SessionRow(row: ProgressRow) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Ink.card)
            .border(2.dp, Ink.ink, RoundedCornerShape(10.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(dotFill(row)).border(1.5.dp, Ink.ink, CircleShape))
        Column(Modifier.weight(1f)) {
            Text(row.line, style = NotebookText.body)
            if (row.note != null) Text(row.note, style = NotebookText.secondary)
        }
    }
}

// Every fill sits next to ink text, never under it.
private fun dotFill(row: ProgressRow): Color = when {
    row.status == Status.COMPLETED -> Ink.accent
    row.word == "Broken" -> Ink.pink
    row.status == Status.BAILED_OUT -> Ink.card
    else -> Ink.line
}

/** You asks once: how many sessions a week. A tap answers; Not now answers too. */
@Composable
private fun GoalQuestion06(onGoal: (com.lockin.android.domain.WeeklyGoal?) -> Unit) {
    val copy = com.lockin.android.domain.ProgressCopy06
    NotebookCard(Modifier.fillMaxWidth()) {
        Text(copy.GOAL_TITLE, style = NotebookText.body, modifier = Modifier.semantics { heading() })
        Text(copy.GOAL_SMALL, style = NotebookText.secondary)
        for (g in com.lockin.android.domain.WeeklyGoal.entries) {
            com.lockin.android.ui.ChoiceRow(copy.goalOption(g), selected = false) { onGoal(g) }
        }
        com.lockin.android.ui.TextLink(copy.GOAL_NOT_NOW, Modifier.fillMaxWidth()) { onGoal(null) }
    }
}
