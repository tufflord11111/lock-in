package com.lockin.android.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.lockin.android.cloud.Cloud
import com.lockin.android.cloud.Registration
import com.lockin.android.domain.AccountText
import com.lockin.android.domain.UsernameCopy
import com.lockin.android.ui.NotebookCard
import com.lockin.android.ui.NotebookField
import com.lockin.android.ui.PrimaryButton
import com.lockin.android.ui.SecondaryButton
import com.lockin.android.ui.TextLink
import com.lockin.android.ui.paperGrid
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.NotebookText
import kotlinx.coroutines.launch
import com.lockin.android.cloud.GoogleCopy
import com.lockin.android.cloud.GoogleStep
import com.lockin.android.cloud.GoogleToken

@Composable
private fun AccountPage(title: String, onBack: (() -> Unit)? = null, content: @Composable () -> Unit) =
    // Every sign-in screen has a visible way back (system back does the same).
    com.lockin.android.ui.PinnedBackPage(onBack ?: com.lockin.android.ui.LocalBack.current) {
        Text(title, style = NotebookText.h1, modifier = Modifier.semantics { heading() })
        content()
    }

@Composable
private fun Problem(text: String?) {
    if (text != null) Text(text, style = NotebookText.body.copy(color = Ink.ink), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

/**
 * "Continue with Google": Credential Manager's sign-in, then Firebase. If the email already has a password
 * account, its password is asked for once and Google is linked to it, so the person keeps one account.
 */
@Composable
fun ContinueWithGoogle(onDone: () -> Unit, modifier: Modifier = Modifier) {
    val activity = androidx.activity.compose.LocalActivity.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val linker = remember { Cloud.googleLinker() }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<GoogleStep.NeedsPassword?>(null) }
    var password by remember { mutableStateOf("") }

    fun take(step: GoogleStep) {
        when (step) {
            is GoogleStep.Done -> {
                pending = null
                if (step.note != null) android.widget.Toast.makeText(context, step.note, android.widget.Toast.LENGTH_LONG).show()
                onDone()
            }
            is GoogleStep.NeedsPassword -> { pending = step; password = "" }
            is GoogleStep.Problem -> problem = step.message
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryButton(if (busy && pending == null) "Signing in…" else GoogleCopy.BUTTON) {
            if (busy || activity == null) return@SecondaryButton
            busy = true
            problem = null
            scope.launch {
                when (val t = com.lockin.android.cloud.googleIdToken(activity)) {
                    is GoogleToken.Token -> take(linker.start(t.idToken))
                    GoogleToken.Cancelled -> {}
                    is GoogleToken.Failed -> problem = t.message
                }
                busy = false
            }
        }
        if (pending == null) Problem(problem)
    }

    val ask = pending
    if (ask != null) androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (!busy) { pending = null; problem = null } },
        title = { Text("Add Google to your account", style = NotebookText.body) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(GoogleCopy.askPassword(ask.email), style = NotebookText.secondary)
                NotebookField("Password", password, { password = it }, password = true)
                Problem(problem)
            }
        },
        confirmButton = {
            TextLink(if (busy) "Adding…" else GoogleCopy.PASSWORD_BUTTON) {
                if (busy || password.isEmpty()) return@TextLink
                busy = true
                problem = null
                scope.launch {
                    take(linker.withPassword(ask, password))
                    busy = false
                }
            }
        },
        dismissButton = { TextLink("Cancel") { if (!busy) { pending = null; problem = null } } },
    )
}

/** "or with email", between the Google button and the email fields. */
@Composable
private fun OrWithEmail() {
    Text(GoogleCopy.OR, style = NotebookText.label, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}

/** Runs [action] with a busy flag and turns a failure into plain words. */
@Composable
private fun rememberRunner(): Runner {
    val scope = rememberCoroutineScope()
    return remember { Runner(scope) }
}

private class Runner(private val scope: kotlinx.coroutines.CoroutineScope) {
    var busy by mutableStateOf(false)
    var problem by mutableStateOf<String?>(null)

    fun run(action: suspend () -> Unit, onDone: () -> Unit) {
        if (busy) return
        busy = true
        problem = null
        scope.launch {
            try {
                action()
                onDone()
            } catch (e: Exception) {
                problem = Cloud.message(e)
            } finally {
                busy = false
            }
        }
    }
}

@Composable
fun SignInScreen(onDone: () -> Unit, onCreate: () -> Unit, onForgot: () -> Unit, onBack: (() -> Unit)? = null) = AccountPage("Sign in", onBack) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val r = rememberRunner()
    Text("Back up your sessions and see them next to your laptop ones.", style = NotebookText.secondary)
    ContinueWithGoogle(onDone)
    OrWithEmail()
    NotebookCard(Modifier.fillMaxWidth()) {
        NotebookField("Email", email, { email = it }, email = true)
        NotebookField("Password", password, { password = it }, password = true)
    }
    Problem(r.problem)
    PrimaryButton(if (r.busy) "Signing in…" else "Sign in", enabled = !r.busy && email.isNotBlank() && password.isNotEmpty()) {
        r.run({ Cloud.signIn(email, password) }, onDone)
    }
    TextLink("Forgot password?", Modifier.fillMaxWidth(), onClick = onForgot)
    TextLink("New here? Create an account", Modifier.fillMaxWidth(), onClick = onCreate)
}

@Composable
fun CreateAccountScreen(
    onDone: () -> Unit,
    onGoogleDone: () -> Unit = onDone,
    onBack: (() -> Unit)? = null,
    billing: Boolean = com.lockin.android.BuildConfig.BILLING_ENABLED,
) = AccountPage("Create an account", onBack) {
    var email by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val r = rememberRunner()
    Text(AccountText.createLine(billing), style = NotebookText.secondary)
    ContinueWithGoogle(onGoogleDone)
    OrWithEmail()
    NotebookCard(Modifier.fillMaxWidth()) {
        NotebookField("Email", email, { email = it }, email = true)
        NotebookField("Username (friends see this)", username, { username = it })
        NotebookField("Password (at least 6 characters)", password, { password = it }, password = true)
    }
    // Desktop's rules for a username, said as soon as one is typed.
    val usernameProblem = Registration.problem(username)
    Problem(if (username.isNotEmpty()) usernameProblem else null)
    Problem(r.problem)
    PrimaryButton(
        if (r.busy) "Creating…" else "Create account",
        enabled = !r.busy && email.isNotBlank() && usernameProblem == null && password.length >= 6,
    ) {
        r.run({ Cloud.createAccount(email, password, username) }, onDone)
    }
}

/** Settings → Change username: friends see it. [save] and [current] are Cloud's; tests replace them. */
@Composable
fun ChangeUsernameScreen(
    onDone: () -> Unit,
    onBack: (() -> Unit)? = null,
    current: suspend () -> String? = { Cloud.usernameKey() },
    save: suspend (String) -> Unit = { Cloud.changeUsername(it) },
) = AccountPage(UsernameCopy.TITLE, onBack) {
    var username by rememberSaveable { mutableStateOf("") }
    var loaded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!loaded) { username = runCatching { current() }.getOrNull().orEmpty(); loaded = true }
    }
    val r = rememberRunner()
    Text(UsernameCopy.LINE, style = NotebookText.secondary)
    NotebookCard(Modifier.fillMaxWidth()) {
        NotebookField(UsernameCopy.FIELD, username, { username = it })
    }
    val usernameProblem = Registration.problem(username)
    Problem(if (loaded && username.isNotEmpty()) usernameProblem else null)
    Problem(r.problem)
    PrimaryButton(if (r.busy) UsernameCopy.SAVING else UsernameCopy.SAVE, enabled = loaded && !r.busy && usernameProblem == null) {
        r.run({ save(username) }, onDone)
    }
}

/** Right after "create account": verify for the laptop. The phone works either way. */
@Composable
fun CheckEmailScreen(email: String?, onDone: () -> Unit, onBack: (() -> Unit)? = null) = AccountPage("You're signed in", onBack) {
    if (email != null) Text(email, style = NotebookText.body)
    NotebookCard(Modifier.fillMaxWidth()) {
        Text(AccountText.CHECK_EMAIL, style = NotebookText.body)
    }
    ResendLink(Modifier.fillMaxWidth())
    PrimaryButton("Done", onClick = onDone)
}

/** Settings, under the email, until the account is verified. */
@Composable
fun NotVerifiedLine() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${AccountText.NOT_VERIFIED} ·", style = NotebookText.secondary)
        ResendLink()
    }
}

@Composable
internal fun ResendLink(modifier: Modifier = Modifier) {
    val r = rememberRunner()
    var sent by rememberSaveable { mutableStateOf(false) }
    Column {
        TextLink(if (r.busy) "Sending…" else AccountText.RESEND, modifier) {
            r.run({ Cloud.resendVerification() }) { sent = true }
        }
        Problem(r.problem ?: if (sent) AccountText.RESENT else null)
    }
}

@Composable
fun ForgotPasswordScreen(onDone: () -> Unit, onBack: (() -> Unit)? = null) = AccountPage("Forgot password", onBack) {
    var email by rememberSaveable { mutableStateOf("") }
    var sent by rememberSaveable { mutableStateOf(false) }
    val r = rememberRunner()
    if (sent) {
        Text("Check your email for a link to set a new password.", style = NotebookText.body)
        PrimaryButton("Back to sign in", onClick = onDone)
        return@AccountPage
    }
    Text("We'll email you a link to set a new password.", style = NotebookText.secondary)
    NotebookCard(Modifier.fillMaxWidth()) { NotebookField("Email", email, { email = it }, email = true) }
    Problem(r.problem)
    PrimaryButton(if (r.busy) "Sending…" else "Send the link", enabled = !r.busy && email.isNotBlank()) {
        r.run({ Cloud.sendReset(email) }) { sent = true }
    }
}

/**
 * Play's account-deletion requirement. Read what goes, confirm with the password, then one question: also clear
 * the sessions saved on this phone? [onDone] gets the answer ("keep them" is the default).
 */
@Composable
fun DeleteAccountScreen(
    email: String?,
    onDone: (clearSessions: Boolean) -> Unit,
    onCancel: () -> Unit,
    /** How to confirm; null: from the signed-in account (Cloud.deleteConfirm). Tests pass it. */
    confirm: com.lockin.android.cloud.DeleteConfirm? = null,
    /** The deletion confirmed with Google; tests replace it. */
    deleteWithGoogle: suspend (android.app.Activity) -> GoogleToken = { com.lockin.android.cloud.googleIdToken(it) },
    /** Billing builds: say first that deleting doesn't cancel a subscription, with Play's page a tap away. */
    billing: Boolean = com.lockin.android.BuildConfig.BILLING_ENABLED,
    onPlaySubscriptions: ((android.content.Context) -> Unit) = {
        com.lockin.android.billing.openLink(it, com.lockin.android.billing.manageSubscriptionUrl(it.packageName))
    },
) = AccountPage("Delete account") {
    var step by rememberSaveable { mutableStateOf(1) }
    var password by remember { mutableStateOf("") }
    val r = rememberRunner()
    if (step == 3) {
        Text(AccountText.DELETED, style = NotebookText.body)
        Text(AccountText.CLEAR_QUESTION, style = NotebookText.body, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        val keep = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { keep.requestFocus() } }
        PrimaryButton(AccountText.KEEP, modifier = Modifier.focusRequester(keep)) { onDone(false) }
        SecondaryButton(AccountText.CLEAR) { onDone(true) }
        return@AccountPage
    }
    if (billing) {
        val context = androidx.compose.ui.platform.LocalContext.current
        NotebookCard(Modifier.fillMaxWidth()) {
            Text(AccountText.SUBSCRIPTION_WARNING, style = NotebookText.body)
            Text(AccountText.TAX_RECORDS, style = NotebookText.secondary)
            com.lockin.android.ui.TextLink(AccountText.OPEN_PLAY_SUBSCRIPTIONS) { onPlaySubscriptions(context) }
        }
    }
    NotebookCard(Modifier.fillMaxWidth()) {
        Text(
            "This deletes your Lock-In account everywhere: your laptop sessions, streak, friends and this phone's " +
                "backup. You'll be asked whether to keep the sessions saved on this phone. This can't be undone.",
            style = NotebookText.body,
        )
    }
    if (step == 1) {
        PrimaryButton("Delete my account") { step = 2 }
        SecondaryButton("Keep my account", onClick = onCancel)
    } else if (remember { confirm ?: Cloud.deleteConfirm() } == com.lockin.android.cloud.DeleteConfirm.Google) {
        // An account Google made has no password: confirm with Google instead. Never a dead end.
        val activity = androidx.activity.compose.LocalActivity.current
        val scope = rememberCoroutineScope()
        var busy by remember { mutableStateOf(false) }
        var problem by remember { mutableStateOf<String?>(null) }
        Problem(problem)
        PrimaryButton(if (busy) "Deleting…" else "Confirm with Google and delete", enabled = !busy && activity != null) {
            busy = true
            problem = null
            scope.launch {
                try {
                    when (val t = deleteWithGoogle(activity!!)) {
                        is GoogleToken.Token -> { Cloud.deleteAccountWithGoogle(t.idToken); step = 3 }
                        GoogleToken.Cancelled -> {}
                        is GoogleToken.Failed -> problem = t.message
                    }
                } catch (e: Exception) {
                    problem = Cloud.message(e)
                } finally {
                    busy = false
                }
            }
        }
        SecondaryButton("Cancel", onClick = onCancel)
    } else {
        NotebookCard(Modifier.fillMaxWidth()) {
            NotebookField("Type your password to confirm", password, { password = it }, password = true)
        }
        Problem(r.problem)
        PrimaryButton(if (r.busy) "Deleting…" else "Delete forever", enabled = !r.busy && password.isNotEmpty()) {
            r.run({ Cloud.deleteAccount(password) }) { step = 3 }
        }
        SecondaryButton("Cancel", onClick = onCancel)
    }
}
