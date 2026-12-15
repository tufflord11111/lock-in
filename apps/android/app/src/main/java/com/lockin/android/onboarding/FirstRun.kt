package com.lockin.android.onboarding

import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.lockin.android.LaunchableApps
import com.lockin.android.domain.AppOrder
import com.lockin.android.domain.BaselineOption
import com.lockin.android.domain.DealCopy
import com.lockin.android.domain.PickableApp
import com.lockin.android.domain.PickerCopy
import com.lockin.android.domain.WeeklyGoal
import com.lockin.android.domain.Why
import com.lockin.android.domain.WhyAnswer
import com.lockin.android.domain.WhyCopy
import com.lockin.android.ui.NotebookField
import com.lockin.android.ui.arrive
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.sp
import com.lockin.android.ui.Checkmark
import com.lockin.android.ui.Chip
import com.lockin.android.ui.ChoiceRow
import com.lockin.android.ui.CloudSticker
import com.lockin.android.ui.FlowerSticker
import com.lockin.android.ui.HeartSticker
import com.lockin.android.ui.Label
import com.lockin.android.ui.NotebookCard
import com.lockin.android.ui.PrimaryButton
import com.lockin.android.ui.ProgressBar
import com.lockin.android.ui.StarSticker
import com.lockin.android.ui.SunSticker
import com.lockin.android.ui.TapeSticker
import com.lockin.android.ui.TextLink
import com.lockin.android.ui.paperGrid
import com.lockin.android.ui.theme.CardShape
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.fadeWhenMore
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import com.lockin.android.ui.theme.NotebookText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** First-run screens 2 to 8 show a progress bar; this is how many steps it counts. */
const val FIRST_RUN_STEPS = 8

/** How many first-run steps this phone has: 7 with phone settings (Xiaomi, Samsung), 6 without. */
val LocalFirstRunSteps = androidx.compose.runtime.compositionLocalOf { FIRST_RUN_STEPS }

/** Which version of its content a [Page] with several draws: 0 is the roomiest. */
val LocalFit = androidx.compose.runtime.compositionLocalOf { 0 }

/** True while a version is only being measured: anything that moves or loads shows an empty box its size. */
val LocalFitProbe = androidx.compose.runtime.compositionLocalOf { false }

/**
 * A paper page with an optional first-run progress bar. [content] scrolls; [bottom] (the primary button and its
 * small print) stays pinned under it, so the button shows without scrolling at any size or font scale.
 *
 * Pads for the system bars and cutout only, not the keyboard, unless [ime]: on Android 10 (EMUI) a keyboard inset
 * left over from the sign-in screen squeezed Welcome into the top half. Only the reflection (its "something else"
 * words) has a text field, so only it follows the keyboard.
 */
@Composable
internal fun Page(
    progressStep: Int? = null,
    ime: Boolean = false,
    /** How many versions the content has, roomiest first ([LocalFit]): the first one that fits without scrolling shows. */
    fits: Int = 1,
    /** The room between the blocks, in the roomiest version and in the others. */
    tightGap: androidx.compose.ui.unit.Dp = 8.dp,
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .paperGrid()
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).let { if (ime) it.union(WindowInsets.ime) else it }),
    ) {
        val scroll = rememberScrollState()
        val body = @Composable { scrolls: Boolean ->
            val tight = LocalFit.current > 0
            Column(
                Modifier
                    .fillMaxWidth()
                    // With a fixed bottom, the last lines fade out above it while there's more: never sliced by it.
                    .let { if (bottom != null && scrolls) it.then(Modifier.fadeWhenMore(scroll)) else it }
                    .let { if (scrolls) it.verticalScroll(scroll) else it }
                    .padding(start = 22.dp, end = 22.dp, top = if (tight) 8.dp else 16.dp, bottom = if (bottom == null) 16.dp else 8.dp),
                verticalArrangement = Arrangement.spacedBy(if (tight) tightGap else 16.dp),
            ) {
                com.lockin.android.ui.LocalBack.current?.let { com.lockin.android.ui.BackLink(it) }
                if (progressStep != null) ProgressBar(progressStep, LocalFirstRunSteps.current)
                content()
            }
        }
        if (fits == 1) Box(Modifier.weight(1f).fillMaxWidth()) { body(true) }
        else androidx.compose.ui.layout.SubcomposeLayout(Modifier.weight(1f).fillMaxWidth()) { c ->
            // Each version but the last is measured off screen, unseen and unread; the one that fits is then drawn.
            val version = (0 until fits - 1).firstOrNull { v ->
                subcompose("probe $v") {
                    androidx.compose.runtime.CompositionLocalProvider(LocalFit provides v, LocalFitProbe provides true) {
                        Box(Modifier.clearAndSetSemantics {}) { body(false) }
                    }
                }.maxOf { it.measure(c.copy(minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity)).height } <= c.maxHeight
            } ?: (fits - 1)
            val shown = subcompose("shown") {
                androidx.compose.runtime.CompositionLocalProvider(LocalFit provides version) { body(true) }
            }.map { it.measure(c.copy(minHeight = 0)) }
            layout(c.maxWidth, c.maxHeight) { shown.forEach { it.place(0, 0) } }
        }
        if (bottom != null) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .testTag(com.lockin.android.ui.PAGE_BOTTOM)
                    // A rule says there's more above while there is.
                    .drawBehind {
                        if (scroll.canScrollForward) {
                            drawLine(Ink.line, Offset(22.dp.toPx(), 0f), Offset(size.width - 22.dp.toPx(), 0f), 2.dp.toPx())
                        }
                    }
                    .padding(start = 22.dp, end = 22.dp, top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = bottom,
            )
        }
    }
}

// 1 ─ Welcome

// 2 ─ Question

// 3 ─ Reflection

// 4 ─ Picker

/** Search plus the app list, shared by first run and the Blocks tab. [onToggle] null shows the list read-only. */
@Composable
fun AppPicker(
    blocked: Set<String>,
    onToggle: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    canToggle: (String) -> Boolean = { true },
    header: @Composable ColumnScope.() -> Unit = {},
    footer: @Composable ColumnScope.() -> Unit = {},
) {
    val context = LocalContext.current
    val apps by produceState(initialValue = emptyList<PickableApp>()) { value = LaunchableApps.pickable(context) }
    val suggested by produceState(initialValue = emptySet<String>()) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.lockin.android.domain.AppSections.suggested(
                LaunchableApps.facts(context), LaunchableApps.browsers(context), com.lockin.android.SystemApps.unblockable(context),
            )
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    val sections = com.lockin.android.domain.AppSections.of(apps, suggested, query)
    // Above the branch, so the search and the list's place survive a rotation.
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val side = androidx.compose.foundation.rememberScrollState()
    val rows: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
        for (section in sections) {
            if (section.title != null) {
                item(key = "title-${section.title}") {
                    com.lockin.android.ui.Label(section.title, Modifier.padding(top = 6.dp).semantics { heading() })
                }
            }
            // An app can be in Suggested and All apps; the keys stay unique per section.
            items(section.apps, key = { "${section.title}-${it.packageName}" }) { app ->
                AppRow(app, checked = app.packageName in blocked, onClick = onToggle?.takeIf { canToggle(app.packageName) }?.let { { it(app.packageName) } }, greyed = onToggle != null && !canToggle(app.packageName))
            }
        }
        item(key = "note") {
            Text(com.lockin.android.domain.Unblockable.NOTE, style = NotebookText.secondary, modifier = Modifier.padding(vertical = 8.dp))
        }
    }
    if (com.lockin.android.ui.isWide()) {
        // On its side: the title, search and Done on the left, the apps beside them with the whole height.
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(side)) {
                header()
                SearchField(query, onChange = { query = it })
                footer()
            }
            LazyColumn(Modifier.weight(1.2f).fillMaxHeight(), state = list, verticalArrangement = Arrangement.spacedBy(8.dp), content = rows)
        }
        return
    }
    Column(modifier) {
        header()
        SearchField(query, onChange = { query = it })
        Spacer(Modifier.height(12.dp))
        LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(8.dp), content = rows)
        footer()
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit) {
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = NotebookText.body,
        cursorBrush = SolidColor(Ink.ink),
        modifier = Modifier.fillMaxWidth(),
        decorationBox = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(CardShape)
                    .background(Ink.card)
                    .border(2.dp, Ink.ink, CardShape)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Text("search", style = NotebookText.secondary)
                inner()
            }
        },
    )
}

@Composable
private fun AppRow(app: PickableApp, checked: Boolean, onClick: (() -> Unit)?, greyed: Boolean = false) {
    val context = LocalContext.current
    val icon by produceState(initialValue = null as androidx.compose.ui.graphics.ImageBitmap?, app.packageName) {
        value = LaunchableApps.icon(context, app.packageName)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .alpha(if (greyed) 0.4f else 1f)
            .clip(CardShape)
            .background(if (checked) Ink.accent else Ink.card)
            .border(2.dp, Ink.ink, CardShape)
            .semantics { stateDescription = if (checked) "blocked" else "Not blocked" }
            .clickable(enabled = onClick != null, role = Role.Checkbox) { onClick?.invoke() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val bitmap = icon
        if (bitmap != null) Image(bitmap, contentDescription = null, Modifier.size(36.dp)) else Spacer(Modifier.size(36.dp))
        Text(app.label, style = NotebookText.body, modifier = Modifier.weight(1f))
        Checkmark(checked)
    }
}

// 5 ─ The deal + goal

