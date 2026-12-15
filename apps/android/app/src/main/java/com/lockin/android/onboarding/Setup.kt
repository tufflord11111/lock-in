package com.lockin.android.onboarding

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.lockin.android.Notifications
import com.lockin.android.Permissions
import com.lockin.android.domain.Onboarding06Copy
import com.lockin.android.domain.PhoneMaker
import com.lockin.android.domain.SessionLength
import com.lockin.android.domain.SessionText
import com.lockin.android.domain.WeeklyGoal
import com.lockin.android.ui.DashedNote
import com.lockin.android.ui.DoneTag
import com.lockin.android.ui.NotebookCard
import com.lockin.android.ui.PrimaryButton
import com.lockin.android.ui.SecondaryButton
import com.lockin.android.ui.SmallButton
import com.lockin.android.ui.SunSticker
import com.lockin.android.ui.TextLink
import com.lockin.android.ui.theme.CardShape
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.NotebookText
import kotlinx.coroutines.delay
import java.time.ZoneId

// 6 ─ Permissions

/** What each switch's Allow does: opens the right Settings page (or Android's own prompt for notifications). */
internal class SwitchActions(val usage: () -> Unit, val overlay: () -> Unit, val notifications: () -> Unit, val alarms: () -> Unit = {})

@Composable
private fun rememberSwitchActions(onGrants: (com.lockin.android.Grants) -> Unit): SwitchActions {
    val context = LocalContext.current
    // Each switch is flipped in Settings, so look again whenever we come back.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { onGrants(Permissions.check(context)) }
    // After two refusals Android stops showing the prompt; from then on "allow" opens the app's notification settings.
    var promptBlocked by rememberSaveable { mutableStateOf(false) }
    val prompt = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        onGrants(Permissions.check(context))
        val activity = context as? Activity
        if (!granted && activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            promptBlocked = !activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    return SwitchActions(
        usage = { context.startActivity(Permissions.usageAccessSettings()) },
        overlay = { context.startActivity(Permissions.overlaySettings(context)) },
        notifications = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !promptBlocked) {
                prompt.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
            }
        },
        alarms = { com.lockin.android.Alarms.openExactSettings(context) },
    )
}

// 8 (0.6) ─ Permissions: three short rows, each long explanation behind an "i"

/**
 * 0.6: "Three switches so Lock-In can lock {apps}." Next once usage access and the overlay are on. With a schedule picked
 * ([scheduled]) on Android 12+, a fourth, optional one: "Alarms & reminders", so it starts by itself.
 */
@Composable
fun Permissions06Screen(apps: List<String>, progressStep: Int?, trialReminder: Boolean = false, scheduled: Boolean = false, onNext: () -> Unit) {
    val context = LocalContext.current
    var grants by remember { mutableStateOf(Permissions.check(context)) }
    var exact by remember { mutableStateOf(com.lockin.android.Alarms.canExact(context)) }
    val actions = rememberSwitchActions {
        grants = it
        exact = com.lockin.android.Alarms.canExact(context)
    }
    Permissions06Content(apps, grants, progressStep, actions, onNext, trialReminder = trialReminder, alarms = exact.takeIf { scheduled && com.lockin.android.Alarms.asksExact })
}

/** Stateless, for tests: [grants] decide the rows and the button. */
@Composable
internal fun Permissions06Content(
    apps: List<String>,
    grants: com.lockin.android.Grants,
    progressStep: Int?,
    actions: SwitchActions,
    onNext: () -> Unit,
    /** The row whose "i" starts open (the gallery's shot); none in the app. */
    openInfo: String? = null,
    /** Billing on: notifications also carry the free week's reminder. */
    trialReminder: Boolean = false,
    /** "Alarms & reminders" on or off; null: no row. */
    alarms: Boolean? = null,
) = Page(progressStep, bottom = { PrimaryButton(Onboarding06Copy.NEXT, enabled = grants.canBlock, onClick = onNext) }) {
    val names = apps.takeIf { it.isNotEmpty() }?.let { SessionText.apps(it) }
    Text(Onboarding06Copy.permTitle(names, alarms != null), style = NotebookText.h1, modifier = Modifier.semantics { heading() })
    var overlayTried by rememberSaveable { mutableStateOf(false) }
    SwitchRow06(Onboarding06Copy.PERM_USAGE, Onboarding06Copy.PERM_USAGE_WHY, Onboarding06Copy.PERM_USAGE_MORE, grants.usage, openInfo, onAllow = actions.usage)
    SwitchRow06(
        Onboarding06Copy.PERM_OVERLAY, Onboarding06Copy.PERM_OVERLAY_WHY, Onboarding06Copy.PERM_OVERLAY_MORE, grants.overlay, openInfo,
        note = Onboarding06Copy.PERM_OVERLAY_NOT_YET.takeIf { overlayTried && !grants.overlay },
    ) {
        overlayTried = true
        actions.overlay()
    }
    SwitchRow06(Onboarding06Copy.PERM_NOTIFY, if (trialReminder) Onboarding06Copy.PERM_NOTIFY_WHY_TRIAL else Onboarding06Copy.PERM_NOTIFY_WHY, Onboarding06Copy.PERM_NOTIFY_MORE, grants.notifications, openInfo, onAllow = actions.notifications)
    if (alarms != null) SwitchRow06(Onboarding06Copy.PERM_ALARMS, Onboarding06Copy.PERM_ALARMS_WHY, Onboarding06Copy.PERM_ALARMS_MORE, alarms, openInfo, onAllow = actions.alarms)
}

@Composable
private fun SwitchRow06(title: String, why: String, more: String, granted: Boolean, openInfo: String?, note: String? = null, onAllow: () -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(openInfo == title) }
    // Large text: the button goes under the words (and "Allowed" is just its tick), or a title like "Notifications"
    // breaks in the middle.
    val large = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f
    NotebookCard(Modifier.fillMaxWidth()) {
        // The title row: title, the "i", Allow / Allowed. The explanation goes full width under it, not squeezed
        // into the column beside the button.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = NotebookText.body, modifier = Modifier.weight(1f))
            // The "i": 48 dp to tap, a small ring to see.
            Box(
                Modifier
                    .size(48.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .infoToggle(Onboarding06Copy.permMoreA11y(title), open) { open = !open },
                contentAlignment = Alignment.Center,
            ) {
                // Drawn, not text: a letter in a fixed ring gets cut off at large text sizes.
                androidx.compose.foundation.Canvas(Modifier.size(24.dp)) {
                    val stroke = 1.5.dp.toPx()
                    drawCircle(Ink.ink, radius = size.minDimension / 2 - stroke / 2, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                    val x = size.width / 2
                    drawCircle(Ink.ink, radius = 1.6.dp.toPx(), center = androidx.compose.ui.geometry.Offset(x, size.height * 0.30f))
                    drawLine(
                        Ink.ink, androidx.compose.ui.geometry.Offset(x, size.height * 0.45f), androidx.compose.ui.geometry.Offset(x, size.height * 0.74f),
                        strokeWidth = 2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    )
                }
            }
            when {
                !large -> if (granted) DoneTag(Onboarding06Copy.PERM_ALLOWED) else SmallButton(Onboarding06Copy.PERM_ALLOW, onClick = onAllow)
                granted -> Text("✓", style = NotebookText.body, modifier = Modifier.semantics { contentDescription = Onboarding06Copy.PERM_ALLOWED })
            }
        }
        // Done: one line, so the switches still to do come up into view.
        if (!granted) Text(why, style = NotebookText.secondary, modifier = Modifier.fillMaxWidth())
        if (note != null) Text(note, style = NotebookText.body)
        if (open) Text(more, style = NotebookText.secondary)
        if (large && !granted) SmallButton(Onboarding06Copy.PERM_ALLOW, onClick = onAllow)
    }
}

/** A tappable "i" that says what it opens and whether it's open. */
private fun Modifier.infoToggle(label: String, open: Boolean, onClick: () -> Unit): Modifier =
    this
        .clickable(onClickLabel = if (open) "hide" else "show", role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label; stateDescription = if (open) "shown" else "hidden" }

// 7 ─ Phone settings (Xiaomi / Redmi / POCO, and Samsung's variant)

@Composable
fun PhoneSettingsScreen(
    maker: PhoneMaker,
    progressStep: Int?,
    onDone: () -> Unit,
    onSkip: () -> Unit,
    brand: String = PhoneMaker.brandName(maker, android.os.Build.MANUFACTURER, android.os.Build.BRAND),
    onBack: (() -> Unit)? = null,
) = PhoneMaker06Screen(maker, brand, progressStep, onDone, onSkip, onBack)

/**
 * 0.6: "Keep Lock-In running on your Huawei", one line on why, the family's numbered steps and Open settings (the
 * maker's own screen where one opens, else Lock-In's settings page). Done and Skip for now below; Back on top.
 */
@Composable
private fun PhoneMaker06Screen(maker: PhoneMaker, brand: String, progressStep: Int?, onDone: () -> Unit, onSkip: () -> Unit, onBack: (() -> Unit)?) =
    androidx.compose.runtime.CompositionLocalProvider(com.lockin.android.ui.LocalBack provides (onBack ?: com.lockin.android.ui.LocalBack.current)) { PhoneMaker06Page(maker, brand, progressStep, onDone, onSkip) }

@Composable
private fun PhoneMaker06Page(maker: PhoneMaker, brand: String, progressStep: Int?, onDone: () -> Unit, onSkip: () -> Unit) = Page(
    progressStep,
    bottom = {
        PrimaryButton(com.lockin.android.domain.PhoneMakerCopy06.DONE, onClick = onDone)
        TextLink(com.lockin.android.domain.PhoneMakerCopy06.SKIP, Modifier.fillMaxWidth(), onClick = onSkip)
    },
) {
    val context = LocalContext.current
    Text(com.lockin.android.domain.PhoneMakerCopy06.title(brand), style = NotebookText.h1, modifier = Modifier.semantics { heading() })
    Text(com.lockin.android.domain.PhoneMakerCopy06.line(brand), style = NotebookText.body)
    Steps(PhoneMaker.steps06(maker))
    SecondaryButton(com.lockin.android.domain.PhoneMakerCopy06.OPEN) { openPhoneSettings(context, maker) }
}

@Composable
private fun Steps(steps: List<String>) {
    NotebookCard(Modifier.fillMaxWidth()) {
        steps.forEachIndexed { i, step ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                Box(Modifier.defaultMinSize(32.dp, 32.dp).clip(CardShape).background(Ink.accent).border(2.dp, Ink.ink, CardShape).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", style = NotebookText.body)
                }
                Text(step, style = NotebookText.body, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** The maker's own screens, most likely first. */
internal fun phoneSettingsScreens(maker: PhoneMaker?): List<Intent> = when (maker) {
    PhoneMaker.Xiaomi -> listOf(screen("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
    PhoneMaker.Samsung -> listOf(screen("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"))
    PhoneMaker.Huawei -> listOf(
        // "App launch" itself. EMUI 10+ guards it with a signature|privileged permission (checked on EMUI 12), so
        // these work only on older builds and Honor; the next one is what EMUI 12 phones get.
        screen("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        screen("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"),
        screen("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        screen("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
        // EMUI's Battery screen, with "App launch" one tap down.
        Intent(Intent.ACTION_POWER_USAGE_SUMMARY),
    )
    // Vivo's steps start at Battery.
    PhoneMaker.Vivo -> listOf(Intent(Intent.ACTION_POWER_USAGE_SUMMARY))
    // Oppo's steps start at Lock-In's own settings page, which is the fallback.
    PhoneMaker.Oppo, null -> emptyList()
}

private fun screen(pkg: String, cls: String) = Intent().setComponent(ComponentName(pkg, cls))

/** The maker's own screen if this phone has one, else the app's settings page, which every phone has. */
fun openPhoneSettings(context: Context, maker: PhoneMaker?) {
    for (own in phoneSettingsScreens(maker)) {
        try {
            context.startActivity(own)
            return
        } catch (e: ActivityNotFoundException) {
            // Moved in this OS version: try the next.
        } catch (e: SecurityException) {
            // Not exported to us on this build: try the next.
        }
    }
    context.startActivity(Notifications.appDetails(context))
}

// 8 ─ First session

// 5b ─ Your plan (after the goal, before the switches)

