package com.lockin.android.parrot

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lockin.android.ui.theme.CardBorder
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.NotebookText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Home's parrot saying a line: where he is and what he plays, [ms] after it began. Pure; [HomeParrot] draws it. */
class SpeechWalk(private val sheet: ParrotSheet, /** How far he walks, px at the sheet's scale. */ private val distance: Float) {

    /** [at]: 0 at his place in the middle, 1 at the left. [left]: facing left, as he does at rest. */
    data class Moment(val pick: Pick, val at: Float, val left: Boolean, val bubble: Boolean)

    private val walk = sheet.row("walk")
    /** At the art's own speed (meta.walkSpeed: 10 px a frame), so his feet don't slide. */
    val walkMs: Long = (distance / PX_PER_FRAME * 1000 / walk.fps).toLong().coerceAtLeast(1)
    val totalMs: Long = SETTLE_MS + walkMs + SAY_MS + walkMs

    private fun frame(row: String, ms: Long) = sheet.row(row).let { Pick(row, (ms * it.fps / 1000).toInt() % it.rects.size) }

    /** Null once he's back in the middle. */
    fun at(ms: Long): Moment? {
        var t = ms
        if (t < SETTLE_MS) return Moment(Pick("idle", 0), 0f, left = true, bubble = false)
        t -= SETTLE_MS
        if (t < walkMs) return Moment(frame("walk", t), t.toFloat() / walkMs, left = true, bubble = false)
        t -= walkMs
        // He turns to the bubble; the beak moves while a line that long is said, then he waits.
        if (t < SAY_MS) return Moment(if (t < TALK_MS) frame("talk", t) else frame("idle", t), 1f, left = false, bubble = true)
        t -= SAY_MS
        if (t < walkMs) return Moment(frame("walk", t), 1f - t.toFloat() / walkMs, left = false, bubble = false)
        return null
    }

    companion object {
        const val SETTLE_MS = 600L
        const val SAY_MS = 5_000L
        const val TALK_MS = 2_400L
        private const val PX_PER_FRAME = 10f
    }
}

/** Tests find the bubble by this tag. */
const val SPEECH_TAG = "parrot-speech"

private const val MAX_SCALE = 1.5f
private const val MIN_SCALE = 0.6f
/** The branch's plain stretch, px in its picture: this part is drawn longer, so he has room to walk. */
private const val PLAIN_FROM = 20
private const val PLAIN_TO = 68
private const val LONGER = 60
/** Away from his place his feet are on top of the bark, not gripped round it. */
private const val ON_TOP_DY = -7
/** Between his tail or beak and the screen's edge or the bubble. */
private const val GAP_PX = 10

/**
 * Home's L.White, in the middle of a longer branch, as big as the width and [room] allow. At rest he is [LWhite]: tap,
 * pet, drag. With a [line]: he walks to the left, turns, says it in a bubble on the right for 5 s and walks back;
 * until then he can't be touched. With animations off he stays where he is and only the bubble shows, above him.
 * [onSaid] when he is back.
 */
@Composable
fun HomeParrot(line: String?, onSaid: () -> Unit, act: Act, room: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val assets = remember { ParrotAssets.get(context) }
    val still = remember { ParrotAssets.animationsOff(context) }
    val perch = assets.perch
    val m = assets.sheet.meta
    val said by rememberUpdatedState(onSaid)
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.TopStart) {
        // With animations off the bubble goes above his head, so that room is kept free.
        val above = if (still) 48.dp else 0.dp
        val k = minOf(MAX_SCALE, maxWidth / 240.dp, (room - above) / sceneDp(perch.height, assets.scale)).coerceAtLeast(MIN_SCALE)
        fun d(px: Float): Dp = (px / assets.scale).toFloat().dp * k
        // Facing right his tail reaches this far left of his feet, and his beak this far right.
        val tail = m.cell.w - m.branch.birdFeetX - CELL_LEFT_INK
        val beak = CELL_RIGHT_INK - (m.cell.w - m.branch.birdFeetX)
        val middle = maxWidth / 2
        val stand = d((tail + GAP_PX).toFloat())
        val distance = ((middle - stand).coerceAtLeast(0.dp) / k).value * assets.scale.toFloat()
        val walk = remember(distance) { SpeechWalk(assets.sheet, distance) }
        var moment by remember(line) { mutableStateOf(if (line == null) null else if (still) SpeechWalk.Moment(Pick("idle", 0), 0f, left = true, bubble = true) else walk.at(0)) }
        var decoded by remember { mutableStateOf(0) }
        LaunchedEffect(line) {
            if (line == null) return@LaunchedEffect
            if (still) {
                // Plain time: animation clocks are off.
                kotlinx.coroutines.delay(SpeechWalk.SAY_MS)
            } else {
                val from = withFrameMillis { it }
                while (true) {
                    val next = walk.at(withFrameMillis { it } - from) ?: break
                    val index = assets.sheet.index(next.pick.row, next.pick.frame)
                    if (!assets.ready(index)) withContext(Dispatchers.IO) { assets.load(index) }
                    decoded++
                    moment = next
                }
            }
            moment = null
            said()
        }

        val sceneLeft = middle - d((perch.cellLeft() + m.branch.birdFeetX).toFloat())
        Box(Modifier.fillMaxWidth().height(sceneDp(perch.height, assets.scale) * k + above)) {
            Canvas(Modifier.fillMaxSize()) {
                val f = k * density / assets.scale.toFloat()
                longBranch(assets, sceneLeft.toPx(), above.toPx(), f)
                val now = moment
                if (now != null && !still) {
                    decoded.let { }
                    // Away from his place he stands on the bark: the grip is cut from the branch there and fits nowhere else.
                    val home = now.pick.row == "idle" && now.at == 0f
                    val ops = perch.ops(now.pick.row, now.pick.frame).mapNotNull { op ->
                        when (op.piece) {
                            Piece.Branch -> null
                            Piece.Grip -> op.takeIf { home }
                            Piece.Bird -> if (home) op else op.facing(now.left, m.cell.w, m.branch.birdFeetX).let { it.copy(y = it.y + ON_TOP_DY) }
                            Piece.Shadow -> op
                        }
                    }
                    translate(sceneLeft.toPx() - now.at * distance * f, above.toPx()) {
                        drawScene(assets, ops, assets.sheet.index(now.pick.row, now.pick.frame), f)
                    }
                }
            }
            if (moment == null || still) Box(Modifier.offset(sceneLeft, above)) {
                LWhite(act, screen = "home", scale = k, interactive = moment == null, branch = false)
            }
            val show = moment?.bubble == true
            val fade by animateFloatAsState(if (show) 1f else 0f, tween(if (still) 0 else 150, easing = LinearEasing), label = "bubble")
            // Kept for the fade out.
            var text by remember { mutableStateOf(line) }
            if (line != null) text = line
            if (text != null && (show || fade > 0f)) {
                // His beak, facing right at the left end, or (animations off) the top of his head in the middle.
                val beakY = d((perch.cellTop("talk") + BEAK_Y).toFloat())
                val headTop = above + d((perch.cellTop("idle") + HEAD_TOP).toFloat())
                val from = stand + d((beak + GAP_PX).toFloat())
                SpeechBubble(
                    text!!, toBeak = !still,
                    Modifier
                        .layout { measurable, c ->
                            val edge = 12.dp.roundToPx()
                            val left = if (still) edge else from.roundToPx()
                            val p = measurable.measure(Constraints(maxWidth = (c.maxWidth - left - edge).coerceAtLeast(0)))
                            layout(0, 0) {
                                if (still) p.place(((c.maxWidth - p.width) / 2), (headTop.roundToPx() - p.height))
                                // Its tail stays level with his beak: most of a tall bubble goes above it.
                                else p.place(left, beakY.roundToPx() - (p.height * TAIL_AT).roundToInt())
                            }
                        }
                        .graphicsLayer { alpha = if (show && still) 1f else fade },
                )
            }
        }
    }
}

// Where the art is inside a cell, px at 2x, over the rows he stands in (idle, walk, talk): ink from 42 to 299 wide.
private const val CELL_LEFT_INK = 42
private const val CELL_RIGHT_INK = 299
private const val BEAK_Y = 78
private const val HEAD_TOP = 36
/** How far down the bubble its tail is. */
private const val TAIL_AT = 0.55f

/** The branch scene draws him mirrored, facing left; facing right the same feet stay where they are. */
private fun DrawOp.facing(left: Boolean, cellW: Int, feetX: Int): DrawOp =
    if (left) this else copy(x = x + feetX - (cellW - feetX), mirrored = false)

/** The branch, its plain stretch drawn [LONGER] px longer to the left; everything from there right is as it was. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.longBranch(assets: ParrotAssets, left: Float, top: Float, f: Float) {
    val perch = assets.perch
    val b = assets.sheet.meta.branch
    val image = assets.branch.asImageBitmap()
    fun piece(from: Int, to: Int, x: Int, w: Int) {
        val x0 = (left + (perch.branchLeft + x) * f).roundToInt()
        val x1 = (left + (perch.branchLeft + x + w) * f).roundToInt()
        drawImage(
            image, srcOffset = IntOffset(from, 0), srcSize = IntSize(to - from, b.h),
            dstOffset = IntOffset(x0, (top + perch.branchTop * f).roundToInt()), dstSize = IntSize(x1 - x0, (b.h * f).roundToInt()),
        )
    }
    piece(0, PLAIN_FROM, -LONGER, PLAIN_FROM)
    piece(PLAIN_FROM, PLAIN_TO, PLAIN_FROM - LONGER, PLAIN_TO - PLAIN_FROM + LONGER)
    piece(PLAIN_TO, b.w, PLAIN_TO, b.w - PLAIN_TO)
}

/** A notebook speech bubble: its tail points left, at his beak, or down, at his head. Read out when it appears. */
@Composable
private fun SpeechBubble(text: String, toBeak: Boolean, modifier: Modifier) {
    val tail = 12.dp
    Text(
        text,
        style = NotebookText.body.copy(fontSize = 19.sp, lineHeight = 23.sp),
        modifier = modifier
            .testTag(SPEECH_TAG)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .drawBehind {
                val line = CardBorder.toPx()
                val t = tail.toPx()
                val box = Rect(if (toBeak) t else 0f, 0f, size.width, size.height - if (toBeak) 0f else t).deflate(line / 2)
                val body = Path().apply { addRoundRect(RoundRect(box, CornerRadius(14.dp.toPx()))) }
                val point = Path().apply {
                    if (toBeak) {
                        val y = size.height * TAIL_AT
                        moveTo(box.left + line, y - t * 0.7f); lineTo(line / 2, y); lineTo(box.left + line, y + t * 0.7f)
                    } else {
                        val x = size.width / 2
                        moveTo(x - t * 0.7f, box.bottom - line); lineTo(x, size.height - line / 2); lineTo(x + t * 0.7f, box.bottom - line)
                    }
                    close()
                }
                val whole = Path.combine(PathOperation.Union, body, point)
                drawPath(whole, Ink.card)
                drawPath(whole, Ink.ink, style = Stroke(line))
            }
            .padding(start = if (toBeak) tail else 0.dp, bottom = if (toBeak) 0.dp else tail)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    )
}
