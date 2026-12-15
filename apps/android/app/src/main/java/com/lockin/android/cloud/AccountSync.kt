package com.lockin.android.cloud

import com.lockin.android.data.weeklyGoal
import com.lockin.android.data.putGoal
import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.edit
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.Query
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import com.lockin.android.Keys
import com.lockin.android.TAG
import com.lockin.android.billing.Billing
import com.lockin.android.data.AppKeys
import com.lockin.android.data.OnboardingKeys
import com.lockin.android.data.accountSessions
import com.lockin.android.data.schedules
import com.lockin.android.data.sessionLog
import com.lockin.android.domain.AccountLog
import com.lockin.android.domain.ScheduleSync
import com.lockin.android.domain.Scheduled
import com.lockin.android.domain.SharedSettings
import com.lockin.android.store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.time.ZoneId

/**
 * What the account shares between its devices besides a running session and the Pack (docs/sync/SYNC_SPEC.md): the
 * sessions of every device, kept on the phone for the numbers to count from; this phone's schedules; the weekly goal and
 * whether L.White shows. Runs while signed in; nothing is written until the account's config has been heard.
 */
object AccountSync {
    /** The account is being deleted: a write now would bring part of it back. */
    @Volatile internal var deleting = false

    private fun read(q: Query): Flow<Any?> = callbackFlow {
        val l = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) { trySend(snapshot.value) }
            override fun onCancelled(error: DatabaseError) { Log.w(TAG, "account sync: ${error.message}") }
        }
        q.addValueEventListener(l)
        awaitClose { q.removeEventListener(l) }
    }

    internal fun start(context: Context, scope: CoroutineScope) {
        // Sessions from before the kind was kept, once each.
        scope.launch {
            context.store.edit { p ->
                val log = p.sessionLog()
                if (log.any { it.kind == null }) p[Keys.LOG] = log.mapTo(hashSetOf()) { Scheduled.stamp(it, p.schedules(), ZoneId.systemDefault()).encode() }
            }
        }
        val uids = Cloud.user.map { it?.uid }.distinctUntilChanged()
        scope.launch { uids.collectLatest { uid -> if (uid == null) forget(context) else history(context, uid) } }
        scope.launch { uids.collectLatest { uid -> if (uid != null) settings(context, uid) } }
        scope.launch { uids.collectLatest { uid -> if (uid != null) schedules(context, uid) } }
    }

    /** Signed out: the numbers are this phone's alone again. */
    private suspend fun forget(context: Context) {
        context.store.edit {
            it.remove(AppKeys.ACCOUNT_SESSIONS)
            it.remove(AppKeys.ACCOUNT_SESSIONS_OF)
        }
    }

    private suspend fun history(context: Context, uid: String) {
        // Another account's sessions are never counted as this one's.
        context.store.edit {
            if (it[AppKeys.ACCOUNT_SESSIONS_OF] != uid) {
                it.remove(AppKeys.ACCOUNT_SESSIONS)
                it.remove(AppKeys.ACCOUNT_SESSIONS_OF)
            }
        }
        val from = (Cloud.serverNow() - AccountLog.BACK_MS).toDouble()
        read(Cloud.db.getReference("users/$uid/${SharedHistory.SESSIONS}").orderByChild("timestamp").startAt(from)).collectLatest { node ->
            context.store.edit {
                val now = AccountLog.stamp(AccountLog.read(node), it.accountSessions(), it.sessionLog(), it.schedules(), ZoneId.systemDefault())
                    .mapTo(hashSetOf()) { e -> e.encode() }
                if (it[AppKeys.ACCOUNT_SESSIONS] == now && it[AppKeys.ACCOUNT_SESSIONS_OF] == uid) return@edit
                it[AppKeys.ACCOUNT_SESSIONS] = now
                it[AppKeys.ACCOUNT_SESSIONS_OF] = uid
            }
        }
    }

    private suspend fun settings(context: Context, uid: String) {
        val here = context.store.data.map {
            val goal = it.weeklyGoal()
            SharedSettings(goal.sessions, it[AppKeys.SHOW_PARROT] ?: true, goal.next) to SharedSettings.decode(it[AppKeys.SETTINGS_AGREED], uid)
        }.distinctUntilChanged()
        combine(here, read(Cloud.db.getReference("users/$uid/config")), Cloud.connection, com.lockin.android.data.today) { (mine, base), config, online, day ->
            listOf(mine, base, (config as? Map<*, *>)?.takeIf { online }, day)
        }.collectLatest { (m, b, c, d) ->
            val mine = m as SharedSettings
            val base = b as SharedSettings?
            val config = c as Map<*, *>?
            if (config == null || deleting) return@collectLatest
            val step = SharedSettings.step(base, mine, config, d as java.time.LocalDate)
            if (step.write.isNotEmpty() && !put(step.write.mapKeys { "users/$uid/config/${it.key}" })) return@collectLatest
            if (step.settled == base && step.settled == mine) return@collectLatest
            context.store.edit {
                // Changed again meanwhile: the next round has it.
                if (it.weeklyGoal() != com.lockin.android.domain.GoalChange.Goal(mine.goal, mine.next) || (it[AppKeys.SHOW_PARROT] ?: true) != mine.parrot) return@edit
                it.putGoal(com.lockin.android.domain.GoalChange.Goal(step.settled.goal, step.settled.next))
                if (step.settled.parrot != mine.parrot) it[AppKeys.SHOW_PARROT] = step.settled.parrot
                it[AppKeys.SETTINGS_AGREED] = step.settled.encode(uid)
            }
        }
    }

    private suspend fun schedules(context: Context, uid: String) {
        val me = SessionSync.deviceId(context)
        val path = "users/$uid/schedules"
        // Without Pro they don't run, so the account doesn't show them.
        val mine = combine(context.store.data.map { it.schedules() }.distinctUntilChanged(), Billing.state) { list, _ ->
            if (Billing.knownFree(context)) emptyList() else list
        }.distinctUntilChanged()
        val known = read(Cloud.db.getReference("users/$uid/config")).map { it != null }.distinctUntilChanged()
        combine(mine, read(Cloud.db.getReference(path)), known, Cloud.connection) { list, server, account, online ->
            if (account && online) ScheduleSync.changes(me, list, server, ServerValue.TIMESTAMP) else emptyMap()
        }.collectLatest { changes ->
            if (changes.isNotEmpty() && !deleting) put(changes.mapKeys { "$path/${it.key}" })
        }
    }

    private suspend fun put(updates: Map<String, Any?>): Boolean = try {
        Cloud.db.reference.updateChildren(updates).await()
        true
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "${updates.keys.map { it.substringAfter("users/").substringAfter('/') }} not written: ${e.message}")
        false
    }

    /** Signing out: this phone's schedules no longer reach the account's other devices. */
    internal suspend fun leaving(context: Context) {
        val uid = Cloud.user.value?.uid ?: return
        if (!Cloud.online()) return
        withTimeoutOrNull(2_000) {
            runCatching {
                val path = "users/$uid/schedules"
                val changes = ScheduleSync.changes(SessionSync.deviceId(context), emptyList(), Cloud.db.getReference(path).get().await().value, 0)
                if (changes.isNotEmpty()) put(changes.mapKeys { "$path/${it.key}" })
            }
        }
    }
}
