package com.lockin.android.parrot

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.key
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.lockin.android.ui.HeartSticker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 0.6: the window area (px) L.White may be dragged in: on Home, the part between the header and the bottom button
 * (it's also what clips him). Without one: the window below the status bar, 96 dp clear of the navigation bar.
 */
val LocalParrotArea = androidx.compose.runtime.compositionLocalOf<androidx.compose.runtime.State<androidx.compose.ui.geometry.Rect?>?> { null }

/**
 * Off the branch he always stands on something real (the timer ring, a bar, the laptop's lid): his box's size and
 * where his feet are in it, so a screen can put the feet exactly on that surface. [row]: rows drawn a little lower on
 * the branch (meta.branch.rowDy, e.g. sleep) have their feet that much higher in the cell.
 */
data class LWhiteStand(val width: Dp, val height: Dp, val feetX: Dp, val feetY: Dp) {
    companion object {
        /** Off-branch box padding, px at the sheet's scale (LWhite's pad). */
        const val PAD = 8

        fun of(sheet: ParrotSheet, sheetScale: Double, k: Float, row: String): LWhiteStand {
            val m = sheet.meta
            fun d(px: Double) = (px / sheetScale).toFloat().dp * k
            return LWhiteStand(
                width = d(m.cell.w.toDouble()),
                height = d((m.cell.h + 2 * PAD).toDouble()),
                feetX = d(m.branch.birdFeetX.toDouble()),
                feetY = d(PAD + m.baseline - (m.branch.rowDy[row] ?: 0)),
            )
        }
    }
}

/** [LWhiteStand] for an off-branch L.White of [birdWidth] (or [scale]) playing [row]. */
@Composable
fun lwhiteStand(birdWidth: Dp? = null, scale: Float = 1f, row: String = "idle"): LWhiteStand {
    val context = LocalContext.current
    val (sheet, sheetScale) = remember { ParrotAssets.sheet(context) }
    val k = if (birdWidth != null) birdWidth / sceneDp(sheet.meta.cell.w, sheetScale) else scale
    return LWhiteStand.of(sheet, sheetScale, k, row)
}

/** Tests find L.White's bird layer by this tag. */
const val LWHITE_TAG = "lwhite"
const val HEART_TAG = "lwhite-heart"

/**
 * 0.6: L.White, the parrot you can touch (docs/spec/PARROT.md, "L.White's moves"). Tap: a happy hop. Long-press: pet
 * and a small heart. Drag ([screen] non-null): the drag row while held, kept inside LocalParrotArea; let go anywhere
 * and he flies back to his own place on that screen (the branch, the ring) and lands. Nothing is remembered. [perched] draws its branch; without, the bird stands alone (on the timer
 * ring). [flyFrom]: it flies in from there during the intro's takeoff and fly rows (RingStart). Reduce motion: still
 * frames, no flight (a fade instead), the heart only fades.
 */
@Composable
fun LWhite(
    act: Act,
    modifier: Modifier = Modifier,
    /** The key its dropped spot is kept under; null: it can't be dragged. */
    screen: String? = null,
    perched: Boolean = true,
    scale: Float = 1f,
    bleedEnd: Dp = 0.dp,
    flyFrom: DpOffset? = null,
    interactive: Boolean = true,
    /** Without the branch: the bird's width, instead of [scale]. */
    birdWidth: Dp? = null,
    /** False: whoever holds him draws the branch (Home's is longer). */
    branch: Boolean = true,
) {
    if (com.lockin.android.onboarding.LocalFitProbe.current) {
        // Only being measured (Page's versions): his box, empty.
        val size = if (perched) parrotSceneDp().let { androidx.compose.ui.unit.DpSize(it.width * scale, it.height * scale) }
        else lwhiteStand(birdWidth, scale).let { androidx.compose.ui.unit.DpSize(it.width, it.height) }
        androidx.compose.foundation.layout.Spacer(modifier.size(size))
        return
    }
    val context = LocalContext.current
    val density = LocalDensity.current
    val assets = remember { ParrotAssets.get(context) }
    val still = remember { ParrotAssets.animationsOff(context) }
    val player = remember(act) { ParrotPlayer.of(assets.sheet, act) }
    var pick by remember(act) { mutableStateOf(player.still()) }
    var decoded by remember { mutableIntStateOf(0) }
    var lastFrame by remember { mutableLongStateOf(0L) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()

    // The frame loop, as the plain Parrot host.
    LaunchedEffect(act, still) {
        withContext(Dispatchers.IO) { assets.load(assets.sheet.index(pick.row, pick.frame)) }
        decoded++
        if (still) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            withFrameMillis { player.start(it) }
            while (true) {
                val p = withFrameMillis { t ->
                    lastFrame = t
                    player.at(t)
                }
                val index = assets.sheet.index(p.row, p.frame)
                if (!assets.ready(index)) withContext(Dispatchers.IO) { assets.load(index) }
                pick = p
                delay(33)
            }
        }
    }

    // A finger has it: [dragging] changes twice per drag (composition), [dragAt] every pointer event and is read only
    // inside graphicsLayer, so following the finger never recomposes.
    var dragging by remember { mutableStateOf(false) }
    val dragAt = remember { mutableStateOf(Offset.Zero) }
    // Let go anywhere: he flies back from there to where he lives on this screen (the branch, the ring) and lands.
    var returning by remember { mutableStateOf(false) }
    val back = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    // The scene box's top-left in the window, kept without recomposing; and the area the bird may be dragged in.
    val origin = remember { floatArrayOf(0f, 0f) }
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val screenW = with(density) { config.screenWidthDp.dp.toPx() }
    val screenH = with(density) { config.screenHeightDp.dp.toPx() }
    val area = LocalParrotArea.current
    val statusTop = WindowInsets.statusBars.getTop(density)
    val navBottom = WindowInsets.navigationBars.getBottom(density)

    // The arrival: a flight from [flyFrom] during takeoff and fly; with reduce motion, a fade.
    val flight = remember(act) { Animatable(if (flyFrom != null) 0f else 1f) }
    LaunchedEffect(act, flyFrom, still) {
        if (flyFrom == null) return@LaunchedEffect
        val ms = if (still) 300 else Choreo.flightMs(assets.sheet, act).toInt().coerceAtLeast(1)
        flight.animateTo(1f, tween(ms, easing = LinearEasing))
    }
    // Hearts rise from above his head while he's petted, each 900 ms (only fade with reduce motion).
    val hearts = remember { androidx.compose.runtime.mutableStateListOf<Long>() }
    var heartId by remember { mutableLongStateOf(0L) }
    /** One at a time: while one rises, a rub adds no second. */
    fun heart() { if (hearts.isEmpty()) hearts.add(++heartId) }
    // Petted with a finger held on his back: he hops up so his face is above the finger ([petLift], px up).
    var petting by remember { mutableStateOf(false) }
    val petLift = remember { Animatable(0f) }
    // What he is doing on his own after a finger let go (coming down from a pet, flying back). A new touch replaces
    // it, so two endings never overlap and none is left half done: every one of them finishes on the branch.
    var ending by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    val perch = assets.perch
    val m = assets.sheet.meta
    // Without the branch: the bird's cell, with room for the rows that sit a little higher or lower.
    val pad = LWhiteStand.PAD
    val sceneW = if (perched) perch.width else m.cell.w
    val sceneH = if (perched) perch.height else m.cell.h + 2 * pad
    val bleedPx = with(density) { bleedEnd.roundToPx() }
    val k = if (birdWidth != null && !perched) birdWidth / sceneDp(m.cell.w, assets.scale) else scale
    /** From [from] (px off his place) back home: the fly row on the way, then land, then his own row again. */
    fun flyBack(from: Offset) {
        dragging = false
        returning = true
        ending?.cancel()
        ending = scope.launch {
            back.snapTo(from)
            val px = kotlin.math.hypot(from.x, from.y)
            if (!still && px > 1f) {
                player.hold(lastFrame, "fly")
                val ms = (px / with(density) { 1.dp.toPx() } * 1.6f).toInt().coerceIn(250, 700)
                back.animateTo(Offset.Zero, tween(ms, easing = androidx.compose.animation.core.FastOutSlowInEasing))
            } else {
                back.snapTo(Offset.Zero)
            }
            player.release(lastFrame, if (still) null else "land")
            returning = false
        }
    }

    /** Keeps the bird's cell inside [area]: below the status bar, above the bottom button, never off the sides. */
    fun clamp(d: Offset, f: Float): Offset {
        val a = area?.value ?: androidx.compose.ui.geometry.Rect(
            0f, statusTop.toFloat(), screenW, screenH - navBottom - with(density) { 96.dp.toPx() },
        )
        val left = origin[0] + (if (perched) perch.cellLeft() else 0) * f
        val top = origin[1] + (if (perched) perch.cellTop("drag") else pad) * f
        val w = m.cell.w * f
        val h = m.cell.h * f
        val x = d.x.coerceIn(a.left - left, (a.right - w - left).coerceAtLeast(a.left - left))
        val y = d.y.coerceIn(a.top - top, (a.bottom - h - top).coerceAtLeast(a.top - top))
        return Offset(x, y)
    }

    Box(
        modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) { placeable.place(bleedPx, 0) }
            }
            .size(sceneDp(sceneW, assets.scale) * k, sceneDp(sceneH, assets.scale) * k)
            .onGloballyPositioned {
                val p = it.positionInWindow()
                origin[0] = p.x; origin[1] = p.y
            }
            .clearAndSetSemantics {},
    ) {
        // At rest on the branch: one canvas, one coordinate system, branch, shadow, bird and grip together, so the
        // feet sit exactly on the branch's top at any density. Off the branch (a finger, a flight, a spot) the
        // canvas keeps only the branch and the bird moves on its own layer, never with a piece of branch.
        val onBranch = perched && !dragging && !returning && !petting && (flyFrom == null || flight.value >= 1f)
        if (perched) Canvas(Modifier.fillMaxSize()) {
            decoded.let { }
            val ops = perch.ops(pick.row, pick.frame).filter { (onBranch || it.piece == Piece.Branch || it.piece == Piece.Shadow) && (branch || it.piece != Piece.Branch) }
            drawScene(assets, ops, assets.sheet.index(pick.row, pick.frame), size.width / perch.width)
        }
        // The bird: its own layer, so it (and its touch area) can move off the branch.
        var bird = Modifier
            .fillMaxSize()
            .graphicsLayer {
                val at = (if (dragging) dragAt.value else if (returning) back.value else Offset.Zero) - Offset(0f, if (petting) petLift.value else 0f)
                val from = flyFrom?.let { Offset(it.x.toPx(), it.y.toPx()) } ?: Offset.Zero
                val t = flight.value
                if (still) {
                    alpha = t
                    translationX = at.x
                    translationY = at.y
                } else {
                    translationX = at.x + from.x * (1 - t)
                    translationY = at.y + from.y * (1 - t)
                }
            }
        // Inside the layer, so the tag's place is where he is drawn.
        bird = bird.testTag(LWHITE_TAG)
        if (interactive) bird = bird.pointerInput(screen, still) {
            val f = size.width.toFloat() / sceneW
            // Where his face is while petted (the pet row's loop stretch), px in this box, and how far up he may hop.
            val head = m.head["pet"]?.getOrNull(m.loops["pet"]?.from ?: 0) ?: m.head["idle"]?.firstOrNull()
            val maxLift = 72.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                // A tap, a drag (past the touch slop) or, held still for the long-press time, a pet.
                var moved: PointerInputChange? = null
                val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                        if (!c.pressed) return@withTimeoutOrNull true
                        if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop && screen != null) {
                            moved = c
                            return@withTimeoutOrNull false
                        }
                    }
                    @Suppress("UNREACHABLE_CODE") false
                }
                when {
                    up == true -> {
                        // A quick tap: the short pet and one heart.
                        if (!still && !returning) player.pet(lastFrame)
                        heart()
                    }
                    moved != null -> {
                        ending?.cancel()
                        // From wherever he is: on his way back, or still up from a pet.
                        dragAt.value = (if (returning) back.value else Offset.Zero) - Offset(0f, if (petting) petLift.value else 0f)
                        returning = false
                        petting = false
                        scope.launch { petLift.snapTo(0f) }
                        if (!still) player.hold(lastFrame, "drag")
                        dragging = true
                        moved!!.consume()
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) break
                            dragAt.value = clamp(dragAt.value + c.positionChange(), f)
                            c.consume()
                        }
                        flyBack(dragAt.value)
                    }
                    else -> {
                        // Held: petting. He hops up so his face sits just above the finger, eyes closing, leaning in;
                        // a heart as he is rubbed, one at a time; the finger up, he comes straight down and stands a moment longer.
                        ending?.cancel()
                        returning = false
                        petting = true
                        if (!still) player.petHold(lastFrame)
                        val faceBottom = head?.let {
                            ((if (perched) perch.cellTop("pet") else pad) + it.y + it.r).toFloat() * f
                        }
                        val lift = faceBottom?.let { (it - down.position.y + 6.dp.toPx()).coerceIn(0f, maxLift) } ?: 0f
                        scope.launch { if (still) petLift.snapTo(lift) else petLift.animateTo(lift, tween(180)) }
                        heart()
                        // The first heart came with the pet itself, at the long-press time.
                        var lastHeart = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) break
                            if (c.positionChange() != Offset.Zero && c.uptimeMillis - lastHeart >= 350) {
                                heart()
                                lastHeart = c.uptimeMillis
                            }
                            c.consume()
                        }
                        ending = scope.launch {
                            // Down on the branch at once: with no finger under him he never hangs in the air. Then he
                            // enjoys it a moment longer, standing, before the rest of the row.
                            if (still) petLift.snapTo(0f) else petLift.animateTo(0f, tween(180))
                            petting = false
                            delay(800)
                            if (!still) player.petRelease(lastFrame)
                        }
                    }
                }
            }
        }
        Box(bird) {
            Canvas(Modifier.fillMaxSize()) {
                decoded.let { }
                // On the branch the scene canvas draws the bird; this layer only holds the touch area then.
                val ops = (if (onBranch) emptyList() else perch.ops(pick.row, pick.frame).filter { it.piece == Piece.Bird })
                    .let { list ->
                        if (perched) list
                        // Off the branch he stands on a surface: front-facing rows still stop at his feet, the tail
                        // behind that surface (the ring, the bar), as on the branch.
                        else list.map { it.copy(x = it.x - perch.cellLeft(), y = it.y - perch.cellTop("") + pad) }
                    }
                drawScene(assets, ops, assets.sheet.index(pick.row, pick.frame), size.width / sceneW)
            }
            for (id in hearts) key(id) {
                val t = remember { Animatable(0f) }
                LaunchedEffect(Unit) {
                    t.animateTo(1f, tween(900, easing = LinearEasing))
                    hearts.remove(id)
                }
                // Above his head (the pet row's face), a little to either side, rising as it fades.
                val headAt = m.head["pet"]?.getOrNull(m.loops["pet"]?.from ?: 0)
                val sideways = if (id % 2L == 0L) -10.dp else 10.dp
                val heartW = 28.dp * k.coerceAtLeast(0.6f)
                val hx = headAt?.let { sceneDp(((if (perched) perch.cellLeft() else 0) + m.cell.w - it.x.toInt()), assets.scale) * k } ?: (sceneDp(sceneW, assets.scale) * k / 2)
                val hy = headAt?.let { sceneDp(((if (perched) perch.cellTop("pet") else pad) + (it.y - it.r).toInt()), assets.scale) * k } ?: 0.dp
                HeartSticker(
                    Modifier
                        .testTag(HEART_TAG)
                        .offset(x = hx - heartW / 2 + sideways, y = hy - heartW)
                        .graphicsLayer { translationY = if (still) 0f else -40.dp.toPx() * t.value },
                    width = heartW,
                    alpha = { val v = t.value; if (v < 0.2f) v / 0.2f else 1f - (v - 0.2f) / 0.8f },
                )
            }
        }
    }
}
