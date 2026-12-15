package com.lockin.android

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.ImageView
import com.lockin.android.domain.BlockLines
import com.lockin.android.parrot.ParrotView

/** The screens the limits watcher draws over other apps: a used-up limit, and the pause before opening. */
class GuardOverlay(private val context: Context) {

    sealed interface Shown {
        val pkg: String
        data class Limit(override val pkg: String) : Shown
        data class Pause(override val pkg: String) : Shown
    }

    private val window = OverlayWindow(context)
    var shown: Shown? = null
        private set

    val isShowing get() = window.isShowing

    /** "you've used your 30 min of YouTube today. back tomorrow." True if it's up. */
    fun showLimit(pkg: String, text: String, parrot: Boolean): Boolean {
        val s = shown
        if (s is Shown.Limit && s.pkg == pkg && window.isShowing) return true
        hide()
        BlockOverlay.lastLine = BlockLines.next(BlockOverlay.lastLine, kotlin.random.Random.nextInt(BlockLines.LINES.size))
        if (!window.add(LimitPage(context, text, BlockLines.LINES[BlockOverlay.lastLine], parrot))) return false
        shown = Shown.Limit(pkg)
        return true
    }

    /** The pause: [seconds] of breathing, then "open anyway" turns on. "not now" is first and goes home. */
    fun showPause(pkg: String, opens: String, seconds: Int, parrot: Boolean, onNotNow: () -> Unit, onOpenAnyway: () -> Unit): Boolean {
        hide()
        if (!window.add(PausePage(context, opens, seconds, parrot, onNotNow, onOpenAnyway))) return false
        shown = Shown.Pause(pkg)
        return true
    }

    fun hide() {
        (window.page as? PausePage)?.stop()
        window.remove()
        shown = null
    }

    private class LimitPage(context: Context, title: String, lineText: String, showParrot: Boolean) : NotebookPage(context) {
        init {
            addLock(ImageView(context).apply {
                setImageResource(R.drawable.ic_lock)
                imageTintList = ColorStateList.valueOf(PageColors.INK)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            if (showParrot && resources.configuration.fontScale < 1.5f) addParrot(ParrotView(context, "talk"))
            info.addView(text(30f, PageColors.INK).apply { text = title })
            info.addView(text(20f, PageColors.SECONDARY).apply { text = lineText })
            actions.addView(View(context), LayoutParams(1, dp(20)))
            actions.addView(button("Go home", fill = PageColors.PRIMARY, textColor = PageColors.ON_PRIMARY) { goHome() },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
            actions.addView(button("Open Lock-In", fill = Color.WHITE, textColor = PageColors.INK) {
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
    }

    private class PausePage(
        context: Context,
        opens: String,
        seconds: Int,
        showParrot: Boolean,
        onNotNow: () -> Unit,
        onOpenAnyway: () -> Unit,
    ) : NotebookPage(context) {
        private val main = Handler(Looper.getMainLooper())
        private val breath = BreathView(context)
        private val count = text(40f, PageColors.INK)
        private val open = button("Open anyway", fill = Color.WHITE, textColor = PageColors.INK) { onOpenAnyway() }
        private var left = seconds

        private val tick = object : Runnable {
            override fun run() {
                left--
                if (left <= 0) {
                    count.text = ""
                    count.contentDescription = null
                    setPillEnabled(open, true, Color.WHITE)
                    open.text = "Open anyway"
                } else {
                    count.text = "$left"
                    open.text = "Open anyway ($left)"
                    main.postDelayed(this, 1_000)
                }
            }
        }

        init {
            if (showParrot && resources.configuration.fontScale < 1.5f) addParrot(ParrotView(context, "idle"))
            info.addView(text(30f, PageColors.INK).apply { text = "Breathe in. Breathe out." })
            info.addView(breath, LayoutParams(dp(120), dp(120)).apply { bottomMargin = dp(8) })
            count.text = "$seconds"
            info.addView(count)
            info.addView(text(21f, PageColors.SECONDARY).apply { text = opens })
            actions.addView(View(context), LayoutParams(1, dp(20)))
            actions.addView(button("Not now", fill = PageColors.PRIMARY, textColor = PageColors.ON_PRIMARY) {
                goHome()
                onNotNow()
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
            open.text = "Open anyway ($seconds)"
            setPillEnabled(open, false, Color.WHITE)
            actions.addView(open, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            main.postDelayed(tick, 1_000)
        }

        fun stop() {
            main.removeCallbacks(tick)
            breath.stop()
        }
    }

    /** A soft circle that grows on the in-breath and shrinks on the out-breath, 4 s a breath. Still when animations are off. */
    private class BreathView(context: Context) : View(context) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(0x55, 0x6A, 0x9B, 0xD8) }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = PageColors.INK
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * resources.displayMetrics.density
        }
        private var f = 0.6f
        private val anim = ValueAnimator.ofFloat(0.45f, 1f).apply {
            duration = 2_000
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                f = it.animatedValue as Float
                invalidate()
            }
        }

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (ValueAnimator.areAnimatorsEnabled()) anim.start()
        }

        override fun onDetachedFromWindow() {
            stop()
            super.onDetachedFromWindow()
        }

        fun stop() = anim.cancel()

        override fun onDraw(canvas: Canvas) {
            val r = minOf(width, height) / 2f * f - edge.strokeWidth
            canvas.drawCircle(width / 2f, height / 2f, r, fill)
            canvas.drawCircle(width / 2f, height / 2f, r, edge)
        }
    }
}
