package com.lockin.android.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp

/** The widest a column of content gets: tablets and foldables centre it, a phone on its side keeps buttons to it. */
const val MAX_CONTENT_DP = 600

/** Tablets and foldables (smallest width 600dp and up): the whole app is one centred column at most [MAX_CONTENT_DP]. */
object ScreenShape {
    fun capped(smallestWidthDp: Int): Boolean = smallestWidthDp >= MAX_CONTENT_DP

    /**
     * A phone on its side: wider than tall once a tablet's cap is applied. Focus, the session and Progress go to two
     * columns, and the tabs move to a rail down the side.
     */
    fun wide(widthDp: Int, heightDp: Int, smallestWidthDp: Int): Boolean {
        val w = if (capped(smallestWidthDp)) minOf(widthDp, MAX_CONTENT_DP) else widthDp
        return w > heightDp
    }
}

@Composable
fun isWide(): Boolean {
    val c = LocalConfiguration.current
    return ScreenShape.wide(c.screenWidthDp, c.screenHeightDp, c.smallestScreenWidthDp)
}

/** The app's root: on a tablet or foldable, the content is a centred column on paper. */
@Composable
fun AdaptiveRoot(content: @Composable () -> Unit) {
    if (!ScreenShape.capped(LocalConfiguration.current.smallestScreenWidthDp)) {
        content()
        return
    }
    Readable(content)
}

/** One column of content at most [MAX_CONTENT_DP] wide, centred on paper: no full-width buttons across a wide screen. */
@Composable
fun Readable(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().paperGrid(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = MAX_CONTENT_DP.dp).fillMaxHeight()) { content() }
    }
}
