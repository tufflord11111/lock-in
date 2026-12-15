package com.lockin.android.cloud

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.datastore.preferences.core.edit
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.Query
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import com.lockin.android.Keys
import com.lockin.android.Session
import com.lockin.android.TAG
import com.lockin.android.data.AppKeys
import com.lockin.android.data.accountLog
import com.lockin.android.data.accountSessions
import com.lockin.android.data.liveSession
import com.lockin.android.domain.Pack
import com.lockin.android.domain.PackCopy
import com.lockin.android.store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.time.ZoneId

/** The Pack as a signed-in phone sees it now. */
data class PackView(
    val friends: List<Pack.Friend> = emptyList(),
    val requests: List<Pack.Request> = emptyList(),
    /** Your locked-in minutes this week, on every device: the same number as on You. */
    val myMinutes: Long = 0,
    /** The week is shared with friends (users/{uid}/pack exists). */
    val sharing: Boolean = false,
    /** Everyone's answers are in. */
    val loaded: Boolean = false,
)

/** How adding someone went. */
sealed interface Added {
    /** [both]: they had already added you. */
    data class Ok(val name: String, val both: Boolean) : Added
    data class Problem(val message: String) : Added
}

/**
 * The Pack over the same database paths as the laptop app (domain/Pack.kt has the shapes). Friends are read only while a
 * screen or L.White asks ([view]); refused reads are people who haven't added you back, tried again while the screen is open.
 */
@OptIn(ExperimentalCoroutinesApi::class)
object PackSync {
    /** [refused]: the rules said no. */
    internal data class Got(val value: Any?, val refused: Boolean = false)

    /** A refused friend is asked for again this often (the laptop's WAITING_MS): older apps send no request back. */
    internal const val WAITING_MS = 2_000L

    /** Friends who've just added you back ([Pack.addedBack]): what they refused is asked for at once. */
    private val addedBack = MutableSharedFlow<String>(extraBufferCapacity = 64)

    private fun read(q: Query): Flow<Got> = callbackFlow {
        val l = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) { trySend(Got(snapshot.value)) }
            override fun onCancelled(error: DatabaseError) { trySend(Got(null, refused = true)); close() }
        }
        q.addValueEventListener(l)
        awaitClose { q.removeEventListener(l) }
    }

    /** [ask], and again after a refusal ends it: at the next [nudge], or after [WAITING_MS] without one. */
    internal fun again(nudge: Flow<*> = emptyFlow<Unit>(), ask: () -> Flow<Got>): Flow<Got> = flow {
        while (true) {
            ask().collect { emit(it) }
            withTimeoutOrNull(WAITING_MS) { nudge.firstOrNull() ?: awaitCancellation() }
        }
    }.distinctUntilChanged()

    private fun readAgain(path: String, friend: String? = null): Flow<Got> =
        again(if (friend == null) emptyFlow<Unit>() else addedBack.filter { it == friend }) { read(Cloud.db.getReference(path)) }

    private fun <T> all(flows: List<Flow<T>>): Flow<List<T>> =
        if (flows.isEmpty()) flowOf(emptyList()) else combine(flows.map { f -> f.map<T, Any?> { it } }) { a -> @Suppress("UNCHECKED_CAST") (a.toList() as List<T>) }

    private fun name(got: Got?): String = ((got?.value as? Map<*, *>)?.get("userName") as? String)?.takeIf { it.isNotBlank() } ?: PackCopy.SOMEONE

    /** The week now, looked at again every ten minutes. */
    private val week: Flow<String> = flow {
        while (true) {
            emit(Pack.weekKey(System.currentTimeMillis(), ZoneId.systemDefault()))
            delay(10 * 60_000L)
        }
    }.distinctUntilChanged()

    private fun friend(uid: String, week: String): Flow<Pair<Pack.Friend, Boolean>> = combine(
        readAgain("users/$uid/public").map<Got, Got?> { it }.onStart { emit(null) },
        readAgain("users/$uid/presence", friend = uid).map<Got, Got?> { it }.onStart { emit(null) },
        // Refused or missing: they don't share their week.
        readAgain("users/$uid/pack", friend = uid).map<Got, Got?> { it }.onStart { emit(null) },
    ) { pub, presence, pack ->
        Pack.Friend(
            uid, name(pub), Pack.lockedSince(presence?.value, Cloud.serverNow()),
            waiting = presence?.refused == true, minutes = Pack.sharedMinutes(pack?.value, week),
        ) to (pub != null && presence != null && pack != null)
    }

    /** This week's minutes, worked out again when the log or the account's sessions change. [serverOnly]: without what isn't up yet. */
    private fun minutes(serverOnly: Boolean): Flow<Long> = (app ?: return flowOf(0L)).store.data.map {
        Pack.weekMinutes(if (serverOnly) it.accountSessions() else it.accountLog(), Cloud.serverNow(), ZoneId.systemDefault())
    }.distinctUntilChanged()

    /** Your friends and who's asking. A friend's own request is no question: it is heard here, and cleared. */
    private fun lists(uid: String): Flow<Pair<Set<String>, List<String>>> = flow {
        var heard = emptySet<String>()
        combine(readAgain("users/$uid/friends"), readAgain("friendRequests/$uid")) { f, r -> f to r }.collect { (f, r) ->
            val friends = Pack.friendKeys(f.value).keys
            val back = Pack.addedBack(r.value, friends)
            for (id in back - heard) {
                addedBack.tryEmit(id)
                Cloud.scope.launch {
                    runCatching { Cloud.db.reference.updateChildren(Pack.decline(uid, id)).await() }
                        .onFailure { Log.w(TAG, "a friend's request not cleared: ${it.message}") }
                }
            }
            heard = back
            emit(friends to Pack.requestUids(r.value, friends))
        }
    }.distinctUntilChanged()

    private fun view(uid: String): Flow<PackView> = week.flatMapLatest { w ->
        lists(uid).flatMapLatest { (friends, requests) ->
            combine(
                all(friends.sorted().map { friend(it, w) }),
                all(requests.map { id -> readAgain("users/$id/public").map { Pack.Request(id, name(it)) } }),
                readAgain("users/$uid/pack"), minutes(serverOnly = false),
            ) { people, asking, p, mine ->
                PackView(
                    friends = people.map { it.first }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }),
                    requests = asking,
                    myMinutes = mine,
                    sharing = p.value != null,
                    loaded = people.all { it.second },
                )
            }
        }
    }

    /** Null: signed out. Listens only while someone collects it. */
    val view: StateFlow<PackView?> by lazy {
        Cloud.user.map { it?.uid }.distinctUntilChanged()
            .flatMapLatest { uid -> if (uid == null) flowOf(null) else view(uid).onStart<PackView?> { emit(PackView()) } }
            .stateIn(Cloud.scope, SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), null)
    }

    /** Everyone's answers, heard from the server just now; null when signed out, offline or slower than [ms]. */
    suspend fun fresh(ms: Long): PackView? {
        if (Cloud.user.value == null) return null
        return withTimeoutOrNull(ms) {
            Cloud.connection.first { it }
            view.first { it?.loaded == true }
            // The phone's saved copy can answer first: give the server's a moment to replace it.
            delay(800)
            view.value?.takeIf { it.loaded }
        }
    }

    /** [wall], this phone's clock, as the server's. */
    fun serverTime(wall: Long): Long = wall + Cloud.serverNow() - System.currentTimeMillis()

    private fun me(): String = Cloud.user.value?.uid ?: error("not signed in")
    private fun refused(e: Throwable) = e.message.orEmpty().contains("ermission")

    /** Desktop's addFriend: the username's account, then your entry, then their request (or theirs to you goes). */
    suspend fun add(typed: String): Added {
        val handle = Pack.handle(typed) ?: return Added.Problem(PackCopy.BAD_USERNAME)
        return try {
            // Asked of the server, never the disk cache, so it can't add from an old copy; offline, it gives up.
            withTimeoutOrNull(15_000) {
                val me = me()
                val them = Cloud.db.getReference("usernames/$handle").get().await().value as? String
                    ?: return@withTimeoutOrNull Added.Problem(PackCopy.NOT_FOUND)
                if (them == me) return@withTimeoutOrNull Added.Problem(PackCopy.SELF)
                if (them in Pack.friendKeys(Cloud.db.getReference("users/$me/friends").get().await().value)) {
                    return@withTimeoutOrNull Added.Problem(PackCopy.ALREADY)
                }
                val name = name(Got(Cloud.db.getReference("users/$them/public").get().await().value)).takeIf { it != PackCopy.SOMEONE } ?: handle
                val asked = Cloud.db.getReference("friendRequests/$me/$them").get().await().exists()
                write(if (asked) Pack.accept(me, them) else Pack.add(me, them))
                tell(me, them)
                Added.Ok(name, both = asked)
            } ?: Added.Problem(PackCopy.FAILED)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "add friend failed: ${e.message}")
            Added.Problem(if (refused(e)) PackCopy.UNVERIFIED else PackCopy.FAILED)
        }
    }

    /**
     * The rules take a friend only from a confirmed email, and the sign-in remembers "not confirmed" for up to an hour:
     * refused once, it is renewed and tried again.
     */
    private suspend fun write(updates: Map<String, Any?>) {
        try {
            Cloud.db.reference.updateChildren(updates).await()
        } catch (e: Exception) {
            if (!refused(e) || !Cloud.renewSignIn()) throw e
            Cloud.db.reference.updateChildren(updates).await()
        }
    }

    /** Null when it went through, else what to say. */
    private suspend fun tryWrite(updates: suspend (me: String) -> Map<String, Any?>): String? = try {
        withTimeoutOrNull(15_000) { write(updates(me())); "" }.let { if (it == null) PackCopy.FAILED else null }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "pack write failed: ${e.message}")
        if (refused(e)) PackCopy.UNVERIFIED else PackCopy.FAILED
    }

    /**
     * Tell them you've added them, after the entry the rules check it against. To someone who asked first it is the
     * request back: their Pack hears it live, shows you at once and clears it. Best effort, as on the laptop: you've added
     * them whether or not they can be told.
     */
    private suspend fun tell(me: String, them: String) {
        runCatching {
            val (path, body) = Pack.request(me, them, ServerValue.TIMESTAMP)
            Cloud.db.getReference(path).setValue(body).await()
        }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            Log.w(TAG, "friend request not sent: ${it.message}")
        }
    }

    suspend fun accept(uid: String): String? {
        val problem = tryWrite { Pack.accept(it, uid) }
        // Nothing to wait for: the accept is in.
        if (problem == null) Cloud.user.value?.uid?.let { me -> Cloud.scope.launch { tell(me, uid) } }
        return problem
    }
    suspend fun decline(uid: String): String? = tryWrite { Pack.decline(it, uid) }
    suspend fun remove(uid: String): String? = tryWrite { me ->
        val key = Pack.friendKeys(Cloud.db.getReference("users/$me/friends").get().await().value)[uid] ?: uid
        Pack.remove(me, uid, key)
    }

    // ─ What friends see ─

    private var app: Context? = null

    /** This phone's running session as presence says it, and whose: "uid|its start on this phone|the server's time for that". */
    private val SHOWN = androidx.datastore.preferences.core.stringPreferencesKey("pack_shown")

    private class Shown(val uid: String, val wall: Long, val at: Long)
    private fun shown(s: String?): Shown? = s?.split('|')?.takeIf { it.size == 3 }?.let { (u, w, a) -> Shown(u, w.toLongOrNull() ?: return null, a.toLongOrNull() ?: return null) }

    /**
     * Keeps two things right while signed in and online: this phone's presence row ("locked in since") while a
     * session runs on it, and the shared week's minutes, only if you share them. Nobody added: no presence.
     */
    internal fun start(context: Context, scope: CoroutineScope) {
        app = context
        val uids = Cloud.user.map { it?.uid }.distinctUntilChanged()
        scope.launch {
            uids.flatMapLatest { uid -> if (uid == null) emptyFlow() else presence(context, uid) }.collectLatest { it() }
        }
        scope.launch {
            uids.flatMapLatest { uid -> if (uid == null) emptyFlow() else week(uid) }.collectLatest { it() }
        }
    }

    private fun presence(context: Context, uid: String): Flow<suspend () -> Unit> {
        val session = context.store.data.map { p ->
            Pack.shownStart(p.liveSession(Session.bootCount(context), SystemClock.elapsedRealtime())?.startedWall, p[Keys.KIND]) to p[SHOWN]
        }.distinctUntilChanged()
        return combine(
            session, read(Cloud.db.getReference("users/$uid/friends")), read(Cloud.db.getReference("users/$uid/presence")), Cloud.connection,
        ) { (wall, mark), friends, now, online ->
            suspend {
                val me = SessionSync.deviceId(context)
                val last = shown(mark)?.takeIf { it.uid == uid }
                val started = wall?.takeIf { Pack.friendKeys(friends.value).isNotEmpty() }
                // The server's time for this start, worked out once: the clock's offset moves a little on every connection.
                val at = started?.let { w -> last?.takeIf { it.wall == w }?.at ?: (w + Cloud.serverNow() - System.currentTimeMillis()) }
                if (online && Cloud.offsetKnown()) when (Pack.say(at, now.value, me)) {
                    Pack.Say.Locked -> {
                        context.store.edit { it[SHOWN] = "$uid|$started|$at" }
                        put("users/$uid/presence/$me", Pack.locked(at!!))
                    }
                    Pack.Say.Away -> put("users/$uid/presence/$me", Pack.away(ServerValue.TIMESTAMP))
                    Pack.Say.Nothing -> {}
                }
            }
        }
    }

    /**
     * Keeps the shared week right, from the server's records only, so the laptop works out the same number. Written when
     * this phone's number or the week changes, never because the node did: two devices would correct each other for ever.
     */
    private fun week(uid: String): Flow<suspend () -> Unit> =
        read(Cloud.db.getReference("users/$uid/pack")).map { it.value != null }.distinctUntilChanged().flatMapLatest { sharing ->
            if (!sharing) emptyFlow()
            else combine(week.flatMapLatest { w -> minutes(serverOnly = true).map { w to it } }, heard(uid), Cloud.connection) { (w, min), heard, online ->
                suspend {
                    if (heard && online) {
                        val now = runCatching { Cloud.db.getReference("users/$uid/pack").get().await().value }
                            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull()
                        val next = Pack.week(w, min)
                        // Gone: switched off meanwhile, here or on the laptop.
                        if (now != null && now != next) put("users/$uid/pack", next)
                    }
                }
            }
        }

    /** The account's sessions have been read, so a total of 0 is a real one. */
    private fun heard(uid: String): Flow<Boolean> =
        (app ?: return flowOf(false)).store.data.map { it[AppKeys.ACCOUNT_SESSIONS_OF] == uid }.distinctUntilChanged()

    private suspend fun put(path: String, value: Map<String, Any>) {
        runCatching { Cloud.db.getReference(path).setValue(value).await() }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            Log.w(TAG, "$path not written: ${it.message}")
        }
    }

    /** The Pack tab's switch. On writes this week; off takes it away from the server. */
    suspend fun share(on: Boolean): String? = tryWrite { me ->
        val w = Pack.weekKey(System.currentTimeMillis(), ZoneId.systemDefault())
        mapOf("users/$me/pack" to if (on) Pack.week(w, minutes(serverOnly = true).first()) else null)
    }

    /** Signing out mid-session: this phone can't take its "locked in" down later, so it goes now. */
    internal suspend fun leaving() {
        val context = app ?: return
        val uid = Cloud.user.value?.uid ?: return
        if (!Cloud.online()) return
        withTimeoutOrNull(2_000) {
            runCatching {
                val me = SessionSync.deviceId(context)
                val path = "users/$uid/presence"
                if (Pack.say(null, Cloud.db.getReference(path).get().await().value, me) == Pack.Say.Away) put("$path/$me", Pack.away(ServerValue.TIMESTAMP))
            }
        }
    }

    /** Before the account is deleted: out of its friends' lists, its requests both ways. Best effort, as on the laptop. */
    internal suspend fun leaveAll(uid: String) {
        withTimeoutOrNull(10_000) {
            runCatching {
                val friends = Pack.friendKeys(Cloud.db.getReference("users/$uid/friends").get().await().value).keys
                Cloud.db.reference.updateChildren(Pack.leaveAll(uid, friends)).await()
            }.onFailure { Log.w(TAG, "delete: friends clean-up: ${it.message}") }
        }
    }
}
