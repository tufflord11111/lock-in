package com.lockin.android.main

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.lockin.android.cloud.Added
import com.lockin.android.cloud.PackView
import com.lockin.android.domain.Pack
import com.lockin.android.domain.PackCopy
import com.lockin.android.parrot.Act
import com.lockin.android.parrot.FittedParrot
import com.lockin.android.ui.NotebookCard
import com.lockin.android.ui.NotebookField
import com.lockin.android.ui.PrimaryButton
import com.lockin.android.ui.SecondaryButton
import com.lockin.android.ui.SmallButton
import com.lockin.android.ui.TextLink
import com.lockin.android.ui.theme.CardShape
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.NotebookText
import kotlinx.coroutines.launch

/** What the Pack tab can do. The last four returns null when it went through, else what to say. */
class PackActions(
    val onSignIn: () -> Unit,
    val onInvite: () -> Unit,
    val onAdd: () -> Unit,
    val accept: suspend (String) -> String? = { null },
    val decline: suspend (String) -> String? = { null },
    val remove: suspend (String) -> String? = { null },
    val share: suspend (Boolean) -> String? = { null },
)

/** The share sheet with your username in it. */
fun invite(context: Context, username: String?) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, PackCopy.invite(username))
    runCatching { context.startActivity(Intent.createChooser(send, PackCopy.INVITE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/**
 * The Pack: friends who ask, who is locked in now, this week's board (yours only when you share), and your friends.
 * [pack] null: signed out. [now]: the server's clock. Free on every plan.
 */
@Composable
fun PackScreen(pack: PackView?, now: Long, online: Boolean, showParrot: Boolean, actions: PackActions) {
    if (pack == null) return SignedOut(showParrot, actions.onSignIn)
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    fun run(act: suspend () -> String?) = scope.launch { problem = null; problem = act() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(PackCopy.TITLE, style = NotebookText.h1, modifier = Modifier.semantics { heading() })
        if (problem != null) Text(problem!!, style = NotebookText.body, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })

        if (pack.requests.isNotEmpty()) NotebookCard(Modifier.fillMaxWidth()) {
            CardHeading(PackCopy.REQUESTS)
            for (r in pack.requests) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(r.name, style = NotebookText.body)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SmallButton(PackCopy.ACCEPT, Modifier.semantics { contentDescription = "${PackCopy.ACCEPT} ${r.name}" }) { run { actions.accept(r.uid) } }
                    TextLink(PackCopy.DECLINE, Modifier.semantics { contentDescription = "${PackCopy.DECLINE} ${r.name}" }) { run { actions.decline(r.uid) } }
                }
            }
        }

        NotebookCard(Modifier.fillMaxWidth()) {
            CardHeading(PackCopy.NOW)
            val locked = Pack.lockedIn(pack.friends)
            when {
                !online -> Text(PackCopy.OFFLINE, style = NotebookText.secondary)
                !pack.loaded -> Text(PackCopy.LOADING, style = NotebookText.secondary)
                locked.isEmpty() -> Text(PackCopy.NOW_NONE, style = NotebookText.secondary)
                else -> for (f in locked) Line(f.name, PackCopy.soFar((now - f.since!!).coerceAtLeast(0) / 60_000))
            }
        }

        NotebookCard(Modifier.fillMaxWidth()) {
            CardHeading(PackCopy.WEEK)
            if (pack.sharing) {
                val board = Pack.board(pack.myMinutes, pack.friends)
                for (p in board) Line(
                    // Never the number alone on a line above a long name.
                    "${p.rank}.\u00A0${p.name}", PackCopy.time(p.minutes),
                    if (p.me) Modifier.clip(CardShape).background(Ink.accent).padding(horizontal = 10.dp) else Modifier.padding(horizontal = 10.dp),
                )
                if (board.size == 1) Text(PackCopy.SHARE_ALONE, style = NotebookText.secondary)
            } else {
                Text(PackCopy.SHARE_OFF, style = NotebookText.secondary)
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(pack.sharing, role = Role.Switch) { on -> run { actions.share(on) } },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(PackCopy.SHARE, style = NotebookText.body, modifier = Modifier.weight(1f))
                Switch(
                    pack.sharing, onCheckedChange = null, modifier = Modifier.clearAndSetSemantics {},
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = Ink.primary, checkedThumbColor = Ink.card, checkedBorderColor = Ink.ink,
                        uncheckedTrackColor = Ink.card, uncheckedThumbColor = Ink.secondary, uncheckedBorderColor = Ink.ink,
                    ),
                )
            }
            Text(PackCopy.SHARE_NOTE, style = NotebookText.secondary)
        }

        PrimaryButton(PackCopy.INVITE, onClick = actions.onInvite)
        SecondaryButton(PackCopy.ADD, onClick = actions.onAdd)

        NotebookCard(Modifier.fillMaxWidth()) {
            CardHeading(PackCopy.FRIENDS)
            if (pack.friends.isEmpty()) Text(if (pack.loaded) PackCopy.FRIENDS_NONE else PackCopy.LOADING, style = NotebookText.secondary)
            for (f in pack.friends) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                    Text(f.name, style = NotebookText.body)
                    if (online) Text(if (f.waiting) PackCopy.WAITING else if (f.since != null) PackCopy.LOCKED_IN else PackCopy.NOT_LOCKED, style = NotebookText.secondary)
                }
                TextLink(PackCopy.REMOVE, Modifier.semantics { contentDescription = "${PackCopy.REMOVE} ${f.name}" }) { removing = f.uid }
            }
            Text(PackCopy.FRIENDS_NOTE, style = NotebookText.secondary)
        }
    }

    pack.friends.firstOrNull { it.uid == removing }?.let { f ->
        AlertDialog(
            onDismissRequest = { removing = null },
            containerColor = Ink.card,
            title = { Text(PackCopy.removeTitle(f.name), style = NotebookText.body) },
            text = { Text(PackCopy.REMOVE_BODY, style = NotebookText.secondary) },
            confirmButton = { TextLink(PackCopy.REMOVE) { removing = null; run { actions.remove(f.uid) } } },
            dismissButton = { TextLink(PackCopy.CANCEL) { removing = null } },
        )
    }
}

@Composable
private fun SignedOut(showParrot: Boolean, onSignIn: () -> Unit) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    if (showParrot) FittedParrot(remember { Act("idle", fidgets = FocusHero.FIDGETS) }, maxScale = 1.1f)
    Text(PackCopy.SIGN_IN_TITLE, style = NotebookText.h1, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
    Text(PackCopy.SIGN_IN_BODY, style = NotebookText.body, textAlign = TextAlign.Center)
    PrimaryButton(PackCopy.SIGN_IN, onClick = onSignIn)
}

@Composable
private fun CardHeading(text: String) = Text(text, style = NotebookText.body, modifier = Modifier.semantics { heading() })

/** A name on the left, a time on the right, read as one. */
@Composable
private fun Line(name: String, time: String, modifier: Modifier = Modifier) = Row(
    modifier.fillMaxWidth().heightIn(min = 40.dp).semantics(mergeDescendants = true) {},
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    Text(name, style = NotebookText.body, modifier = Modifier.weight(1f))
    Text(time, style = NotebookText.secondary.copy(color = Ink.ink))
}

/**
 * "Add by username", a page of its own: one field with Add right under it, so the keyboard never covers the button at any
 * text size. Once someone is added the field is empty for the next one.
 */
@Composable
fun AddFriendScreen(add: suspend (String) -> Added, onDone: () -> Unit) = com.lockin.android.ui.PinnedBackPage(com.lockin.android.ui.LocalBack.current) {
    val scope = rememberCoroutineScope()
    var typed by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var said by rememberSaveable { mutableStateOf<String?>(null) }
    var added by rememberSaveable { mutableStateOf(false) }
    Text(PackCopy.ADD, style = NotebookText.h1, modifier = Modifier.semantics { heading() })
    NotebookField(PackCopy.USERNAME, typed, { typed = it; said = null })
    said?.let { Text(it, style = NotebookText.body, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    PrimaryButton(if (busy) PackCopy.ADDING else PackCopy.ADD_BUTTON, enabled = !busy && typed.isNotBlank()) {
        busy = true
        scope.launch {
            when (val r = add(typed)) {
                is Added.Ok -> { typed = ""; added = true; said = if (r.both) PackCopy.addedBoth(r.name) else PackCopy.added(r.name) }
                is Added.Problem -> said = r.message
            }
            busy = false
        }
    }
    if (said == PackCopy.UNVERIFIED) ResendLink()
    if (added) SecondaryButton(PackCopy.DONE, onClick = onDone)
    Text(PackCopy.FRIENDS_NOTE, style = NotebookText.secondary)
}
