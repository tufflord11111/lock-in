package com.lockin.android.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToLong

/**
 * The app's motion, in one place. Press: scale 0.96 over 120 ms. Arrival: fade + 8 dp rise over 220 ms. Rewards
 * (counts, pops): a slight overshoot. With Android's "remove animations" on, every one of them is a 120 ms fade.
 */
object Motion {
    const val PRESS_SCALE = 0.96f
    const val PRESS_MS = 120
    const val ARRIVE_MS = 220
    const val ARRIVE_RISE_DP = 8f
    const val COUNT_MS = 900
    const val POP_MS = 320
    const val REDUCED_MS = 120
    /** Between cards arriving one after another. */
    const val STAGGER_MS = 40

    /** cubic-bezier(0.34, 1.56, 0.64, 1): past the end by a touch, then back. */
    val Overshoot: Easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)
}

/** What each motion is with animations on, or removed. */
data class MotionSpec(
    val reduced: Boolean,
    val pressScale: Float,
    val pressMs: Int,
    val arriveMs: Int,
    val riseDp: Float,
    /** 0: counts show their end value at once. */
    val countMs: Int,
    /** The smallest a pop starts from (1: no scale, only the fade). */
    val popFrom: Float,
    val popMs: Int,
    val staggerMs: Int,
) {
    val rewardEasing: Easing get() = if (reduced) LinearEasing else Motion.Overshoot
    val arriveEasing: Easing get() = if (reduced) LinearEasing else FastOutSlowInEasing

    companion object {
        val FULL = MotionSpec(false, Motion.PRESS_SCALE, Motion.PRESS_MS, Motion.ARRIVE_MS, Motion.ARRIVE_RISE_DP, Motion.COUNT_MS, 0.6f, Motion.POP_MS, Motion.STAGGER_MS)
        val REDUCED = MotionSpec(true, 1f, 0, Motion.REDUCED_MS, 0f, 0, 1f, Motion.REDUCED_MS, 0)

        fun of(animationsOff: Boolean) = if (animationsOff) REDUCED else FULL
    }
}

/** A count from 0 up to [target] at [fraction] of the way (0 to 1), eased with the overshoot. Never below 0. */
object CountUp {
    fun valueAt(target: Long, fraction: Float): Long =
        (target * Motion.Overshoot.transform(fraction.coerceIn(0f, 1f))).roundToLong().coerceAtLeast(0)
}

val LocalMotion = staticCompositionLocalOf { MotionSpec.FULL }

/** Android's "remove animations" (Settings, Accessibility): the animator scale is 0. */
fun animationsOff(context: android.content.Context): Boolean =
    android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/** Compose scales animations by the animator setting; at 0 our 120 ms fade would vanish, so it runs unscaled. */
private object Unscaled : MotionDurationScale {
    override val scaleFactor: Float get() = 1f
}

@Composable
fun rememberMotion(): MotionSpec {
    val context = LocalContext.current
    return remember { MotionSpec.of(animationsOff(context)) }
}

/** Scales to 0.96 while pressed, over 120 ms. Nothing with animations removed. */
@Composable
fun Modifier.pressScale(source: InteractionSource): Modifier {
    val m = LocalMotion.current
    if (m.pressScale == 1f) return this
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) m.pressScale else 1f, tween(m.pressMs), label = "press")
    return graphicsLayer { scaleX = s; scaleY = s }
}

/** Fades in and rises 8 dp over 220 ms when it first shows; [order] staggers cards one after another. */
@Composable
fun Modifier.arrive(order: Int = 0): Modifier {
    val m = LocalMotion.current
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(order.toLong() * m.staggerMs)
        withContext(Unscaled) { a.animateTo(1f, tween(m.arriveMs, easing = m.arriveEasing)) }
    }
    val rise = with(LocalDensity.current) { m.riseDp * density }
    return graphicsLayer {
        alpha = a.value
        translationY = (1f - a.value) * rise
    }
}

/** A reward's pop: grows in with the overshoot (or just fades in with animations removed). [key] restarts it. */
@Composable
fun Modifier.pop(key: Any? = Unit, enabled: Boolean = true, delayMs: Long = 0): Modifier {
    val m = LocalMotion.current
    if (!enabled) return this
    val a = remember(key) { Animatable(0f) }
    LaunchedEffect(key) {
        if (!m.reduced) delay(delayMs)
        withContext(Unscaled) { a.animateTo(1f, tween(m.popMs, easing = m.rewardEasing)) }
    }
    return graphicsLayer {
        val s = m.popFrom + (1f - m.popFrom) * a.value
        scaleX = s
        scaleY = s
        alpha = a.value.coerceIn(0f, 1f)
    }
}

/** 0 up to [target] over 900 ms with the overshoot; with animations removed, [target] at once. */
@Composable
fun countUp(target: Long): Long {
    val m = LocalMotion.current
    val f = remember(target) { Animatable(if (m.countMs == 0) 1f else 0f) }
    LaunchedEffect(target) { if (m.countMs > 0) f.animateTo(1f, tween(m.countMs, easing = LinearEasing)) }
    return CountUp.valueAt(target, f.value)
}
