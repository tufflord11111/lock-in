package com.lockin.android

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.widget.ImageView
import com.lockin.android.domain.BlockLines
import com.lockin.android.parrot.ParrotView

/**
 * The session's block screen, over a blocked app ([OverlayWindow]). It is focusable and full-screen, so it takes
 * touches and Back; Home still works and the service hides the overlay once the launcher is in front.
 */
class BlockOverlay(private val context: Context, private val onGoHome: () -> Unit = {}) {

    private val window = OverlayWindow(context)
    private val view: NotebookView? get() = window.page as? NotebookView

    val isShowing get() = window.isShowing

    /**
     * Shows the block screen, or updates its text if it's already up. Called every poll so the times stay current.
     * [firstLine] replaces the parrot's random line when the screen comes up ("study's waiting.", once a session).
     */
    fun show(appLabel: String, until: String, left: String, fuse: String? = null, parrot: Boolean = true, firstLine: String? = null) {
        view?.let {
            it.update(appLabel, until, left, fuse, parrot)
            return
        }
        val v = NotebookView(context, onGoHome).apply {
            if (firstLine != null) {
                setLine(firstLine)
            } else {
                // A new line each time the screen comes up.
                lastLine = BlockLines.next(lastLine, kotlin.random.Random.nextInt(BlockLines.LINES.size))
                setLine(BlockLines.LINES[lastLine])
            }
            update(appLabel, until, left, fuse, parrot)
        }
        window.add(v)
    }

    fun hide() = window.remove()

    /** Screen 13: lined paper, a lock, the parrot's line, the times, and two ways out. */
    private class NotebookView(context: Context, private val onGoHome: () -> Unit) : NotebookPage(context) {
        private val title = text(34f, PageColors.INK)
        private val line = text(20f, PageColors.SECONDARY)
        private val until = text(21f, PageColors.INK)
        private val left = text(19f, PageColors.SECONDARY)
        // Only while a bail-out fuse burns.
        private val fuse = text(19f, PageColors.INK).apply { visibility = GONE }
        private val parrot = ParrotView(context, com.lockin.android.parrot.Choreo.act(com.lockin.android.parrot.ParrotMoment.Block))

        init {
            addLock(ImageView(context).apply {
                setImageResource(R.drawable.ic_lock)
                imageTintList = ColorStateList.valueOf(PageColors.INK)
                contentDescription = null
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            // The parrot talks beside "{App} is blocked", its branch flush with the screen's right edge.
            addParrot(parrot)
            info.addView(title)
            info.addView(line)
            info.addView(until)
            info.addView(left)
            info.addView(fuse)
            actions.addView(android.view.View(context), LayoutParams(1, dp(20)))
            actions.addView(button("Go home", fill = PageColors.PRIMARY, textColor = PageColors.ON_PRIMARY) {
                // A reach resisted: counted for the finish screen.
                onGoHome()
                goHome()
            },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
            actions.addView(button("Open Lock-In", fill = Color.WHITE, textColor = PageColors.INK) {
                // Allowed from the background: holding "display over other apps" exempts us from the start limits.
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        fun setLine(text: String) {
            line.text = text
        }

        fun update(appLabel: String, untilText: String, leftText: String, fuseText: String?, showParrot: Boolean) {
            // GONE stops its frame callbacks too.
            parrot.visibility = if (showParrot && resources.configuration.fontScale < 1.5f) VISIBLE else GONE
            title.text = "$appLabel is blocked"
            until.text = untilText
            left.text = leftText
            fuse.text = fuseText ?: ""
            fuse.visibility = if (fuseText == null) GONE else VISIBLE
        }
    }

    companion object {
        // The last parrot line shown, across the session's and the limits' block screens.
        @Volatile
        var lastLine = -1
    }
}
