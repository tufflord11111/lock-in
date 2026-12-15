package com.lockin.android.cloud

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import com.lockin.android.Session
import com.lockin.android.TAG
import com.lockin.android.data.AppKeys
import com.lockin.android.data.sessionLog
import com.lockin.android.store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.util.Collections

/** Session marks already uploaded: CloudRecord.mark per entry. */
val UPLOADED = stringSetPreferencesKey("cloud_uploaded")

/**
 * Sign-in (email and password only) and the one-way upload of finished sessions. Everything else in the app works
 * signed out. The database keeps its own disk queue (persistence), so a session that ends offline uploads when the
 * phone is back online, even after a restart.
 */
object Cloud {

    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val auth: FirebaseAuth get() = FirebaseAuth.getInstance()

    // Persistence must be switched on before the first reference is taken; this lazy is the only way in.
    internal val db: FirebaseDatabase by lazy {
        FirebaseDatabase.getInstance().apply {
            setPersistenceEnabled(true)
        }
    }

    private val _user = MutableStateFlow<FirebaseUser?>(null)
    // The saved sign-in has been read (setUp runs off the main thread).
    private val ready = MutableStateFlow(false)
    val user: StateFlow<FirebaseUser?> = _user

    private val _verified = MutableStateFlow<Boolean?>(null)
    /** Whether the signed-in account's email is verified (null when signed out). The laptop needs it; this app doesn't. */
    val verified: StateFlow<Boolean?> = _verified

    private val _userName = MutableStateFlow<String?>(null)
    /** users/$uid/public/userName, for "hi, {name}". Read only. */
    val userName: StateFlow<String?> = _userName

    @Volatile private var connected = false
    private val _connection = MutableStateFlow(false)
    /** Connected to the database (.info/connected), to watch. */
    val connection: StateFlow<Boolean> = _connection
    // No uploads while an account is being created: if registration rolls back, nothing may be left behind.
    @Volatile private var registering = false
    private val nudge = MutableStateFlow(0)
    @Volatile private var offset: Long? = null
    private val inFlight = Collections.synchronizedSet(mutableSetOf<String>())
    // Writes the rules refused, and the process start they were refused in (UploadBackoff): not retried until the next.
    private val PROCESS = System.nanoTime()
    @Volatile private var refused: Map<String, Long> = emptyMap()

    private fun mayTry(key: String) = UploadBackoff.shouldTry(key, refused, PROCESS)

    @Synchronized
    private fun failed(key: String, e: Throwable?): UploadBackoff.Failure {
        val f = UploadBackoff.classify(e?.message)
        refused = UploadBackoff.after(key, f, refused, PROCESS)
        if (f == UploadBackoff.Failure.REFUSED) Log.w(TAG, "$key refused (${e?.message}); left until the next app start")
        return f
    }
    private var nameRef: Pair<String, ValueEventListener>? = null
    private var started = false

    /** Server time minus this phone's clock, only while signed in and online. Saved with each heartbeat. */
    fun currentOffset(): Long? = if (connected && _user.value != null) offset else null

    /** Waits up to [ms] for the saved sign-in to be read; false if it wasn't in time. */
    internal suspend fun awaitReady(ms: Long): Boolean = withTimeoutOrNull(ms) { ready.first { it } } != null

    /**
     * Sets up sign-in, the database and the upload. Returns at once: Firebase reads its saved sign-in and opens
     * its disk cache on first use, so the setup runs on a background thread, never the main one (StrictMode sweep).
     */
    @Synchronized
    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        scope.launch(Dispatchers.IO) { setUp(app) }
    }

    @Volatile private var app: Context? = null

    private fun setUp(app: Context) {
        this.app = app
        _user.value = auth.currentUser
        _verified.value = auth.currentUser?.isEmailVerified
        ready.value = true
        var watchedUid: String? = null
        auth.addAuthStateListener { a ->
            _user.value = a.currentUser
            _verified.value = a.currentUser?.isEmailVerified
            Log.i(TAG, "account signed ${if (a.currentUser != null) "in" else "out"}")
            watchName(a.currentUser)
            // The shared session follows the account; a token refresh fires this too, so only on a real change.
            val uid = a.currentUser?.uid
            if (uid != watchedUid) {
                watchedUid = uid
                SessionSync.watch(app, uid)
            }
        }
        watchName(auth.currentUser)
        db.getReference(".info/connected").addValueEventListener(listener {
            connected = it.getValue(Boolean::class.java) == true
            _connection.value = connected
            Log.i(TAG, "cloud connected=$connected")
            // The shared history reads before it writes, so it waits for a connection; retry when one comes back.
            if (connected) nudge.value++
        })
        db.getReference(".info/serverTimeOffset").addValueEventListener(listener { snap ->
            val o = (snap.value as? Number)?.toLong() ?: return@listener
            offset = o
            if (connected && _user.value != null) {
                // A fresh offset in this boot: settle any "unconfirmed" reboot waiting for one.
                scope.launch { Session.verifyUnconfirmed(app, o, System.currentTimeMillis(), SystemClock.elapsedRealtime()) }
            }
        })
        // 0.6's laptop status and honest minutes: inert until switched on (DeviceWatch).
        DeviceWatch.start(app, scope)
        // The phone reporting in: lastSeen and kind every 60 s while signed in (DeviceReport).
        DeviceReport.start(app, scope)
        // What friends see: locked in now, and this week's minutes if they're shared (PackSync).
        PackSync.start(app, scope)
        // Every device's sessions, this phone's schedules, the weekly goal and the parrot (AccountSync).
        AccountSync.start(app, scope)
        // Upload whatever isn't up yet, whenever the log or the account changes.
        scope.launch {
            combine(app.store.data, user, nudge) { p, u, _ -> p to u }.collect { (p, u) ->
                if (u != null && !registering) {
                    val done = p[UPLOADED] ?: emptySet()
                    upload(app, u.uid, p.sessionLog(), done)
                    uploadShared(app, u.uid, p.sessionLog(), done)
                    backfill(app, u.uid, done)
                    // A shared session's end this phone still owes (SessionSync.flushEnd waits until it's allowed).
                    // Shared-session writes still owed (a fuse sent offline, an end): out now that there's a chance.
                    if (connected && (!p[com.lockin.android.Keys.PENDING_ENDS].isNullOrEmpty() || !p[com.lockin.android.Keys.PENDING_FUSES].isNullOrEmpty())) {
                        scope.launch { SessionSync.flushPending(app) }
                    }
                }
            }
        }
    }

    private fun listener(on: (DataSnapshot) -> Unit) = object : ValueEventListener {
        override fun onDataChange(snapshot: DataSnapshot) = on(snapshot)
        override fun onCancelled(error: DatabaseError) {
            Log.w(TAG, "cloud listener cancelled: ${error.message}")
        }
    }

    private fun watchName(u: FirebaseUser?) {
        nameRef?.let { (path, l) -> db.getReference(path).removeEventListener(l) }
        nameRef = null
        _userName.value = null
        if (u == null) return
        val path = "users/${u.uid}/public/userName"
        val l = listener { _userName.value = it.getValue(String::class.java)?.takeIf { n -> n.isNotBlank() } }
        db.getReference(path).addValueEventListener(l)
        nameRef = path to l
    }

    private fun upload(context: Context, uid: String, log: List<com.lockin.android.domain.SessionEntry>, done: Set<String>) {
        for (entry in log) {
            val mark = CloudRecord.mark(uid, entry)
            if (!SharedHistory.uploads(entry)) continue
            if (mark in done || !mayTry(mark) || !inFlight.add(mark)) continue
            val path = CloudPaths.session(uid, CloudPaths.key(entry))
            Log.i(TAG, "uploading ${entry.id}")
            db.getReference(path).setValue(CloudRecord.of(entry))
                .addOnSuccessListener {
                    Log.i(TAG, "uploaded ${entry.id} (${entry.reason})")
                    // Keep it in flight until the mark is saved, or the store change this causes re-sends it.
                    scope.launch {
                        context.store.edit { it[UPLOADED] = (it[UPLOADED] ?: emptySet()) + mark }
                        inFlight.remove(mark)
                    }
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "upload ${entry.id} failed: ${e.message}")
                    failed(mark, e)
                    inFlight.remove(mark)
                }
        }
    }

    /** Server time now: this phone's clock plus the last .info/serverTimeOffset (the clock alone before one arrives). */
    internal fun serverNow(): Long = System.currentTimeMillis() + (offset ?: 0L)

    /** Connected to the database right now (.info/connected). */
    internal fun online(): Boolean = connected

    /** Whether this process has heard the server's clock yet (until then [serverNow] is only this phone's). */
    internal fun offsetKnown(): Boolean = offset != null

    internal fun isConnected(): Boolean = connected

    /** Each finished session into the shared sessionHistory + history/{date}, once per account (SharedHistory). */
    private fun uploadShared(context: Context, uid: String, log: List<com.lockin.android.domain.SessionEntry>, done: Set<String>) {
        if (!connected) return
        for (entry in log) {
            // A followed session is the other device's to write (DESIGN c): it never leaves this phone.
            if (!SharedHistory.uploads(entry)) continue
            val mark = SharedHistory.mark(uid, CloudPaths.key(entry))
            if (mark in done || !mayTry(mark) || !inFlight.add(mark)) continue
            scope.launch {
                try {
                    if (writeShared(mark, SharedHistory.of(uid, entry, serverNow(), ZoneId.systemDefault(), SessionSync.deviceId(context)))) {
                        context.store.edit { it[UPLOADED] = (it[UPLOADED] ?: emptySet()) + mark }
                    }
                } finally {
                    inFlight.remove(mark)
                }
            }
        }
    }

    /**
     * Once per account: every old androidSessionHistory record on the server (this install's or an earlier one's)
     * into the shared history. Write-once keys make a rerun, or a race with [uploadShared], harmless.
     */
    private fun backfill(context: Context, uid: String, done: Set<String>) {
        val mark = SharedHistory.backfillMark(uid)
        if (!connected || mark in done || !mayTry(mark) || !inFlight.add(mark)) return
        scope.launch {
            try {
                val old = db.getReference(CloudPaths.prefix(uid).trimEnd('/')).get().await()
                val written = mutableSetOf<String>()
                var all = true
                for (child in old.children) {
                    val w = SharedHistory.fromLegacy(uid, child.key, child.value, serverNow(), ZoneId.systemDefault())
                    if (w == null) {
                        Log.w(TAG, "backfill: skipped ${child.key}, not a record this app wrote")
                        continue
                    }
                    val m = SharedHistory.mark(uid, w.key)
                    if (m in done || !mayTry(m)) {
                        if (m !in done) all = false
                        continue
                    }
                    if (!inFlight.add(m)) continue
                    try {
                        if (writeShared(m, w)) written += m else all = false
                    } finally {
                        inFlight.remove(m)
                    }
                }
                Log.i(TAG, "backfill: ${written.size} of ${old.childrenCount} old records added (complete=$all)")
                context.store.edit { it[UPLOADED] = (it[UPLOADED] ?: emptySet()) + written + (if (all) setOf(mark) else emptySet()) }
            } catch (e: Exception) {
                Log.w(TAG, "backfill failed, will retry: ${e.message}")
                failed(mark, e)
            } finally {
                inFlight.remove(mark)
            }
        }
    }

    /**
     * One shared write, read first like desktop: true once sessionHistory/{key} exists (written now or before).
     * A refused update whose record now exists was a race we lost, which is fine; anything else is a failure.
     */
    private suspend fun writeShared(mark: String, w: SharedHistory.Write): Boolean {
        val at = db.getReference(w.sessionPath)
        return try {
            if (at.get().await().exists()) return true
            val updates = mutableMapOf<String, Any>(w.sessionPath to w.record)
            w.dayPath?.let { updates[it] = ServerValue.increment(w.minutes) }
            db.reference.updateChildren(updates).await()
            Log.i(TAG, "shared history: added ${w.key}")
            true
        } catch (e: Exception) {
            val there = runCatching { at.get().await().exists() }.getOrDefault(false)
            if (!there) {
                Log.w(TAG, "shared history ${w.key} failed: ${e.message}")
                failed(mark, e)
            }
            there
        }
    }

    suspend fun signIn(email: String, password: String) = withContext(Dispatchers.IO) {
        auth.signInWithEmailAndPassword(email.trim(), password).await()
    }

    /** A username that's already someone else's. */
    class UsernameTaken : Exception("username taken")
    /** The profile couldn't be written; the new account was rolled back. */
    class ProfileWriteFailed : Exception("profile write failed")

    /**
     * Desktop's registration (useAuth.ts registerInner): create the auth user, send the verification email (desktop
     * gates on it), then write config + public + usernames/{handle} in one update. A taken handle or a failed write
     * rolls the auth user back, so no account is left without its profile.
     */
    suspend fun createAccount(email: String, password: String, username: String) = withContext(Dispatchers.IO) {
        registering = true
        try {
            val u = auth.createUserWithEmailAndPassword(email.trim(), password).await().user ?: throw ProfileWriteFailed()
            u.sendEmailVerification().addOnFailureListener { Log.w(TAG, "verification email failed: ${it.message}") }
            runCatching { u.getIdToken(true).await() }
            writeProfile(u, email, username, undo = true)
        } finally {
            registering = false
            // Uploads waited for the profile; nudge them now.
            nudge.value++
        }
    }

    /** The three registration paths. A taken handle throws [UsernameTaken]; with [undo], any failure deletes [u]. */
    private suspend fun writeProfile(u: FirebaseUser, email: String, username: String, undo: Boolean) {
        val updates = Registration.updates(u.uid, u.email ?: email.trim(), username, java.time.Instant.now().toString())
        try {
            db.reference.updateChildren(updates).await()
        } catch (e: com.google.firebase.database.DatabaseException) {
            val taken = e.message.orEmpty().contains("ermission")
            if (undo) runCatching { u.delete().await() }.onFailure { auth.signOut() }
            throw if (taken) UsernameTaken() else ProfileWriteFailed()
        } catch (e: Exception) {
            if (undo) runCatching { u.delete().await() }.onFailure { auth.signOut() }
            throw ProfileWriteFailed()
        }
    }

    /** The account's email isn't verified: the rules let it keep its username but not claim a new one. */
    class NeedsVerifiedEmail : Exception("email not verified")

    /** users/$uid/config/username, the reservation key ("focus_4821"); null when signed out or an older account shape. */
    suspend fun usernameKey(): String? = withContext(Dispatchers.IO) {
        val u = auth.currentUser ?: return@withContext null
        db.getReference("users/${u.uid}/config/username").get().await().getValue(String::class.java)
    }

    /**
     * "Change username": claims the new key, frees the old one and renames config + public in one update
     * ([Registration.rename]). Taken: [UsernameTaken]. An unverified email can't claim one: [NeedsVerifiedEmail].
     */
    suspend fun changeUsername(username: String) = withContext(Dispatchers.IO) {
        val u = auth.currentUser ?: throw ProfileWriteFailed()
        val from = usernameKey() ?: throw ProfileWriteFailed()
        val updates = Registration.rename(u.uid, from, username)
        if (updates.isEmpty()) return@withContext
        if (!u.isEmailVerified && runCatching { u.reload().await(); auth.currentUser?.isEmailVerified }.getOrNull() != true) {
            throw NeedsVerifiedEmail()
        }
        try {
            db.reference.updateChildren(updates).await()
        } catch (e: com.google.firebase.database.DatabaseException) {
            throw if (e.message.orEmpty().contains("ermission")) UsernameTaken() else ProfileWriteFailed()
        }
    }

    /** Firebase Auth for "Continue with Google" (GoogleLink.kt). */
    private object FirebaseGoogleAuth : GoogleAuth {
        override suspend fun withGoogle(idToken: String): GoogleUser = withContext(Dispatchers.IO) {
            try {
                val r = auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
                val u = r.user ?: error("no user")
                GoogleUser(u.uid, u.email, r.additionalUserInfo?.isNewUser == true)
            } catch (e: FirebaseAuthUserCollisionException) {
                throw AccountExists(e.email)
            }
        }

        override suspend fun withPassword(email: String, password: String): GoogleUser = withContext(Dispatchers.IO) {
            val u = auth.signInWithEmailAndPassword(email.trim(), password).await().user ?: error("no user")
            GoogleUser(u.uid, u.email, false)
        }

        override suspend fun linkGoogle(idToken: String) = withContext(Dispatchers.IO) {
            val u = auth.currentUser ?: error("not signed in")
            u.linkWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
            Unit
        }
    }

    /**
     * A new account from Google: its profile, as desktop registration writes it, with a neutral username
     * ("focus_4821", a new number if taken, a few tries). If none can be written the new uid is deleted, as
     * createAccount does. Never a name from the email: friends see the username.
     */
    private suspend fun googleProfile(g: GoogleUser) {
        registering = true
        try {
            val u = auth.currentUser ?: throw ProfileWriteFailed()
            for (attempt in 0 until 4) {
                try {
                    writeProfile(u, g.email.orEmpty(), GoogleUsername.candidate(), undo = false)
                    return
                } catch (e: UsernameTaken) {
                    // Try the next name.
                } catch (e: Exception) {
                    break
                }
            }
            // No profile: no half-made account either.
            runCatching { u.delete().await() }.onFailure { auth.signOut() }
            throw ProfileWriteFailed()
        } finally {
            registering = false
            nudge.value++
        }
    }

    /** "Continue with Google": the linker over real Firebase. */
    fun googleLinker() = GoogleLinker(FirebaseGoogleAuth, { googleProfile(it) }, ::message)

    /**
     * Reloads the signed-in account so a verification done from the email shows up here. Called when the app comes
     * back to the front; quiet when signed out or offline.
     */
    fun refreshUser() {
        scope.launch(Dispatchers.IO) {
            val u = auth.currentUser ?: return@launch
            runCatching { u.reload().await() }.onFailure { Log.i(TAG, "account reload skipped: ${it.message}") }
            _verified.value = auth.currentUser?.isEmailVerified
        }
    }

    /** Reads the account again and renews its sign-in, so the database hears of an email confirmed since. False: it isn't. */
    internal suspend fun renewSignIn(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val u = auth.currentUser ?: return@runCatching false
            u.reload().await()
            val ok = auth.currentUser?.isEmailVerified == true
            if (ok) u.getIdToken(true).await()
            _verified.value = ok
            ok
        }.getOrDefault(false)
    }

    /** Sends the verification email again. */
    suspend fun resendVerification() = withContext(Dispatchers.IO) {
        (auth.currentUser ?: error("not signed in")).sendEmailVerification().await()
    }

    suspend fun sendReset(email: String) = withContext(Dispatchers.IO) {
        auth.sendPasswordResetEmail(email.trim()).await()
    }

    /** Signs out of the account. Sessions stay on this phone. */
    fun signOut() {
        scope.launch(Dispatchers.IO) {
            PackSync.leaving()
            app?.let { AccountSync.leaving(it) }
            auth.signOut()
        }
    }

    /**
     * Desktop's Delete Account (apps/web DeleteAccountButton), after re-authenticating first: out of its friends' lists
     * (best effort), then every usernames/{key}
     * this uid owns (found by value, never derived) and users/$uid (androidSessionHistory included) go in one atomic
     * update, then the auth user is deleted. If the data write fails, the account is left alone.
     */
    suspend fun deleteAccount(password: String) = deleteAccountWith {
        EmailAuthProvider.getCredential(it.email ?: error("no email on this account"), password)
    }

    /** The same, confirmed with a fresh Google sign-in instead (an account Google made has no password). */
    suspend fun deleteAccountWithGoogle(idToken: String) = deleteAccountWith { GoogleAuthProvider.getCredential(idToken, null) }

    /** How the signed-in account confirms a deletion: its password, or Google (DeleteConfirmRule). */
    fun deleteConfirm(): DeleteConfirm = DeleteConfirmRule.of(auth.currentUser?.providerData?.map { it.providerId })

    private suspend fun deleteAccountWith(credential: (FirebaseUser) -> com.google.firebase.auth.AuthCredential) = withContext(Dispatchers.IO) {
        val u = auth.currentUser ?: error("not signed in")
        u.reauthenticate(credential(u)).await()
        AccountSync.deleting = true
        try {
            PackSync.leaveAll(u.uid)
            val owned = db.getReference("usernames").orderByValue().equalTo(u.uid).get().await()
            val updates = hashMapOf<String, Any?>("users/${u.uid}" to null)
            for (child in owned.children) child.key?.let { updates["usernames/$it"] = null }
            Log.i(TAG, "delete account: ${updates.keys.sorted()}")
            db.reference.updateChildren(updates).await()
            u.delete().await()
        } finally {
            AccountSync.deleting = false
        }
    }

    /** Plain words for an auth failure. */
    fun message(e: Throwable): String = when (e) {
        is FirebaseAuthWeakPasswordException -> "Use at least 6 characters for the password."
        is FirebaseAuthUserCollisionException -> "There's already an account with that email. Sign in instead."
        is FirebaseAuthInvalidUserException -> "There's no account with that email."
        is FirebaseAuthInvalidCredentialsException ->
            if (e.errorCode == "ERROR_INVALID_EMAIL") "That email doesn't look right." else "That email and password don't match."
        is FirebaseNetworkException -> "Can't reach the internet. Try again when you're online."
        is UsernameTaken -> "That username is taken. Pick another."
        is ProfileWriteFailed -> "Couldn't finish setting up the account. Nothing was kept. Try again."
        is NeedsVerifiedEmail -> "Confirm your email first (check your inbox), then change your username."
        is FirebaseTooManyRequestsException -> "Too many tries. Wait a minute and try again."
        else -> "Something went wrong. Try again."
    }
}
