package com.lockin.android.main

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lockin.android.R
import com.lockin.android.domain.SessionLength
import com.lockin.android.domain.FocusLengths
import com.lockin.android.ui.arrive
import com.lockin.android.ui.pressScale
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.platform.testTag
import com.lockin.android.domain.SessionText
import com.lockin.android.onboarding.AppPicker
import com.lockin.android.parrot.Parrot
import com.lockin.android.ui.Label
import com.lockin.android.ui.NotebookCard
import com.lockin.android.ui.PrimaryButton
import com.lockin.android.ui.isWide
import com.lockin.android.ui.paperGrid
import com.lockin.android.ui.theme.CardBorder
import com.lockin.android.ui.theme.CardShape
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.NotebookText

/** The bar, left to right: [Focus] is Home, in the middle. All three look the same. */
enum class Tab(val label: String) {
    Plan("Plan"), Focus("Lock in"), Pack("Pack");

    companion object {
        /** A saved tab name from an older version ("Home", "History", "Progress") falls back to Home. */
        fun of(name: String?): Tab = entries.firstOrNull { it.name == name } ?: Focus
    }
}

/**
 * The tabs: Plan · Lock in · Pack, from the start. A bar along the bottom; on a phone on its side, a rail down the left
 * so the content keeps the height. [banner] sits above every tab (the running session's bar).
 */
@Composable
fun Tabs(
    tab: Tab,
    onTab: (Tab) -> Unit,
    banner: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val wide = isWide()
    // One tree for both shapes, only measured differently: a rotation keeps each tab's saved state (scroll, edits).
    androidx.compose.ui.layout.Layout(
        modifier = Modifier
            .fillMaxSize()
            .paperGrid(),
        content = {
            Column(
                Modifier
                    .layoutId("body")
                    .then(
                        // The rail takes the start side's cutout and bars; the body the end side's.
                        if (wide) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End))
                        else Modifier.statusBarsPadding(),
                    ),
            ) {
                banner?.invoke()
                Column(Modifier.weight(1f), content = content)
            }
            val nav = Modifier.layoutId("nav").background(Ink.card)
            if (wide) {
                Column(
                    nav
                        .fillMaxHeight()
                        .drawEndRule()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    for (t in Tab.entries) TabButton(t, t == tab, Modifier.width(96.dp)) { onTab(t) }
                }
            } else {
                Row(
                    nav
                        .fillMaxWidth()
                        .drawTopRule()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (t in Tab.entries) TabButton(t, t == tab, Modifier.weight(1f)) { onTab(t) }
                }
            }
        },
    ) { measurables, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val navM = measurables.first { it.layoutId == "nav" }
        val bodyM = measurables.first { it.layoutId == "body" }
        val free = constraints.copy(minWidth = 0, minHeight = 0)
        if (wide) {
            // A rail down the left; the body takes the rest of the width.
            val navP = navM.measure(free.copy(minHeight = h, maxHeight = h))
            val bodyP = bodyM.measure(androidx.compose.ui.unit.Constraints.fixed((w - navP.width).coerceAtLeast(0), h))
            layout(w, h) {
                navP.place(0, 0)
                bodyP.place(navP.width, 0)
            }
        } else {
            // A bar along the bottom; the body takes the rest of the height.
            val navP = navM.measure(free.copy(minWidth = w, maxWidth = w))
            val bodyP = bodyM.measure(androidx.compose.ui.unit.Constraints.fixed(w, (h - navP.height).coerceAtLeast(0)))
            layout(w, h) {
                bodyP.place(0, 0)
                navP.place(0, h - navP.height)
            }
        }
    }
}

@Composable
private fun TabButton(t: Tab, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .heightIn(min = 52.dp)
            .clip(CardShape)
            .background(if (on) Ink.accent else Ink.card)
            .then(if (on) Modifier.border(2.dp, Ink.ink, CardShape) else Modifier)
            .semantics { selected = on }
            .clickable(role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.text.BasicText(
            t.label,
            style = NotebookText.body,
            maxLines = 1,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = NotebookText.body.fontSize),
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

/** "Locked in · 18:42 left · YouTube +2": slim, over every tab while a session runs; tap for the full session screen. */
@Composable
fun SessionBar(text: String, onOpen: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(Ink.accent)
            .border(2.dp, Ink.ink)
            .clickable(role = Role.Button, onClickLabel = "Open the session", onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = NotebookText.body.copy(fontSize = NotebookText.secondary.fontSize),
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text("›", style = NotebookText.body)
    }
}

/** The 2.5dp ink line down the rail's inner edge. */
private fun Modifier.drawEndRule() = drawBehind {
    val w = CardBorder.toPx()
    drawLine(Ink.ink, Offset(size.width - w / 2, 0f), Offset(size.width - w / 2, size.height), w)
}

/** The 2.5dp ink line along the top of the tab bar. */
private fun Modifier.drawTopRule() = drawBehind {
    val w = CardBorder.toPx()
    drawLine(Ink.ink, Offset(0f, w / 2), Offset(size.width, w / 2), w)
}

/** Home's parrot, for tests. */
object FocusHome {
    const val PARROT_TAG = "focus-parrot"
}

/** Home's parrot moves. */
object FocusHero {
    /** Blink most often; preen and peck now and then. */
    val FIDGETS = listOf("idle_blink", "idle_blink", "idle_preen", "peck")
    val FIDGET_EVERY_MS = 4_000L..9_000L
}

/** One of Home's four equal boxes: 15, 25, 50 and + (the custom length, shown in it once picked). */
@Composable
internal fun LengthBox(text: String, selected: Boolean, modifier: Modifier, a11y: String, onClick: () -> Unit) {
    val press = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Box(
        modifier
            .pressScale(press)
            .heightIn(min = 56.dp)
            .clip(CardShape)
            .background(if (selected) Ink.accent else Ink.card)
            .border(2.dp, Ink.ink, CardShape)
            .semantics {
                this.selected = selected
                contentDescription = a11y
            }
            .clickable(interactionSource = press, indication = androidx.compose.foundation.LocalIndication.current, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = NotebookText.h1.copy(fontSize = 26.sp, lineHeight = 30.sp), textAlign = TextAlign.Center, maxLines = 1)
    }
}

/** The custom chip's stepper: 5-minute steps from 5 to 180. */
@Composable
internal fun CustomLengthDialog(start: Int, onSet: (Int) -> Unit, onCancel: () -> Unit) {
    var value by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(start) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onCancel,
        containerColor = Ink.card,
        title = { Text("Custom length", style = NotebookText.body) },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                com.lockin.android.ui.SmallButton("−", Modifier.semantics { contentDescription = "5 minutes less" }) { value = FocusLengths.step(value, -1) }
                Text("$value min", style = NotebookText.h1, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                com.lockin.android.ui.SmallButton("+", Modifier.semantics { contentDescription = "5 minutes more" }) { value = FocusLengths.step(value, 1) }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { onSet(value) }) { Text("Set", style = NotebookText.body, color = Ink.ink) } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onCancel) { Text("Cancel", style = NotebookText.body, color = Ink.ink) } },
    )
}

