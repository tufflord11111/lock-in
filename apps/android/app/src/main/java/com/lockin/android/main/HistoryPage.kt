package com.lockin.android.main

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.lockin.android.domain.HistoryWeeks
import com.lockin.android.domain.SessionEntry
import com.lockin.android.domain.YouCopy
import com.lockin.android.ui.Label
import com.lockin.android.ui.paperGrid
import com.lockin.android.ui.theme.NotebookText
import java.time.Instant
import java.time.ZoneId

/**
 * Every session, opened from "See all history ›" on You: a week at a time, newest first, "Mon 7 – Sun 13 · 107 min"
 * over its days. [HistoryWeeks.PAGE] weeks at first, more as the list nears its end.
 */
@Composable
fun HistoryScreen(entries: List<SessionEntry>, now: Long, zone: ZoneId, is24h: Boolean) {
    val weeks = remember(entries, zone) { HistoryWeeks.weeks(entries, zone) }
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    var shown by rememberSaveable { mutableIntStateOf(HistoryWeeks.PAGE) }
    val list = rememberLazyListState()
    val nearEnd by remember {
        derivedStateOf { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.layoutInfo.totalItemsCount - 4 }
    }
    LaunchedEffect(nearEnd, shown, weeks.size) { if (nearEnd && shown < weeks.size) shown += HistoryWeeks.PAGE }
    Column(Modifier.fillMaxSize().paperGrid().safeDrawingPadding()) {
        com.lockin.android.ui.LocalBack.current?.let { Box(Modifier.padding(start = 22.dp, end = 22.dp, top = 8.dp)) { com.lockin.android.ui.BackLink(it) } }
        LazyColumn(Modifier.weight(1f).padding(horizontal = 22.dp), state = list, verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
            item { Text(YouCopy.HISTORY, style = NotebookText.h1, modifier = Modifier.semantics { heading() }) }
            if (weeks.isEmpty()) item { Text(YouCopy.NO_SESSIONS, style = NotebookText.secondary) }
            for (w in weeks.take(shown)) {
                item(key = "week-${w.monday}") {
                    Text(
                        HistoryWeeks.title(w.monday, HistoryWeeks.minutes(w), today),
                        style = NotebookText.body,
                        modifier = Modifier.padding(top = 14.dp).semantics { heading() },
                    )
                }
                for (day in HistoryWeeks.days(w, now, zone, is24h)) {
                    item(key = "day-${w.monday}-${day.label}") { Label(day.label, Modifier.padding(top = 2.dp)) }
                    items(day.rows) { SessionRow(it) }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}
