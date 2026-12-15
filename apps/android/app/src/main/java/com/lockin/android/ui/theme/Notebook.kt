package com.lockin.android.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.lockin.android.R

/** The Notebook theme from apps/web/src/theme/tokens.css, with the Android decisions from Phase 0. */
object Ink {
    val paper = Color(0xFFFBF7EA)
    val grid = Color(0x386A9BD8) // rgba(106,155,216,0.22)
    val ink = Color(0xFF2F4A6D)
    val card = Color(0xFFFFFFFF)
    val primary = Color(0xFF6A9BD8)
    // On the primary fill: #2F4A6D is 3.1:1 there, this is 4.6:1 (web's --accent-ink).
    val onPrimary = Color(0xFF1F3149)
    val accent = Color(0xFFF5C64A)
    val secondary = Color(0xFF5A6F8A)
    val label = Color(0xFF4A6FA0)
    val line = Color(0xFFB9CBE3)
    val pink = Color(0xFFF7A8B8)
    val red = Color(0xFFE8503A)
    val orange = Color(0xFFF0923B)
}

val PatrickHand = FontFamily(Font(R.font.patrick_hand_regular))

// One variable file for both weights; variation settings work from API 26, our minSdk.
@OptIn(ExperimentalTextApi::class)
val Nunito = FontFamily(
    Font(R.font.nunito_variable, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
    Font(R.font.nunito_variable, FontWeight.ExtraBold, variationSettings = FontVariation.Settings(FontVariation.weight(800))),
)

/** Every corner slightly different so nothing looks machined (web's --radius-2xl). */
val CardShape = RoundedCornerShape(topStart = 14.dp, topEnd = 16.dp, bottomEnd = 13.dp, bottomStart = 17.dp)
val CardBorder = 2.5.dp

object NotebookText {
    val h1 = TextStyle(fontFamily = PatrickHand, fontSize = 34.sp, lineHeight = 38.sp, color = Ink.ink)
    val big = TextStyle(fontFamily = PatrickHand, fontSize = 56.sp, lineHeight = 60.sp, color = Ink.ink)
    val body = TextStyle(fontFamily = PatrickHand, fontSize = 21.sp, lineHeight = 27.sp, color = Ink.ink)
    val secondary = body.copy(fontSize = 19.sp, lineHeight = 24.sp, color = Ink.secondary)
    val button = TextStyle(fontFamily = PatrickHand, fontSize = 22.sp, lineHeight = 26.sp)
    // Web's Notebook labels: no uppercase, ~0.02em.
    val label = TextStyle(fontFamily = Nunito, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, letterSpacing = 0.02.em, color = Ink.label)
}

@Composable
fun NotebookTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Ink.primary,
            onPrimary = Ink.onPrimary,
            secondary = Ink.accent,
            background = Ink.paper,
            onBackground = Ink.ink,
            surface = Ink.card,
            onSurface = Ink.ink,
            outline = Ink.ink,
        ),
        typography = Typography(
            bodyLarge = NotebookText.body,
            bodyMedium = NotebookText.body,
            bodySmall = NotebookText.secondary,
            labelLarge = NotebookText.button,
            labelSmall = NotebookText.label,
            headlineMedium = NotebookText.h1,
        ),
    ) {
        // Every screen's motion, or a 120 ms fade each with "remove animations" on (ui/Motion.kt).
        androidx.compose.runtime.CompositionLocalProvider(com.lockin.android.ui.LocalMotion provides com.lockin.android.ui.rememberMotion(), content = content)
    }
}
