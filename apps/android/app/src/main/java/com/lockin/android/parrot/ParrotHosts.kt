package com.lockin.android.parrot

import androidx.compose.ui.platform.testTag

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/** One background thread for frame cuts, shared by both hosts. */
private val decodeThread = Executors.newSingleThreadExecutor { r -> Thread(r, "parrot-decode").apply { isDaemon = true } }

/** Scene px (at the sheet's scale) to dp: 1x art px is 1 dp. */
internal fun sceneDp(px: Int, scale: Double): Dp = (px / scale).toFloat().dp

/**
 * The perched parrot in a Compose screen. Decorative: no semantics, never focusable; [pettable] adds a bonus tap.
 * Animates only while the screen is resumed, and shows a still frame when animations are off.
 * [bleedEnd] pushes the scene that far past the end of its slot, so the branch can run off the screen edge from
 * inside a padded column (its end is rounded, so it also looks whole without).
 */
@Composable
fun Parrot(
    base: String,
    modifier: Modifier = Modifier,
    fidgets: List<String> = emptyList(),
    pettable: Boolean = false,
    bleedEnd: Dp = 0.dp,
    scale: Float = 1f,
    /** Rows played once, in order, before [base]. */
    intro: List<String> = emptyList(),
    /** How often a fidget breaks in. */
    fidgetEveryMs: LongRange = 6_000L..12_000L,
    /** The row whose frame 0 shows with animations off. */
    still: String = base,
) = Parrot(Act(base, intro, fidgets, still, fidgetEveryMs), modifier, pettable, bleedEnd, scale)

/** The parrot acting out [act] (see [Choreo]). */
@Composable
fun Parrot(
    act: Act,
    modifier: Modifier = Modifier,
    pettable: Boolean = false,
    bleedEnd: Dp = 0.dp,
    scale: Float = 1f,
) {
    val context = LocalContext.current
    val assets = remember { ParrotAssets.get(context) }
    val still = remember { ParrotAssets.animationsOff(context) }
    val player = remember(act) { ParrotPlayer.of(assets.sheet, act) }
    var pick by remember(act) { mutableStateOf(player.still()) }
    var decoded by remember { mutableIntStateOf(0) }
    var lastFrame by remember { mutableLongStateOf(0L) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val bleedPx = with(LocalDensity.current) { bleedEnd.roundToPx() }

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

    val perch = assets.perch
    var m = modifier
        .layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(bleedPx, 0) }
        }
        .size(sceneDp(perch.width, assets.scale) * scale, sceneDp(perch.height, assets.scale) * scale)
        .clearAndSetSemantics {}
    if (pettable && !still) m = m.pointerInput(player) { detectTapGestures { player.pet(lastFrame) } }

    Canvas(m) {
        decoded.let { } // redraw once the first frame is cut
        drawScene(assets, perch.ops(pick.row, pick.frame), assets.sheet.index(pick.row, pick.frame), size.width / perch.width)
    }
}

/** The perched scene's size at scale 1, in dp. */
@Composable
fun parrotSceneDp(): androidx.compose.ui.unit.DpSize {
    val assets = ParrotAssets.get(LocalContext.current)
    return androidx.compose.ui.unit.DpSize(sceneDp(assets.perch.width, assets.scale), sceneDp(assets.perch.height, assets.scale))
}

/** The largest scale, up to [maxScale], at which a scene [sceneWidth] wide fits [available] (plus the [bleedEnd] it may push past); null under [minScale]. */
fun fitScale(sceneWidth: Dp, available: Dp, bleedEnd: Dp, maxScale: Float, minScale: Float): Float? {
    if (sceneWidth <= 0.dp) return null
    val s = minOf(maxScale, (available + bleedEnd) / sceneWidth)
    return s.takeIf { it >= minScale }
}

/**
 * The parrot in whatever width it is given: as big as [maxScale] if it fits, smaller if not, and not at all below
 * [minScale] (then it would be a speck, or cut by the screen edge). Never wider than its slot plus [bleedEnd].
 */
@Composable
fun FittedParrot(act: Act, maxScale: Float, bleedEnd: Dp = 0.dp, minScale: Float = PARROT_MIN_SCALE, modifier: Modifier = Modifier) {
    val scene = parrotSceneDp()
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val s = fitScale(scene.width, maxWidth, bleedEnd, maxScale, minScale) ?: return@BoxWithConstraints
        // The tag sits on a plain box around it: the parrot itself has no semantics.
        androidx.compose.foundation.layout.Box(Modifier.testTag(PARROT_TAG)) { Parrot(act, bleedEnd = bleedEnd, scale = s) }
    }
}

/** Smaller than this, the bird is hidden rather than shrunk. */
const val PARROT_MIN_SCALE = 0.3f

/** Tests find a fitted parrot's slot by this tag. */
const val PARROT_TAG = "parrot"

internal fun DrawScope.drawScene(assets: ParrotAssets, ops: List<DrawOp>, index: Int, f: Float) {
    for (op in drawable(ops, assets.ready(index))) {
        val bmp: Bitmap = bitmapFor(assets, op, index) ?: continue
        val dst = IntOffset((op.x * f).toInt(), (op.y * f).toInt())
        val dstSize = IntSize((op.w * f).toInt(), (op.h * f).toInt())
        val srcSize = IntSize(bmp.width, srcHeight(bmp, op))
        if (op.mirrored) {
            val pivot = Offset(dst.x + dstSize.width / 2f, dst.y + dstSize.height / 2f)
            withTransform({ scale(-1f, 1f, pivot) }) { drawImage(bmp.asImageBitmap(), srcSize = srcSize, dstOffset = dst, dstSize = dstSize) }
        } else {
            drawImage(bmp.asImageBitmap(), srcSize = srcSize, dstOffset = dst, dstSize = dstSize)
        }
    }
}

/** The bitmap rows [op] draws: all of them, or the top part [DrawOp.keepH] names (the frame bitmap is one cell). */
private fun srcHeight(bmp: Bitmap, op: DrawOp): Int {
    val keep = op.keepH ?: return bmp.height
    val cellH = op.src?.h ?: return bmp.height
    return (bmp.height.toLong() * keep / cellH).toInt().coerceIn(1, bmp.height)
}

private fun bitmapFor(assets: ParrotAssets, op: DrawOp, index: Int): Bitmap? = when (op.piece) {
    Piece.Branch -> assets.branch
    Piece.Shadow -> assets.shadow
    Piece.Bird, Piece.Grip -> assets.cached(op.piece, index)
}

/**
 * The block screen's parrot: a plain View, since the block screen is a WindowManager view and has no Compose
 * lifecycle. Animates only while attached, shown and the window is visible; [act] is what it plays (talk).
 */
class ParrotView(context: Context, act: Act) : View(context) {

    constructor(context: Context, base: String) : this(context, Act(base))

    private val assets = ParrotAssets.get(context)
    private val still = ParrotAssets.animationsOff(context)
    private val player = ParrotPlayer.of(assets.sheet, act)
    private var pick = player.still()
    private val main = Handler(Looper.getMainLooper())
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val matrix = Matrix()
    private var running = false

    /** True while frames are being scheduled; for logs and drills. */
    val animating: Boolean get() = running

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isFocusable = false
        ensure(assets.sheet.index(pick.row, pick.frame))
    }

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            val p = player.at(frameTimeNanos / 1_000_000)
            val index = assets.sheet.index(p.row, p.frame)
            if (assets.ready(index)) {
                if (p != pick) {
                    pick = p
                    invalidate()
                }
            } else {
                ensure(index)
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun ensure(index: Int) {
        if (assets.ready(index)) return
        decodeThread.execute {
            assets.load(index)
            main.post { invalidate() }
        }
    }

    private fun update() {
        val should = !still && isAttachedToWindow && isShown && windowVisibility == VISIBLE
        if (should == running) return
        running = should
        android.util.Log.i(com.lockin.android.TAG, "parrot animating=$should")
        if (should) {
            player.start(System.nanoTime() / 1_000_000)
            Choreographer.getInstance().postFrameCallback(frame)
        } else {
            Choreographer.getInstance().removeFrameCallback(frame)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        update()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        update()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        update()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        update()
    }

    private val sceneF: Float get() = (resources.displayMetrics.density / assets.scale).toFloat()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = (assets.perch.width * sceneF).toInt()
        val h = (assets.perch.height * sceneF).toInt()
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), h)
    }

    override fun onDraw(canvas: Canvas) {
        val f = sceneF
        // Right-aligned: the scene ends at this view's right edge.
        val dx = width - assets.perch.width * f
        val index = assets.sheet.index(pick.row, pick.frame)
        for (op in drawable(assets.perch.ops(pick.row, pick.frame), assets.ready(index))) {
            val bmp = bitmapFor(assets, op, index) ?: continue
            val dst = RectF(dx + op.x * f, op.y * f, dx + (op.x + op.w) * f, (op.y + op.h) * f)
            matrix.reset()
            val keep = srcHeight(bmp, op)
            matrix.setRectToRect(RectF(0f, 0f, bmp.width.toFloat(), keep.toFloat()), dst, Matrix.ScaleToFit.FILL)
            if (op.mirrored) matrix.postScale(-1f, 1f, dst.centerX(), dst.centerY())
            canvas.save()
            canvas.clipRect(dst)
            canvas.drawBitmap(bmp, matrix, paint)
            canvas.restore()
        }
    }
}
