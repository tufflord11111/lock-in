package com.lockin.android.onboarding

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.lockin.android.cloud.DeviceLinks
import com.lockin.android.domain.Onboarding06Copy
import com.lockin.android.domain.OnboardingV2Copy
import com.lockin.android.parrot.Act
import com.lockin.android.parrot.LWhite
import com.lockin.android.ui.DeviceRow
import com.lockin.android.ui.PrimaryButton
import com.lockin.android.ui.TextLink
import com.lockin.android.ui.paperGrid
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawingPadding
import com.lockin.android.ui.theme.CardShape
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.NotebookText

// 0.6 first run (docs/redesign/0.6-REDESIGN.md, "Exact copy"). The apps picker, the session length,
// the permissions, the phone-maker steps and the first session are the pre-0.6 screens.

/** 1. Welcome: the parrot flies in and lands. Signing in is behind "I already have an account". */
@Composable
fun Welcome06Screen(showParrot: Boolean, onStart: () -> Unit, onSignIn: (() -> Unit)?) = Page(
    bottom = {
        PrimaryButton(Onboarding06Copy.GET_STARTED, onClick = onStart)
        if (onSignIn != null) TextLink(Onboarding06Copy.HAVE_ACCOUNT, Modifier.fillMaxWidth(), onClick = onSignIn)
    },
) {
    Text("Lock-In", style = NotebookText.secondary)
    Text(OnboardingV2Copy.WELCOME_TITLE, style = NotebookText.h1, modifier = Modifier.semantics { heading() })
    Text(OnboardingV2Copy.WELCOME_BODY, style = NotebookText.body)
    if (showParrot) Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
        LWhite(Act("idle", intro = listOf("fly", "land"), fidgets = listOf("idle_blink", "idle_preen")), flyFrom = DpOffset(180.dp, (-120).dp))
    }
}

/**
 * 9. Connect your laptop (new, skippable). The live status shows with device status on (DeviceWatch); "Email me the
 * link" opens the email app addressed to the signed-in user; signed out, the button signs in first. Once the laptop
 * is online the button is Next.
 */
@Composable
fun ConnectLaptop06Screen(
    laptop: DeviceLinks.Laptop?,
    email: String?,
    signedIn: Boolean,
    progressStep: Int?,
    onSignIn: () -> Unit,
    onNext: () -> Unit,
    showParrot: Boolean = true,
) = Page(
    progressStep,
    bottom = {
        val context = LocalContext.current
        when {
            laptop is DeviceLinks.Laptop.Online -> PrimaryButton(Onboarding06Copy.NEXT, onClick = onNext)
            !signedIn -> PrimaryButton(Onboarding06Copy.CONNECT_SIGN_IN, onClick = onSignIn)
            else -> PrimaryButton(Onboarding06Copy.CONNECT_EMAIL, onClick = { emailTheLink(context, email) })
        }
        if (laptop !is DeviceLinks.Laptop.Online) TextLink(Onboarding06Copy.CONNECT_SKIP, Modifier.fillMaxWidth(), onClick = onNext)
    },
) {
    Text(Onboarding06Copy.CONNECT_TITLE, style = NotebookText.h1, modifier = Modifier.semantics { heading() })
    Text(Onboarding06Copy.CONNECT_BODY, style = NotebookText.body)
    if (laptop != null) Row { DeviceRow(laptop) }
    LinkedDevicesArt(showParrot, Modifier.fillMaxWidth().padding(top = 24.dp))
}

/**
 * Connect your laptop's picture, no words: a phone and a laptop in the blue-paper sticker style (blue body, pale
 * screen, ink line, white die-cut edge), a dashed link between them, L.White standing on the laptop's lid.
 * Decorative: hidden from accessibility.
 */
@Composable
internal fun LinkedDevicesArt(showParrot: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.clearAndSetSemantics { }, contentAlignment = Alignment.TopCenter) {
        Box(Modifier.size(260.dp, 150.dp)) {
            androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
                val u = 1.dp.toPx()
                val line = Ink.ink
                val body = Ink.primary
                val screen = androidx.compose.ui.graphics.Color(0xFFDCEBFF)
                fun device(x: Float, y: Float, w: Float, h: Float, r: Float, fill: androidx.compose.ui.graphics.Color) {
                    val tl = androidx.compose.ui.geometry.Offset(x * u, y * u)
                    val sz = androidx.compose.ui.geometry.Size(w * u, h * u)
                    val cr = androidx.compose.ui.geometry.CornerRadius(r * u)
                    drawRoundRect(androidx.compose.ui.graphics.Color.White, tl, sz, cr, style = androidx.compose.ui.graphics.drawscope.Stroke(5f * u))
                    drawRoundRect(fill, tl, sz, cr)
                    drawRoundRect(line, tl, sz, cr, style = androidx.compose.ui.graphics.drawscope.Stroke(2f * u))
                }
                // The link: dashed, a little arc, a yellow knot in the middle.
                val link = androidx.compose.ui.graphics.Path().apply {
                    moveTo(88f * u, 100f * u)
                    quadraticTo(106f * u, 80f * u, 124f * u, 96f * u)
                }
                drawPath(
                    link, line,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        2f * u, cap = androidx.compose.ui.graphics.StrokeCap.Round,
                        pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5f * u, 5f * u)),
                    ),
                )
                val knot = androidx.compose.ui.geometry.Offset(106f * u, 89f * u)
                drawCircle(androidx.compose.ui.graphics.Color.White, 8.5f * u, knot)
                drawCircle(Ink.accent, 6.5f * u, knot)
                drawCircle(line, 6.5f * u, knot, style = androidx.compose.ui.graphics.drawscope.Stroke(2f * u))
                // Phone.
                device(30f, 62f, 52f, 80f, 10f, body)
                device(36f, 72f, 40f, 58f, 4f, screen)
                drawLine(line, androidx.compose.ui.geometry.Offset(50f * u, 67f * u), androidx.compose.ui.geometry.Offset(62f * u, 67f * u), 2f * u, androidx.compose.ui.graphics.StrokeCap.Round)
                // Laptop: the lid, its screen, then the base.
                device(130f, 60f, 110f, 70f, 8f, body)
                device(138f, 68f, 94f, 54f, 4f, screen)
                val base = androidx.compose.ui.graphics.Path().apply {
                    moveTo(120f * u, 130f * u); lineTo(250f * u, 130f * u); lineTo(258f * u, 140f * u); lineTo(112f * u, 140f * u); close()
                }
                drawPath(base, androidx.compose.ui.graphics.Color.White, style = androidx.compose.ui.graphics.drawscope.Stroke(5f * u, join = androidx.compose.ui.graphics.StrokeJoin.Round))
                drawPath(base, body)
                drawPath(base, line, style = androidx.compose.ui.graphics.drawscope.Stroke(2f * u, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            }
            // L.White standing on the lid's top edge (y 60), over its middle (x 185).
            val stand = com.lockin.android.parrot.lwhiteStand(birdWidth = 80.dp)
            if (showParrot) LWhite(
                Act("idle", fidgets = listOf("idle_blink")),
                Modifier.offset(x = 185.dp - stand.feetX, y = 60.dp - stand.feetY),
                perched = false,
                birdWidth = 80.dp,
                interactive = false,
            )
        }
    }
}

private val mailBody = Onboarding06Copy.CONNECT_MAIL_LINE_1 + "\n" + Onboarding06Copy.CONNECT_MAIL_LINE_2

/** The email app, to the user, with the link; with no email app, the share sheet. */
internal fun emailTheLink(context: Context, email: String?) {
    val mail = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
        .putExtra(Intent.EXTRA_SUBJECT, Onboarding06Copy.CONNECT_MAIL_SUBJECT)
        .putExtra(Intent.EXTRA_TEXT, mailBody)
    if (!email.isNullOrBlank()) mail.putExtra(Intent.EXTRA_EMAIL, arrayOf(email))
    try {
        context.startActivity(mail)
    } catch (e: ActivityNotFoundException) {
        val share = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, Onboarding06Copy.CONNECT_MAIL_SUBJECT)
            .putExtra(Intent.EXTRA_TEXT, mailBody)
        try {
            context.startActivity(Intent.createChooser(share, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            // Nothing on this phone can send it: the button does nothing, and Skip for now goes on.
        }
    }
}

/** 3. Apps: the same search and list as before, the calm words. The list takes the room; the button stays below. */
@Composable
fun Apps06Screen(blocked: Set<String>, progressStep: Int?, onToggle: (String) -> Unit, onNext: () -> Unit) {
    androidx.compose.foundation.layout.Column(
        Modifier.fillMaxSize().paperGrid().safeDrawingPadding().padding(horizontal = 22.dp, vertical = 16.dp),
    ) {
        com.lockin.android.ui.LocalBack.current?.let { com.lockin.android.ui.BackLink(it) }
        if (progressStep != null) {
            com.lockin.android.ui.ProgressBar(progressStep, LocalFirstRunSteps.current)
            androidx.compose.foundation.layout.Spacer(Modifier.height(16.dp))
        }
        Text(Onboarding06Copy.APPS_TITLE, style = NotebookText.h1, modifier = Modifier.semantics { heading() })
        androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
        AppPicker(blocked, onToggle, Modifier.weight(1f))
        androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
        PrimaryButton(com.lockin.android.domain.PickerCopy.button(blocked.size), enabled = blocked.isNotEmpty(), onClick = onNext)
        Text(
            Onboarding06Copy.APPS_SMALL,
            style = NotebookText.secondary,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

/** The parrot's sizes on the first-session screen, biggest first: the first one that's whole above the button. */
private val FIRST_PARROT = listOf(1f, 0.8f, 0.62f, 0.45f, 0f)

/** 11. First session: one line, then Lock in. The length is the one picked in first run. */
@Composable
fun FirstSession06Screen(
    apps: List<String>,
    minutes: Int,
    showParrot: Boolean,
    progressStep: Int?,
    onLockIn: () -> Unit,
    onNotNow: () -> Unit,
    /** Went on without a plan: what's free, and that the schedules just made are paused. */
    free: Boolean = false,
    schedules: Boolean = false,
) = Page(
    progressStep,
    fits = if (showParrot) FIRST_PARROT.size else 1,
    tightGap = 12.dp,
    bottom = {
        // The same hold-to-start button as Home: the first session is learned the way every later one starts.
        com.lockin.android.main.HoldToLockIn(minutes, enabled = true, onStart = onLockIn)
        TextLink(Onboarding06Copy.FIRST_NOT_NOW, Modifier.fillMaxWidth(), onClick = onNotNow)
    },
) {
    Text(Onboarding06Copy.FIRST_TITLE, style = NotebookText.h1, modifier = Modifier.semantics { heading() })
    Text(Onboarding06Copy.firstBody(minutes, apps.firstOrNull()), style = NotebookText.body)
    Text(Onboarding06Copy.FIRST_RULE, style = NotebookText.secondary)
    if (free) Text(
        com.lockin.android.domain.FreeCopy.FREE_LINE + if (schedules) " " + com.lockin.android.domain.FreeCopy.SCHEDULES_LINE else "",
        style = NotebookText.secondary,
    )
    val size = FIRST_PARROT[LocalFit.current]
    if (showParrot && size > 0f) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        LWhite(Act("idle", fidgets = listOf("idle_blink", "idle_preen")), scale = size)
    }
}
