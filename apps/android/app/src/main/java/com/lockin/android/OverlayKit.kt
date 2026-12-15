package com.lockin.android

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat

/** The Notebook tokens (ui/theme/Notebook.kt), as View colours, for screens drawn over other apps. */
internal object PageColors {
    val PAPER = Color.rgb(0xFB, 0xF7, 0xEA)
    val GRID = Color.argb(0x38, 0x6A, 0x9B, 0xD8)
    val MARGIN = Color.argb(0x59, 0xE8, 0x50, 0x3A)
    val INK = Color.rgb(0x2F, 0x4A, 0x6D)
    val SECONDARY = Color.rgb(0x5A, 0x6F, 0x8A)
    val PRIMARY = Color.rgb(0x6A, 0x9B, 0xD8)
    val ON_PRIMARY = Color.rgb(0x1F, 0x31, 0x49)
    val LINE = Color.rgb(0xB9, 0xCB, 0xE3)
}

/**
 * One full-screen page added with TYPE_APPLICATION_OVERLAY, in a scroller so large text never pushes the buttons
 * off-screen. Plain Views: a ComposeView outside an Activity needs lifecycle and saved-state owners wired by hand.
 */
internal class OverlayWindow(private val context: Context) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private var root: ScrollView? = null
    var page: View? = null
        private set

    val isShowing get() = page != null

    /** False when the window couldn't be added (no overlay permission, or revoked). */
    fun add(v: View): Boolean {
        // Without the permission Android hides the window but addView can still succeed: don't pretend it's up.
        if (!android.provider.Settings.canDrawOverlays(context)) return false
        val scroll = object : ScrollView(context) {
            // The window's own shape, not the configuration: an app below can hold the screen in portrait while the
            // service's configuration still says landscape.
            override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                super.onSizeChanged(w, h, oldw, oldh)
                // After this layout pass: changing the page's arrangement in the middle of one leaves stale text.
                val wide = w > h
                post { if ((v as? NotebookPage)?.shape(wide) == true) requestApplyInsets() }
            }
        }.apply {
            isFillViewport = true
            setBackgroundColor(PageColors.PAPER)
            addView(v, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            // The paper reaches the edges; the words and buttons stay inside the system bars and the cutout.
            setOnApplyWindowInsetsListener { view, insets ->
                val density = view.resources.displayMetrics.density
                val pad = (32 * density).toInt()
                // On its side the height is short: less paper above and below.
                val padV = if ((v as? NotebookPage)?.wide == true) (16 * density).toInt() else pad
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                    v.setPadding(pad + bars.left, padV + bars.top, pad + bars.right, padV + bars.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(pad + insets.systemWindowInsetLeft, padV + insets.systemWindowInsetTop, pad + insets.systemWindowInsetRight, padV + insets.systemWindowInsetBottom)
                }
                insets
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE,
        ).apply {
            // Paper behind the status bar and any camera cutout, so nothing of the app below shows above it.
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
            } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        return try {
            wm.addView(scroll, params)
            page = v
            root = scroll
            true
        } catch (e: RuntimeException) {
            // Overlay permission revoked (BadTokenException / SecurityException).
            Log.e(TAG, "overlay addView failed", e)
            false
        }
    }

    fun remove() {
        root?.let { runCatching { wm.removeView(it) } }
        root = null
        page = null
    }
}

/**
 * Lined paper with a faint red margin, and the Notebook's text and pill buttons. A page puts its words in [info] and
 * its buttons in [actions]: one above the other, or side by side when the phone is on its side, so both stay in view
 * and every button can be tapped. It re-arranges itself if the phone turns while it's up.
 */
internal open class NotebookPage(context: Context) : LinearLayout(context) {
    protected val density = resources.displayMetrics.density
    private val font = ResourcesCompat.getFont(context, R.font.patrick_hand_regular)
    private val rule = Paint().apply { color = PageColors.GRID; strokeWidth = 1.5f * density }
    private val margin = Paint().apply { color = PageColors.MARGIN; strokeWidth = 1.5f * density }

    protected val info = column()
    protected val actions = column()
    private var lock: View? = null
    private var parrot: View? = null
    private var parrotIndex = 0

    /** Side by side when the window is wider than tall. Set by the window as it's sized. */
    var wide = landscape(resources.configuration)
        private set

    init {
        setWillNotDraw(false)
        setBackgroundColor(PageColors.PAPER)
        orientation = VERTICAL
        gravity = Gravity.CENTER
        val pad = (32 * density).toInt()
        setPadding(pad, pad, pad, pad)
        // The parrot's branch reaches through the padding to the screen's right edge.
        clipToPadding = false
        clipChildren = false
        addView(info)
        addView(actions)
        arrange()
    }

    /** True if that changed the arrangement. */
    fun shape(wide: Boolean): Boolean {
        if (wide == this.wide) return false
        this.wide = wide
        arrange()
        requestLayout()
        return true
    }

    private fun column() = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        clipToPadding = false
        clipChildren = false
    }

    /** The lock at the top of the words; left out on its side, where the height is short. */
    protected fun addLock(v: View) {
        lock = v
        info.addView(v, LayoutParams(dp(64), dp(64)).apply { bottomMargin = dp(16) })
        arrange()
    }

    /** The parrot: with the words, or over the buttons on its side. */
    protected fun addParrot(v: View) {
        parrot = v
        parrotIndex = info.childCount
        info.addView(v, parrotParams())
        arrange()
    }

    private fun parrotParams() = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = -dp(32) }

    private fun arrange() {
        val land = wide
        orientation = if (land) HORIZONTAL else VERTICAL
        info.layoutParams = if (land) LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(28) }
        else LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        actions.layoutParams = if (land) LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        else LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        lock?.visibility = if (land) GONE else VISIBLE
        parrot?.let { p ->
            val target = if (land) actions else info
            if (p.parent !== target) {
                (p.parent as? ViewGroup)?.removeView(p)
                if (land) actions.addView(p, 0, parrotParams()) else info.addView(p, parrotIndex.coerceAtMost(info.childCount), parrotParams())
            }
        }
    }

    protected fun dp(v: Int) = (v * density).toInt()

    protected fun text(sp: Float, color: Int) = TextView(context).apply {
        textSize = sp
        setTextColor(color)
        typeface = font
        gravity = Gravity.CENTER
        setPadding(0, 0, 0, dp(8))
    }

    /** The Notebook pill: 56dp tall, 2.5dp ink outline. */
    protected fun button(label: String, fill: Int, textColor: Int, onClick: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 22f
        typeface = font
        gravity = Gravity.CENTER
        setTextColor(textColor)
        minHeight = dp(56)
        isClickable = true
        isFocusable = true
        setPadding(dp(24), dp(12), dp(24), dp(12))
        background = GradientDrawable().apply {
            cornerRadius = 999f * density
            setColor(fill)
            setStroke((2.5f * density).toInt(), PageColors.INK)
        }
        setOnClickListener { onClick() }
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        }
    }

    /** A pill that can be greyed out, like PrimaryButton(enabled = false). */
    protected fun setPillEnabled(v: TextView, enabled: Boolean, fill: Int) {
        v.isEnabled = enabled
        (v.background as? GradientDrawable)?.apply {
            setColor(if (enabled) fill else PageColors.LINE)
            setStroke((2.5f * density).toInt(), if (enabled) PageColors.INK else PageColors.SECONDARY)
        }
    }

    protected fun goHome() {
        context.startActivity(
            android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_HOME)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    companion object {
        fun landscape(c: android.content.res.Configuration) = c.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    }

    override fun onDraw(canvas: Canvas) {
        val step = 34 * density
        var y = step
        while (y < height) {
            canvas.drawLine(0f, y, width.toFloat(), y, rule)
            y += step
        }
        val x = 48 * density
        canvas.drawLine(x, 0f, x, height.toFloat(), margin)
    }
}
