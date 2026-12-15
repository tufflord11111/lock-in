package com.lockin.android.main

import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lockin.android.BuildConfig
import com.lockin.android.ui.Label
import com.lockin.android.ui.NotebookCard
import com.lockin.android.ui.SecondaryButton
import com.lockin.android.ui.paperGrid
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.NotebookText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The raw session records, shown only in debug builds. Never in release (no raw records in the UI). */
data class DebugLists(val log: Set<String>, val gaps: Set<String>)

@Composable
internal fun SettingsPage(title: String, content: @Composable () -> Unit) =
    com.lockin.android.ui.PinnedBackPage(com.lockin.android.ui.LocalBack.current) {
        Text(title, style = NotebookText.h1, modifier = Modifier.semantics { heading() })
        content()
    }

/**
 * Sorted by how often people need it: Account, Lock-In, Keep Lock-In running (this phone's own brand only), Help,
 * About. Developer shows only in debug builds ([developer] is null in release).
 */
@Composable
fun SettingsScreen(
    showParrot: Boolean,
    onShowParrot: (Boolean) -> Unit,
    maker: com.lockin.android.domain.PhoneMaker?,
    onMakerSteps: () -> Unit,
    onPhoneSettings: () -> Unit,
    onLicences: () -> Unit,
    onPro: () -> Unit,
    accountEmail: String?,
    accountVerified: Boolean?,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onDeleteAccount: () -> Unit,
    developer: Developer?,
    /** The shown username ("FOCUS_4821"), when signed in and known. */
    accountUsername: String? = null,
    onChangeUsername: () -> Unit = {},
    /** Billing is on: a "Subscription" row. Off: no row (there is no Pro waitlist any more). */
    subscription: Boolean = false,
) = SettingsPage("Settings") {
    val context = LocalContext.current

    Section("Account") {
        if (accountEmail == null) {
            Text("Back up your sessions", style = NotebookText.body)
            SecondaryButton("Sign in", onClick = onSignIn)
        } else {
            Text(accountEmail, style = NotebookText.body)
            if (com.lockin.android.domain.AccountText.showNotVerified(true, accountVerified)) NotVerifiedLine()
            if (accountUsername != null) {
                Text("${com.lockin.android.domain.UsernameCopy.ROW}: $accountUsername", style = NotebookText.body)
                com.lockin.android.ui.TextLink(com.lockin.android.domain.UsernameCopy.CHANGE, onClick = onChangeUsername)
            }
            SecondaryButton("Sign out", onClick = onSignOut)
            com.lockin.android.ui.TextLink("Delete account", onClick = onDeleteAccount)
        }
    }

    Section("Lock-In") {
        ToggleRow("Show the parrot", showParrot, onChange = onShowParrot)
        if (com.lockin.android.QuickWidget.canPin(context)) SettingsRow("Add the home-screen widget") { com.lockin.android.QuickWidget.pin(context) }
    }

    Section("Keep Lock-In running") {
        if (maker != null) SettingsRow("${maker.name}: stop the phone closing Lock-In", onClick = onMakerSteps)
        SettingsRow("Phone settings", onClick = onPhoneSettings)
    }

    Section("Help") {
        SettingsRow("Send feedback") { sendFeedback(context) }
        // Billing off: no row (the Pro waitlist is gone, and there is nothing to subscribe to yet).
        if (subscription) SettingsRow("Subscription", onClick = onPro)
    }

    Section("About") {
        SettingsRow("Privacy policy") { openPrivacyPolicy(context) }
        SettingsRow("Licences", onClick = onLicences)
        Text("Version ${BuildConfig.VERSION_NAME}", style = NotebookText.secondary)
    }

    if (developer != null) DeveloperSection(developer)
}

/** Debug builds only. Demo mode hides everything here except its own switch, so it can be turned off again. */
class Developer(
    val demoMode: Boolean,
    val onDemoMode: (Boolean) -> Unit,
    val shortFuse: Boolean,
    val onShortFuse: (Boolean) -> Unit,
    val lists: DebugLists?,
    val polls: String?,
    val onPreviewMaker: (String) -> Unit,
    /** First run again from Welcome, the account and settings kept. Not during a session. */
    val onRunSetup: () -> Unit,
    /** During a session demo mode and the short fuse can be turned off, not on: both shorten the bail-out fuse. */
    val inSession: Boolean = false,
    /** Billing answers from a fake (no Play, no server); null when billing is off. */
    val fakeBilling: Boolean? = null,
    val onFakeBilling: (Boolean) -> Unit = {},
    /** The fake account's state, and the next one. */
    val fakeScenario: String? = null,
    val onFakeScenario: () -> Unit = {},
    /** Opens a first-run billing screen outside first run: "paywall" (0.6), "trial". */
    val onPreviewBilling: (String) -> Unit = {},
    /** 0.6's device status (off by default), and what it reads now: "Laptop · not connected" until the laptop writes. */
    val deviceStatus: Boolean = false,
    val onDeviceStatus: (Boolean) -> Unit = {},
    val deviceLine: String? = null,
)

@Composable
private fun DeveloperSection(d: Developer) = Section("Developer") {
    val sessionOk = { on: Boolean -> !d.inSession || com.lockin.android.domain.SessionEdits.debugShortcut(!on) }
    ToggleRow("Demo mode", d.demoMode, sessionOk(d.demoMode), d.onDemoMode)
    if (d.inSession) Text(com.lockin.android.domain.SessionEdits.LATER + ": run setup again", style = NotebookText.secondary)
    else SettingsRow("Run setup again", onClick = d.onRunSetup)
    if (d.fakeBilling != null) {
        ToggleRow("Fake billing", d.fakeBilling, onChange = d.onFakeBilling)
        if (d.fakeBilling && d.fakeScenario != null) SettingsRow("Fake account: ${d.fakeScenario}", onClick = d.onFakeScenario)
        SettingsRow("Preview: paywall") { d.onPreviewBilling("paywall") }
        SettingsRow("Preview: trial started") { d.onPreviewBilling("trial") }
    }
    ToggleRow("Device status (0.6)", d.deviceStatus, onChange = d.onDeviceStatus)
    if (d.deviceStatus && d.deviceLine != null) Text(d.deviceLine, style = NotebookText.secondary)
    if (d.lists != null) {
        ToggleRow("Short break fuse (30 s)", d.shortFuse, sessionOk(d.shortFuse), d.onShortFuse)
        if (d.inSession) Text(com.lockin.android.domain.SessionEdits.LATER + ": turning these on", style = NotebookText.secondary)
        // For the real-phone battery test: how often the watcher asked which app was in front.
        if (d.polls != null) Text(d.polls, style = NotebookText.secondary)
        for (m in listOf("Xiaomi", "Samsung", "Huawei")) SettingsRow("Preview: $m steps") { d.onPreviewMaker(m) }
        RawList("Session log", d.lists.log)
        RawList("Uncredited gaps", d.lists.gaps)
    }
}

@Composable
private fun Section(title: String, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(title, Modifier.padding(top = 4.dp).semantics { heading() })
        NotebookCard(Modifier.fillMaxWidth(), content = content)
    }
}

/** A plain row with a chevron: lighter than a pill, for the things people open now and then. */
@Composable
internal fun SettingsRow(text: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = NotebookText.body, modifier = Modifier.weight(1f))
        Text("›", style = NotebookText.body.copy(color = Ink.label))
    }
}

const val PRIVACY_URL = "https://lockinme.com/privacy"

/** The privacy policy in the browser. A phone with no browser just doesn't open it. */
fun openPrivacyPolicy(context: android.content.Context) {
    try {
        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(PRIVACY_URL)))
    } catch (e: android.content.ActivityNotFoundException) {
        // Nothing can open a web link here.
    }
}

/** An email to support with the app and Android version filled in. No logs, nothing personal. */
fun sendFeedback(context: android.content.Context) {
    val uri = com.lockin.android.domain.FeedbackMail.uri(
        BuildConfig.VERSION_NAME,
        android.os.Build.VERSION.RELEASE,
        android.os.Build.VERSION.SDK_INT,
    )
    try {
        context.startActivity(android.content.Intent(android.content.Intent.ACTION_SENDTO, android.net.Uri.parse(uri)))
    } catch (e: android.content.ActivityNotFoundException) {
        // No email app on this phone.
    }
}

@Composable
private fun RawList(title: String, records: Set<String>) {
    Label("$title (${records.size})")
    for (r in records.sortedDescending()) Text(r, style = NotebookText.secondary.copy(fontSize = 13.sp, lineHeight = 16.sp))
}

@Composable
fun LicencesScreen() = SettingsPage("Licences") {
    val context = LocalContext.current
    val texts by produceState(initialValue = emptyList<Pair<String, String>>()) {
        value = withContext(Dispatchers.IO) {
            LicencesCopy.TEXTS.map { (name, path) -> name to LicencesCopy.reflow(context.assets.open(path).bufferedReader().use { it.readText() }) }
        }
    }
    Text(LicencesCopy.INTRO, style = NotebookText.secondary)
    for ((licence, libraries) in LicencesCopy.LIBRARIES) {
        NotebookCard(Modifier.fillMaxWidth()) {
            Label(licence)
            Text(libraries.joinToString("\n") { "• $it" }, style = NotebookText.secondary.copy(color = Ink.ink))
        }
    }
    for ((name, text) in texts) {
        NotebookCard(Modifier.fillMaxWidth()) {
            Label(name)
            Text(text, style = NotebookText.secondary.copy(fontSize = 13.sp, lineHeight = 17.sp, color = Ink.ink))
        }
    }
}

/**
 * What ships in the app, by licence, from the release runtime classpath (each artifact's Maven POM; AndroidX, Kotlin
 * and kotlinx publish under Apache 2.0). LicencesTest fails when build.gradle.kts gains a library missing here.
 */
object LicencesCopy {
    const val INTRO = "Lock-In is built with these libraries and fonts. Thank you to everyone who made them."
    val LIBRARIES: List<Pair<String, List<String>>> = listOf(
        "Apache License 2.0 (full text below)" to listOf(
            "Android Jetpack (AndroidX): Compose UI, Foundation, Animation, Material 3, Activity, Core, Lifecycle, DataStore, WorkManager, Credential Manager, Room, SQLite, Emoji2, Startup, Profile Installer, Browser, Biometric, AppCompat, Fragment and their support libraries",
            "Kotlin standard library",
            "kotlinx.coroutines",
            "kotlinx.serialization",
            "Firebase Android SDK: Realtime Database, Cloud Messaging, Cloud Functions, Installations, App Check interop, Data Transport",
            "OkHttp and Okio",
            "Guava ListenableFuture",
            "Error Prone annotations, JSpecify, JetBrains annotations, javax.inject",
            "Material Symbols (the gear and lock icons)",
        ),
        "Android Software Development Kit License" to listOf(
            "Google Play Billing Library",
            "Google Play services (Auth, Base, Basement, Tasks, Cloud Messaging, Fido, Identity Credentials and their parts)",
            "Firebase Authentication, Firebase Instance ID, Firebase measurement connector",
            "Sign in with Google (googleid)",
            "reCAPTCHA Enterprise for Android",
        ),
        "Play Core Software Development Kit Terms of Service" to listOf("Google Play In-App Review"),
        "Play Integrity API Terms of Service" to listOf("Google Play Integrity"),
        "MIT-0" to listOf("Reactive Streams"),
        "SIL Open Font License 1.1 (full text below)" to listOf("Patrick Hand", "Nunito"),
    )
    val TEXTS: List<Pair<String, String>> = listOf(
        "Patrick Hand · SIL Open Font License 1.1" to "licenses/OFL-PatrickHand.txt",
        "Nunito · SIL Open Font License 1.1" to "licenses/OFL-Nunito.txt",
        "Apache License 2.0" to "licenses/Apache-2.0.txt",
    )

    /**
     * The licence files are hard-wrapped at about 70 characters with indents; on a phone that reads as ragged lines.
     * Shown reflowed: each paragraph (blank-line separated) becomes one line that the screen wraps, leading spaces gone.
     * Rule lines ("-----") stay on their own. The files themselves are unchanged.
     */
    fun reflow(text: String): String =
        text.replace("\r\n", "\n").split(Regex("\n[ \t]*\n+")).mapNotNull { para ->
            val lines = para.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) return@mapNotNull null
            val out = StringBuilder()
            for (l in lines) {
                val rule = l.all { it == '-' || it == '=' }
                if (rule || out.endsWith("-----")) { if (out.isNotEmpty()) out.append('\n') } else if (out.isNotEmpty()) out.append(' ')
                out.append(l)
            }
            out.toString().replace(Regex(" {2,}"), " ")
        }.joinToString("\n\n")
}

@Composable
internal fun ToggleRow(text: String, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = NotebookText.body, modifier = Modifier.weight(1f))
        Switch(
            checked = on,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Ink.primary,
                checkedThumbColor = Ink.card,
                checkedBorderColor = Ink.ink,
                uncheckedTrackColor = Ink.card,
                uncheckedThumbColor = Ink.secondary,
                uncheckedBorderColor = Ink.ink,
            ),
        )
    }
}
