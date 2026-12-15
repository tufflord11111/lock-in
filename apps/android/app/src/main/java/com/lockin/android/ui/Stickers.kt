package com.lockin.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * The Notebook stickers, redrawn from apps/web/src/theme/stickers.tsx with the same shapes, colours and
 * viewBoxes. Decorative only: hidden from accessibility. The web die-cut white edge is a white under-stroke here.
 */

private val Line = Color(0xFF2B3A55)
private val White = Color.White

private fun path(d: String): Path = PathParser().parsePathString(d).toPath()

@Composable
private fun Sticker(viewW: Float, viewH: Float, width: Dp, modifier: Modifier, draw: DrawScope.() -> Unit) {
    Canvas(modifier.size(width, width * (viewH / viewW)).clearAndSetSemantics { }) {
        scale(size.width / viewW, size.height / viewH, pivot = Offset.Zero) { draw() }
    }
}

private fun DrawScope.fillWithEdge(p: Path, fill: Color, stroke: Float = 1.6f, edge: Boolean = true, alpha: Float = 1f) {
    if (edge) drawPath(p, White, alpha = alpha, style = Stroke(stroke + 3f, join = StrokeJoin.Round))
    drawPath(p, fill, alpha = alpha)
    drawPath(p, Line, alpha = alpha, style = Stroke(stroke, join = StrokeJoin.Round))
}

@Composable
fun FlowerSticker(modifier: Modifier = Modifier, width: Dp = 44.dp) = Sticker(44f, 44f, width, modifier) {
    translate(22f, 22f) {
        drawCircle(White, 19f, Offset.Zero)
        for (r in listOf(0f, 72f, 144f, 216f, 288f)) {
            rotate(r, pivot = Offset.Zero) {
                drawOval(Color(0xFFF6A5B7), Offset(-7.5f, -21f), Size(15f, 20f))
                drawOval(Color(0xFFFBC3CF), Offset(-4f, -18.5f), Size(8f, 12f))
            }
        }
        drawCircle(Color(0xFFF7C948), 6.5f, Offset.Zero)
        drawCircle(Line, 6.5f, Offset.Zero, style = Stroke(1.4f))
        drawCircle(Color(0xFFFFF3C4), 1.6f, Offset(-2f, -2f))
    }
}

@Composable
fun StarSticker(modifier: Modifier = Modifier, width: Dp = 40.dp) {
    val star = remember { path("M20 3.5 L24.9 14.2 L36.5 15.3 L27.8 23.1 L30.4 34.6 L20 28.7 L9.6 34.6 L12.2 23.1 L3.5 15.3 L15.1 14.2 Z") }
    Sticker(40f, 40f, width, modifier) {
        fillWithEdge(star, Color(0xFFF7C948))
        drawLine(Color(0xFFFFF3C4), Offset(15f, 17.5f), Offset(18f, 15.5f), 2.2f, StrokeCap.Round)
    }
}

@Composable
fun SunSticker(modifier: Modifier = Modifier, width: Dp = 44.dp) {
    val smile = remember { path("M18 25.5 Q22 28.5 26 25.5") }
    Sticker(44f, 44f, width, modifier) {
        for (r in 0 until 8) {
            rotate(r * 45f, pivot = Offset(22f, 22f)) {
                drawLine(Line, Offset(22f, 4f), Offset(22f, 8.5f), 1.6f, StrokeCap.Round)
            }
        }
        drawCircle(White, 12.5f, Offset(22f, 22f))
        drawCircle(Color(0xFFFFD166), 10.5f, Offset(22f, 22f))
        drawCircle(Line, 10.5f, Offset(22f, 22f), style = Stroke(1.6f))
        drawCircle(Line, 1.3f, Offset(18f, 21f))
        drawCircle(Line, 1.3f, Offset(26f, 21f))
        drawPath(smile, Line, style = Stroke(1.5f, cap = StrokeCap.Round))
        drawCircle(Color(0xCCF6A5B7), 1.6f, Offset(15.5f, 24.5f))
        drawCircle(Color(0xCCF6A5B7), 1.6f, Offset(28.5f, 24.5f))
    }
}

@Composable
fun CloudSticker(modifier: Modifier = Modifier, width: Dp = 56.dp) {
    val cloud = remember { path("M13 29 C5 29 4 18 12 17 C12 8 24 6 28 13 C31 7 44 8 42 18 C50 17 51 29 43 29 Z") }
    val shine = remember { path("M17 23 Q24 20 32 23") }
    Sticker(56f, 34f, width, modifier) {
        fillWithEdge(cloud, Color(0xFFDCEBFF))
        drawPath(shine, White, style = Stroke(2.4f, cap = StrokeCap.Round))
    }
}

@Composable
fun HeartSticker(modifier: Modifier = Modifier, width: Dp = 36.dp, alpha: () -> Float = { 1f }) {
    val heart = remember {
        path("M18 30 C6 21 3 15 3 10 C3 5 7 2.5 11 2.5 C14 2.5 16.5 4 18 6.5 C19.5 4 22 2.5 25 2.5 C29 2.5 33 5 33 10 C33 15 30 21 18 30 Z")
    }
    val shine = remember { path("M9 9 Q10.5 6 13.5 5.5") }
    Sticker(36f, 34f, width, modifier) {
        // The fade is in the paint, not a layer: a fading layer is cut at its parent's edge on some renderers.
        val a = alpha()
        fillWithEdge(heart, Color(0xFFF27D8E), alpha = a)
        drawPath(shine, Color(0xFFFFD1D9), alpha = a, style = Stroke(2.2f, cap = StrokeCap.Round))
    }
}

enum class TapeHue(val base: Color, val stripe: Color) {
    Mint(Color(0xFFBFE8D2), Color(0xFF8FD3B0)),
    Peach(Color(0xFFFFD6B8), Color(0xFFF7B98A)),
    Sky(Color(0xFFCFE2FF), Color(0xFF9EC3F5)),
}

/** Washi tape: a slightly skewed strip with diagonal stripes, 82% opaque. */
@Composable
fun TapeSticker(modifier: Modifier = Modifier, width: Dp = 84.dp, hue: TapeHue = TapeHue.Mint) {
    val strip = remember { path("M2 3 L82 1 L83 19 L1 21 Z") }
    Sticker(84f, 22f, width, modifier) {
        val clip = strip
        drawContext.canvas.save()
        drawContext.canvas.clipPath(clip)
        drawRect(hue.base.copy(alpha = 0.82f))
        var x = -22f
        while (x < 90f) {
            drawLine(hue.stripe.copy(alpha = 0.82f), Offset(x, 22f), Offset(x + 12.7f, 0f), 3f)
            x += 8f
        }
        drawContext.canvas.restore()
        drawPath(strip, White.copy(alpha = 0.5f), style = Stroke(1f))
    }
}

@Composable
fun PaperclipSticker(modifier: Modifier = Modifier, width: Dp = 18.dp) {
    val clip = remember { path("M13 10 V32 a4 4 0 0 1 -8 0 V8 a6 6 0 0 1 12 0 V34 a8 8 0 0 1 -16 0 V12") }
    Sticker(18f, 44f, width, modifier) {
        drawPath(clip, Color(0xFF5B7DB8), style = Stroke(2.2f, cap = StrokeCap.Round))
    }
}

@Composable
fun PencilSticker(modifier: Modifier = Modifier, width: Dp = 60.dp) {
    val tip = remember { path("M12 4 L3 9 L12 14 Z") }
    val lead = remember { path("M6.5 7.1 L3 9 L6.5 10.9 Z") }
    Sticker(60f, 18f, width, modifier) {
        drawRect(White, Offset(1.5f, 2.5f), Size(52f, 13f))
        drawRect(Color(0xFFFFD166), Offset(12f, 4f), Size(36f, 10f))
        drawRect(Line, Offset(12f, 4f), Size(36f, 10f), style = Stroke(1.4f))
        drawRect(Color(0xFFF6A5B7), Offset(44f, 4f), Size(8f, 10f))
        drawRect(Line, Offset(44f, 4f), Size(8f, 10f), style = Stroke(1.4f))
        fillWithEdge(tip, Color(0xFFF9E2B8), stroke = 1.4f, edge = false)
        drawPath(lead, Line)
        drawLine(Line.copy(alpha = 0.25f), Offset(18f, 9f), Offset(40f, 9f), 1f)
    }
}
