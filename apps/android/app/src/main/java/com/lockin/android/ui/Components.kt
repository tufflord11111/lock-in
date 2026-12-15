package com.lockin.android.ui

import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.Canvas
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.launch
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.lockin.android.ui.theme.CardBorder
import com.lockin.android.ui.theme.CardShape
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.NotebookText

/** Squared paper: a 28dp grid of faint blue lines on the paper colour. */
fun Modifier.paperGrid(): Modifier = background(Ink.paper).drawBehind {
    val step = 28.dp.toPx()
    val stroke = 1.5.dp.toPx()
    var x = step
    while (x < size.width) {
        drawLine(Ink.grid, Offset(x, 0f), Offset(x, size.height), stroke)
        x += step
    }
    var y = step
    while (y < size.height) {
        drawLine(Ink.grid, Offset(0f, y), Offset(size.width, y), stroke)
        y += step
    }
}

@Composable
fun NotebookCard(modifier: Modifier = Modifier, fill: androidx.compose.ui.graphics.Color = Ink.card, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .clip(CardShape)
            .background(fill)
            .border(CardBorder, Ink.ink, CardShape)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable
fun Label(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = NotebookText.label)
}

/** Pill, at least 56dp tall. Disabled keeps the shape but drops to the light line colour. */
@Composable
fun PrimaryButton(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Box(
        modifier
            .pressScale(press)
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(CircleShape)
            .background(if (enabled) Ink.primary else Ink.line)
            .border(CardBorder, if (enabled) Ink.ink else Ink.secondary, CircleShape)
            .clickable(interactionSource = press, indication = LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = NotebookText.button, color = if (enabled) Ink.onPrimary else Ink.ink, textAlign = TextAlign.Center)
    }
}

/** A text link with a 48dp touch target. */
/**
 * The current screen's way back, set by AppNav for every route that can go back and has no close of its own. The
 * shared page scaffolds (onboarding's Page, SettingsPage, the account pages) draw it as [BackLink] on top.
 */
val LocalBack = androidx.compose.runtime.staticCompositionLocalOf<(() -> Unit)?> { null }

/** A screen's visible way back, top left: "Back" as a text link (system back does the same). */
@Composable
fun BackLink(onBack: () -> Unit, modifier: Modifier = Modifier) {
    TextLink("Back", modifier.offset(x = (-8).dp), onClick = onBack)
}

@Composable
fun TextLink(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = NotebookText.secondary.copy(color = Ink.label), textAlign = TextAlign.Center)
    }
}

/** A whole-row choice: yellow fill when picked. */
@Composable
fun ChoiceRow(text: String, selected: Boolean, modifier: Modifier = Modifier, detail: String? = null, multi: Boolean = false, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Row(
        modifier
            .pressScale(press)
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(CardShape)
            .background(if (selected) Ink.accent else Ink.card)
            .border(CardBorder, Ink.ink, CardShape)
            .semantics { this.selected = selected }
            .clickable(interactionSource = press, indication = LocalIndication.current, role = if (multi) Role.Checkbox else Role.RadioButton, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(text, style = NotebookText.body)
            // Secondary blue is 3.2:1 on the yellow pick; ink is 5.6:1.
            if (detail != null) Text(detail, style = NotebookText.secondary.copy(color = if (selected) Ink.ink else Ink.secondary))
        }
    }
}

/** A small pill choice for the reflection chips. [multi]: one of several that can be on together (a checkbox). */
@Composable
fun Chip(text: String, selected: Boolean, enabled: Boolean = true, multi: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Box(
        modifier
            .pressScale(press)
            .heightIn(min = 48.dp)
            // Greyed while a session runs, for a choice that would loosen it.
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(if (selected) Ink.accent else Ink.card)
            .border(2.dp, Ink.ink, CircleShape)
            .semantics { this.selected = selected }
            .clickable(interactionSource = press, indication = LocalIndication.current, enabled = enabled, role = if (multi) Role.Checkbox else Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = NotebookText.body.copy(fontSize = NotebookText.secondary.fontSize))
    }
}

/** First-run progress: [step] of [total], drawn as a hand-ruled bar. */
@Composable
fun ProgressBar(step: Int, total: Int, modifier: Modifier = Modifier) {
    val fraction = (step.toFloat() / total).coerceIn(0f, 1f)
    Box(
        modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(CircleShape)
            .background(Ink.card)
            .border(2.dp, Ink.ink, CircleShape)
            .semantics { contentDescription = "Step $step of $total" },
    ) {
        Box(Modifier.fillMaxWidth(fraction).height(10.dp).clip(CircleShape).background(Ink.primary))
    }
}

@Composable
fun Checkmark(checked: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(26.dp)
            .clip(CardShape)
            .background(if (checked) Ink.accent else Ink.card)
            .border(2.dp, Ink.ink, CardShape),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) Text("✓", style = NotebookText.body.copy(fontSize = NotebookText.label.fontSize * 1.6f))
    }
}

/** The outlined pill for the second choice on a screen. */
@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Box(
        modifier
            .pressScale(press)
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(CircleShape)
            .background(Ink.card)
            .border(CardBorder, Ink.ink, CircleShape)
            .clickable(interactionSource = press, indication = LocalIndication.current, role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = NotebookText.button, color = Ink.ink, textAlign = TextAlign.Center)
    }
}

/** A small pill button inside a row: "allow". */
@Composable
fun SmallButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Box(
        modifier
            .pressScale(press)
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(Ink.primary)
            .border(2.dp, Ink.ink, CircleShape)
            .clickable(interactionSource = press, indication = LocalIndication.current, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = NotebookText.body, color = Ink.onPrimary)
    }
}

/** A done-state tag: "allowed". Not a button. */
@Composable
fun DoneTag(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(Ink.accent)
            .border(2.dp, Ink.ink, CircleShape)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("✓", style = NotebookText.body)
        Text(text, style = NotebookText.body)
    }
}

/** A dashed-outline aside, for notes that aren't a card's main point. */
@Composable
fun DashedNote(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .drawBehind {
                val stroke = 2.dp.toPx()
                drawRoundRect(
                    color = Ink.secondary,
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(14.dp.toPx()),
                    style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 6.dp.toPx()))),
                )
            }
            .padding(16.dp),
    ) {
        Text(text, style = NotebookText.secondary)
    }
}

/** The countdown ring: a light track with the time still to go drawn over it. */
@Composable
fun Ring(fraction: Float, modifier: Modifier = Modifier, color: Color = Ink.primary, content: @Composable () -> Unit) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val stroke = 18.dp.toPx()
            val inset = stroke / 2 + 3.dp.toPx()
            val arcSize = androidx.compose.ui.geometry.Size(size.minDimension - inset * 2, size.minDimension - inset * 2)
            val topLeft = Offset((size.width - arcSize.width) / 2, (size.height - arcSize.height) / 2)
            drawArc(Ink.line, 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
            drawArc(color, -90f, 360f * fraction.coerceIn(0f, 1f), false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            // The hand-drawn outline around the track.
            val outer = arcSize.width / 2 + stroke / 2
            drawCircle(Ink.ink, outer, center, style = Stroke(2.5.dp.toPx()))
            drawCircle(Ink.ink, outer - stroke, center, style = Stroke(2.5.dp.toPx()))
        }
        content()
    }
}

/** A labelled text field on a card: email or password. */
@Composable
fun NotebookField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    password: Boolean = false,
    email: Boolean = false,
    modifier: Modifier = Modifier,
    number: Boolean = false,
) {
    Column(modifier.fillMaxWidth()) {
        Label(label)
        androidx.compose.foundation.text.BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = NotebookText.body,
            cursorBrush = androidx.compose.ui.graphics.SolidColor(Ink.ink),
            visualTransformation = if (password) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = when {
                    password -> androidx.compose.ui.text.input.KeyboardType.Password
                    email -> androidx.compose.ui.text.input.KeyboardType.Email
                    number -> androidx.compose.ui.text.input.KeyboardType.Number
                    else -> androidx.compose.ui.text.input.KeyboardType.Text
                },
                autoCorrectEnabled = false,
            ),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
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
                ) { inner() }
            },
        )
    }
}

/**
 * A primary button you hold, not tap: ink soaks across it over [holdMs], letting go early drains it, and a full hold
 * calls [onHeld] once. Screen readers get a plain click action instead ([a11yLabel]).
 */
@Composable
fun HoldButton(text: String, holdMs: Long, a11yLabel: String, modifier: Modifier = Modifier, onHeld: () -> Unit) {
    var progress by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val press = remember { MutableInteractionSource() }
    val done = {
        if (!held) {
            held = true
            onHeld()
        }
    }
    Box(
        modifier
            .pressScale(press)
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(CircleShape)
            .background(Ink.primary)
            .drawBehind {
                // Ink from the left, its edge a little soft, like a nib held on paper.
                val w = size.width * progress
                drawRect(Ink.ink.copy(alpha = 0.32f), size = size.copy(width = w))
                if (progress in 0.001f..0.999f) drawRect(Ink.ink.copy(alpha = 0.16f), topLeft = androidx.compose.ui.geometry.Offset(w, 0f), size = size.copy(width = 6.dp.toPx()))
            }
            .border(CardBorder, Ink.ink, CircleShape)
            .pointerInput(Unit) {
                detectTapGestures(onPress = { offset ->
                    if (held) return@detectTapGestures
                    val p = androidx.compose.foundation.interaction.PressInteraction.Press(offset)
                    press.tryEmit(p)
                    val hold = scope.launch {
                        val start = withFrameMillis { it }
                        while (progress < 1f) withFrameMillis { t -> progress = ((t - start) / holdMs.toFloat()).coerceAtMost(1f) }
                        done()
                    }
                    tryAwaitRelease()
                    press.tryEmit(androidx.compose.foundation.interaction.PressInteraction.Release(p))
                    if (!held) {
                        hold.cancel()
                        progress = 0f
                    }
                })
            }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                onClick(label = a11yLabel) { done(); true }
            }
            .padding(horizontal = 24.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = NotebookText.button, color = Ink.onPrimary, textAlign = TextAlign.Center)
    }
}

/** Page's fixed bottom area (Done, Skip …): tests check nothing scrolls into it. */
const val PAGE_BOTTOM = "page-bottom"

/**
 * While [scroll] has more below, the last [fade] of the scrolling part fades out instead of being sliced at the
 * fixed area under it. Scrolled to the end, nothing fades. Goes before verticalScroll, so it sees the viewport.
 */
fun Modifier.fadeWhenMore(scroll: androidx.compose.foundation.ScrollState, fade: androidx.compose.ui.unit.Dp = 36.dp): Modifier =
    this
        .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            if (scroll.canScrollForward) {
                val h = fade.toPx().coerceAtMost(size.height / 3)
                drawRect(
                    androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - h, endY = size.height),
                    topLeft = Offset(0f, size.height - h),
                    size = androidx.compose.ui.geometry.Size(size.width, h),
                    blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                )
            }
        }

/**
 * Settings and the sign-in pages: Back pinned at the top, inside the safe area, above a scrolling column. In
 * landscape the page is short and scrolls; Back used to scroll off and sit cut under the status bar. The status
 * bar's height counts even while it's hidden, so Back never lands under it.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun PinnedBackPage(onBack: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .paperGrid()
            .windowInsetsPadding(
                androidx.compose.foundation.layout.WindowInsets.safeDrawing
                    .union(androidx.compose.foundation.layout.WindowInsets.statusBarsIgnoringVisibility),
            ),
    ) {
        if (onBack != null) {
            Box(Modifier.fillMaxWidth().testTag(PINNED_BACK).padding(start = 22.dp, end = 22.dp, top = 8.dp)) { BackLink(onBack) }
        }
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(androidx.compose.foundation.rememberScrollState())
                .padding(horizontal = 22.dp, vertical = if (onBack != null) 8.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
    }
}

const val PINNED_BACK = "pinned-back"
