package com.lockin.android.redesign

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lockin.android.ui.theme.CardShape
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.NotebookCard
import com.lockin.android.ui.theme.NotebookText
import com.lockin.android.ui.PrimaryButton
import com.lockin.android.ui.Ring
import com.lockin.android.ui.TextLink
import com.lockin.android.ui.paperGrid
import org.json.JSONObject

/**
 * 0.6 redesign, phase 1: static mockups of the screens in docs/redesign/0.6-REDESIGN.md, built from the app's own
 * theme and components with fake answers. Test code only: nothing here ships. The copy is the doc's, word for word.
 */
object Fake {
    const val PARROT = "L.White"
    const val HOURS_PER_DAY = 3.0 // "2–4 hours"
    val APPS = listOf("TikTok", "YouTube", "Instagram")
    const val WHY = "study"
    const val MINUTES = 25
    /** "Where else": laptop picked, so the laptop segment shows. */
    const val LAPTOP = true
    const val YEARLY = "S\$44.98"
    const val MONTHLY = "S\$7.98"

    /** The one number: hours a day × 7, and × 365 for the year. Half of the week is what "with" aims at. */
    val weekHours: Int get() = (HOURS_PER_DAY * 7).toInt()
    val yearHours: Int get() = (HOURS_PER_DAY * 365).toInt()
    val backHours: Int get() = weekHours / 2
}

/** One frame of a sprite row, without the branch: the bird alone (sleeping on the ring, flying, sad). */
@Composable
fun Bird(row: String, frame: Int = 0, width: Dp = 140.dp, mirrored: Boolean = false, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bmp = remember(row, frame) {
        val json = context.assets.open("parrot/parrot@2x.json").bufferedReader().use { JSONObject(it.readText()) }
        val frames = json.getJSONArray("frames")
        val f = (0 until frames.length()).map { frames.getJSONObject(it) }.first { it.getString("filename") == "${row}_$frame" }
            .getJSONObject("frame")
        val r = Rect(f.getInt("x"), f.getInt("y"), f.getInt("x") + f.getInt("w"), f.getInt("y") + f.getInt("h"))
        context.assets.open("parrot/parrot@2x.png").use {
            android.graphics.BitmapRegionDecoder.newInstance(it, false)!!.decodeRegion(r, BitmapFactory.Options())
        }.let { b: Bitmap ->
            if (!mirrored) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { preScale(-1f, 1f) }, true)
        }.asImageBitmap()
    }
    Image(bmp, contentDescription = null, modifier = modifier.width(width).height(width * (304f / 336f)))
}

/** A page: content that scrolls if it must, and the one button (plus a quiet link) always in view at the bottom. */
@Composable
fun Page(
    bottom: @Composable ColumnScope.() -> Unit = {},
    top: @Composable () -> Unit = {},
    gap: Dp = 14.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().paperGrid().padding(horizontal = 24.dp, vertical = 16.dp)) {
        top()
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) { content() }
        Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            bottom()
        }
    }
}

@Composable
fun Quiet(text: String) = TextLink(text, Modifier.fillMaxWidth()) {}

/** A quiet link at a 40 dp row (the paywall stacks two). */
@Composable
fun QuietSmall(text: String) = Box(Modifier.fillMaxWidth().height(40.dp), contentAlignment = Alignment.Center) {
    Text(text, style = NotebookText.secondary.copy(color = Ink.label), textAlign = TextAlign.Center)
}

@Composable
fun Small(text: String, modifier: Modifier = Modifier, center: Boolean = false) =
    Text(text, style = NotebookText.secondary.copy(fontSize = 16.sp, lineHeight = 20.sp), modifier = modifier,
        textAlign = if (center) TextAlign.Center else null)

/** "This phone · Laptop · online": the connected system, always in sight on Home and the session. */
@Composable
fun DeviceRow(laptop: String? = "Laptop · online", locked: Boolean = false, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        DevicePill(if (locked) "Phone · locked" else "This phone", on = true)
        if (laptop != null) DevicePill(laptop, on = true) else DevicePill(com.lockin.android.cloud.DeviceLinks.NOT_CONNECTED, on = false)
    }
}

@Composable
private fun DevicePill(text: String, on: Boolean) {
    Row(
        Modifier.border(BorderStroke(2.dp, if (on) Ink.ink else Ink.line), RoundedCornerShape(50)).background(Ink.card, RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(9.dp).background(if (on) Ink.primary else Ink.line, CircleShape))
        Spacer(Modifier.width(7.dp))
        Text(text, style = NotebookText.body.copy(fontSize = 17.sp, lineHeight = 20.sp, color = if (on) Ink.ink else Ink.secondary))
    }
}

/** Focus / Plan / Progress, shown only once unlocked. */
@Composable
private fun TabBar(progressNew: Boolean) {
    Row(Modifier.fillMaxWidth().background(Ink.card).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceAround) {
        for ((i, t) in listOf("Focus", "Plan", "Progress").withIndex()) {
            Box(contentAlignment = Alignment.TopEnd) {
                Text(
                    t,
                    style = NotebookText.body.copy(fontSize = 19.sp),
                    modifier = Modifier.background(if (i == 0) Ink.accent else Ink.card, RoundedCornerShape(50)).padding(horizontal = 16.dp, vertical = 6.dp),
                )
                if (i == 2 && progressNew) Box(Modifier.size(10.dp).offset(x = 2.dp).background(Ink.red, CircleShape))
            }
        }
    }
}

@Composable
private fun Gear() = Image(androidx.compose.ui.res.painterResource(com.lockin.android.R.drawable.ic_gear), contentDescription = "Settings", modifier = Modifier.size(28.dp))

// ---------------------------------------------------------------- Welcome

@Composable
fun WelcomeMock() = Page(bottom = {
    PrimaryButton("Get started") {}
    Quiet("I already have an account")
}) {
    Spacer(Modifier.height(24.dp))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Bird("fly", 2, width = 170.dp) }
    Text("One lock for your phone and your laptop.", style = NotebookText.h1)
    Text("Lock your phone and the scroll moves to the laptop. Lock-In locks both.", style = NotebookText.body)
    Small("Your other devices lock when they're online.")
}

// ---------------------------------------------------------------- Home

@Composable
fun HomeNewMock() = Column(Modifier.fillMaxSize().paperGrid()) {
    Page(top = { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Small("Good morning"); Gear() } }, bottom = {
        PrimaryButton("Lock in · ${Fake.MINUTES} min") {}
        Small("Tap the time to change it", center = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        DeviceRow(laptop = null)
    }) {
        Spacer(Modifier.height(30.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { com.lockin.android.parrot.Parrot("idle", scale = 1.1f) }
        Text("Ready when you are.", style = NotebookText.h1.copy(fontSize = 28.sp), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
fun HomeThreeMock() = Column(Modifier.fillMaxSize().paperGrid()) {
    Box(Modifier.weight(1f)) {
        Page(top = { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Small("3-day streak · 75 min this week"); Gear() } }, bottom = {
            PrimaryButton("Lock in · ${Fake.MINUTES} min") {}
            Small("Tap the time to change it", center = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            DeviceRow()
        }) {
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { com.lockin.android.parrot.Parrot("happy", scale = 1.0f) }
            Surface(color = Ink.accent, shape = CardShape, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("3 days in a row. ${Fake.PARROT} noticed.", style = NotebookText.body.copy(fontSize = 18.sp), modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
            }
            Small("New: Progress shows your honest minutes.", center = true, modifier = Modifier.fillMaxWidth())
        }
    }
    TabBar(progressNew = true)
}

// ---------------------------------------------------------------- Session

@Composable
fun SessionMock() = Page(
    top = { Small("‹ Back") },
    bottom = {
        DeviceRow(laptop = "Laptop · locked", locked = true)
        Spacer(Modifier.height(6.dp))
        Quiet("Need a break?")
    },
) {
    Spacer(Modifier.height(36.dp))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Ring(0.25f, Modifier.padding(top = 74.dp).size(250.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("18:42", style = NotebookText.big.copy(fontSize = 64.sp, lineHeight = 66.sp))
                Small("Until 10:12 am")
            }
        }
        // Landed on the ring and asleep.
        Bird("sleep", 1, width = 116.dp, modifier = Modifier.offset(y = 0.dp))
    }
    Text("For ${Fake.WHY}", style = NotebookText.body, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
}

// ---------------------------------------------------------------- Paywall

@Composable
private fun WeekToggle(with: Boolean) {
    Row(
        Modifier.fillMaxWidth().border(BorderStroke(2.5.dp, Ink.ink), RoundedCornerShape(50)).background(Ink.card, RoundedCornerShape(50)).padding(4.dp),
    ) {
        for ((i, t) in listOf("Without Lock-In", "With Lock-In").withIndex()) {
            val on = (i == 1) == with
            Text(
                t, style = NotebookText.body.copy(fontSize = 18.sp, lineHeight = 22.sp), textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f).background(if (on) (if (with) Ink.accent else Ink.line) else Ink.card, RoundedCornerShape(50)).padding(vertical = 8.dp),
            )
        }
    }
}

/** Today / the reminder day / the charge day, from the app's own reminder rule. */
data class Timeline(val remind: String, val charge: String, val price: String)

private val APP_COLOURS = listOf(Ink.red, Ink.orange, Ink.pink)
/** The half of the week that stays theirs: muted, not a failure colour. */
private val STILL_YOURS = androidx.compose.ui.graphics.Color(0xFFC9CED6)

/**
 * Mon–Sun, one bar a day from the daily-time answer (every day the same height: we only asked once).
 * [progress] 0 = Without: each bar in the picked apps' colours, plus, if the laptop was picked, a hatched cap with no
 * number (we never asked how much). 1 = With: the same bars, bottom half grey ("Still yours to use"), top half blue
 * ("Back for study"). In between, the bars recolour bottom-up and the cap fades: that is the toggle's animation.
 */
@Composable
private fun WeekStrip(progress: Float, laptop: Boolean, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(62.dp)) {
            val n = 7
            val gap = 8.dp.toPx()
            val w = (size.width - gap * (n - 1)) / n
            val cap = 20.dp.toPx()
            val bar = size.height - cap
            val top = size.height - bar
            val edge = 2.dp.toPx()
            fun box(c: androidx.compose.ui.graphics.Color, x: Float, y: Float, h: Float) =
                drawRect(c, androidx.compose.ui.geometry.Offset(x, y), androidx.compose.ui.geometry.Size(w, h))
            for (i in 0 until n) {
                val x = i * (w + gap)
                // Without: the apps' colours, stacked.
                val seg = bar / APP_COLOURS.size
                APP_COLOURS.forEachIndexed { k, c -> box(c, x, size.height - seg * (k + 1), seg) }
                // With, rising from the bottom by [progress]: grey bottom half, blue top half.
                val risen = bar * progress
                clipRect(x, size.height - risen, x + w, size.height) {
                    box(STILL_YOURS, x, top + bar / 2, bar / 2)
                    box(Ink.primary, x, top, bar / 2)
                }
                drawRect(Ink.ink, androidx.compose.ui.geometry.Offset(x, top), androidx.compose.ui.geometry.Size(w, bar),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(edge))
                val hatch = if (laptop) 1f - progress else 0f
                if (hatch > 0f) {
                    clipRect(x, 0f, x + w, top) {
                        var d = -cap
                        while (d < w + cap) {
                            drawLine(Ink.secondary.copy(alpha = hatch), androidx.compose.ui.geometry.Offset(x + d, top), androidx.compose.ui.geometry.Offset(x + d + cap, 0f), 1.5.dp.toPx())
                            d += 6.dp.toPx()
                        }
                    }
                    drawRect(Ink.secondary.copy(alpha = hatch), androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Size(w, top),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(edge, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6f, 5f))))
                }
            }
        }
        // Single letters, so text 1.3 never collides; the cells line up with the bars (same gap).
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (d in listOf("M", "T", "W", "T", "F", "S", "S")) {
                Text(d, style = NotebookText.label.copy(fontSize = 13.sp, color = Ink.secondary), textAlign = TextAlign.Center, modifier = Modifier.weight(1f), maxLines = 1)
            }
        }
    }
}

/**
 * The toggle's motion, as phase 2 builds it: the bars recolour bottom-up over 400 ms and L.White hops from sad
 * (beside the strip) to happy (on Sunday's blue). Reduce motion (animator scale 0): a plain crossfade, no hop.
 * Screenshots render the settled states, so [with] alone decides what they show.
 */
@Composable
private fun AnimatedWeek(with: Boolean, laptop: Boolean) {
    val context = LocalContext.current
    val reduce = remember {
        android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val birdW = 46.dp
    if (reduce) {
        androidx.compose.animation.Crossfade(with, label = "week") { w -> WeekRow(if (w) 1f else 0f, w, laptop, birdW, hop = 0f) }
    } else {
        val p by androidx.compose.animation.core.animateFloatAsState(if (with) 1f else 0f, androidx.compose.animation.core.tween(400), label = "recolour")
        // The hop: up and over in the middle of the recolour, landing as the blue reaches the top.
        WeekRow(p, p >= 0.5f, laptop, birdW, hop = kotlin.math.sin(p * Math.PI).toFloat())
    }
}

@Composable
private fun WeekRow(progress: Float, happy: Boolean, laptop: Boolean, birdW: Dp, hop: Float) {
    Box(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Bottom) {
            WeekStrip(progress, laptop, Modifier.weight(1f))
            // A column kept beside the strip in both states, so the bars never move: sad L.White sits here.
            Box(Modifier.width(birdW + 6.dp).height(62.dp), contentAlignment = Alignment.BottomEnd) {
                if (!happy) Bird("sad", 2, width = birdW, modifier = Modifier.offset(y = (-hop * 24).dp))
            }
        }
        if (happy) {
            // On top of Sunday's blue bar (the last bar ends where the bird column begins).
            Bird(
                "happy", 3, width = birdW,
                modifier = Modifier.align(Alignment.TopEnd).offset(x = -(birdW + 6.dp) + 16.dp, y = (-22 - hop * 24).dp),
            )
        }
    }
}

@Composable
private fun Key(colour: androidx.compose.ui.graphics.Color?, text: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    if (colour != null) Box(Modifier.size(10.dp).background(colour, CircleShape))
    else Box(Modifier.size(10.dp).border(BorderStroke(1.5.dp, Ink.secondary)))
    Spacer(Modifier.width(5.dp))
    Small(text)
}

@Composable
fun PaywallMock(with: Boolean, t: Timeline, monthly: Boolean = false) = Page(gap = 6.dp, bottom = {
    PrimaryButton(if (monthly) "Subscribe monthly" else "Start my free week") {}
    QuietSmall(if (monthly) "Or ${Fake.YEARLY}/year, 7 days free" else "Or ${Fake.MONTHLY}/month, no trial")
    QuietSmall("Not now")
    Small("More: Restore · Terms · Privacy", center = true, modifier = Modifier.fillMaxWidth())
}) {
    Text("Two versions of your week", style = NotebookText.h1.copy(fontSize = 26.sp, lineHeight = 30.sp))
    WeekToggle(with)
    NotebookCard(Modifier.fillMaxWidth(), fill = if (with) Ink.card else androidx.compose.ui.graphics.Color(0xFFF1F3F7)) {
        val big = NotebookText.h1.copy(fontSize = 23.sp, lineHeight = 27.sp)
        if (with) {
            Text("About ${Fake.backHours} h back for ${Fake.WHY}", style = big)
            Small("If you get half of it back. An estimate.")
        } else {
            Text("${Fake.weekHours} h on your phone this week", style = big)
            // The standing rule: every number from their answers says it is an estimate.
            Small("An estimate from your answer.")
        }
        Spacer(Modifier.height(8.dp))
        AnimatedWeek(with, Fake.LAPTOP)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (with) {
                Key(Ink.primary, "Back for ${Fake.WHY}")
                Key(STILL_YOURS, "Still yours to use")
            } else {
                Fake.APPS.forEachIndexed { i, a -> Key(APP_COLOURS[i], a) }
                if (Fake.LAPTOP) Key(null, "…and it moves to your laptop")
            }
        }
    }
    Column {
        Text("One lock, every device", style = NotebookText.body.copy(fontSize = 20.sp, lineHeight = 24.sp))
        Small("• Your phone and laptop lock together when they're online")
        Small("• One break a day when you need it")
        Small("• Honest minutes from every device in one place")
    }
    if (monthly) {
        Text("Today: ${Fake.MONTHLY}, then every month", style = NotebookText.body.copy(fontSize = 18.sp, lineHeight = 22.sp))
    } else {
        Row(Modifier.fillMaxWidth()) {
            for ((d, what) in listOf("Today" to "Free", t.remind to "We remind you", t.charge to "${t.price}/year")) {
                Column(Modifier.weight(1f)) {
                    Text(d, style = NotebookText.body.copy(fontSize = 17.sp, lineHeight = 21.sp))
                    Small(what)
                }
            }
        }
    }
    Small("Cancel anytime in Google Play.")
}

// ---------------------------------------------------------------- Finish

@Composable
fun FinishMock(devices: Boolean) = Page(bottom = {
    PrimaryButton("Same time tomorrow?") {}
    Quiet("Done")
}) {
    Spacer(Modifier.height(20.dp))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        com.lockin.android.parrot.Parrot("happy", scale = 0.9f)
    }
    Text("Locked in.", style = NotebookText.h1)
    Text("${Fake.MINUTES} minutes for ${Fake.WHY}", style = NotebookText.big.copy(fontSize = 40.sp, lineHeight = 44.sp))
    Text(if (devices) "Locked in on 2 devices" else "Phone only", style = NotebookText.body)
    // No guilt: one quiet way to add the laptop next time.
    if (!devices) TextLink("Connect your laptop") {}
    Small("3-day streak ✓ · ${Fake.PARROT} kept watch.")
}
