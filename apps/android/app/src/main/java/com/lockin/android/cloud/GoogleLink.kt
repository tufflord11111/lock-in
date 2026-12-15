package com.lockin.android.cloud

import kotlin.random.Random

// "Continue with Google" without a second account: the decision, behind a port so it tests with fakes.
// One person = one uid: a Google sign-in for an email that already has a password account asks for that password
// once, signs in to that account, and links Google to it (linkWithCredential).

/** A signed-in Firebase user, as the linker needs it. */
data class GoogleUser(val uid: String, val email: String?, val isNew: Boolean)

/** Firebase said this email already has an account with another sign-in method. */
class AccountExists(val email: String?) : Exception("account exists with a different credential")

/** Firebase Auth, reduced to the three calls the linker makes. FirebaseGoogleAuth is the real one. */
interface GoogleAuth {
    /** signInWithCredential(GoogleAuthProvider). Throws [AccountExists] on a collision. */
    suspend fun withGoogle(idToken: String): GoogleUser
    /** signInWithEmailAndPassword. Throws on a wrong password. */
    suspend fun withPassword(email: String, password: String): GoogleUser
    /** currentUser.linkWithCredential(GoogleAuthProvider). */
    suspend fun linkGoogle(idToken: String)
}

sealed interface GoogleStep {
    /** Signed in. [note] when Google couldn't be added to the account this time (still signed in, same uid). */
    data class Done(val note: String? = null) : GoogleStep
    /** The email has a password account: ask for its password, once, then [GoogleLinker.withPassword]. */
    data class NeedsPassword(val email: String, val idToken: String) : GoogleStep
    data class Problem(val message: String) : GoogleStep
}

object GoogleCopy {
    const val BUTTON = "Continue with Google"
    const val OR = "Or with email"
    fun askPassword(email: String) = "$email already has a Lock-In account. Enter its password once and Google is added to it."
    const val PASSWORD_BUTTON = "Add Google"
    const val NO_EMAIL = "Google didn't share an email for this account, so it can't be joined to yours. Sign in with email instead."
    const val NOT_LINKED = "Signed in. Google couldn't be added this time; next time, sign in with your password."
    const val CANCELLED_HINT = "No Google account picked."
    const val NO_ACCOUNT = "There's no Google account on this phone. Add one in Settings, or sign in with email."
}

class GoogleLinker(
    private val auth: GoogleAuth,
    /** A brand-new uid from Google: write its profile (CloudRules Registration). Throws to undo the sign-in. */
    private val onNewUser: suspend (GoogleUser) -> Unit,
    private val message: (Throwable) -> String,
) {
    suspend fun start(idToken: String): GoogleStep = try {
        val u = auth.withGoogle(idToken)
        if (u.isNew) onNewUser(u)
        GoogleStep.Done()
    } catch (e: AccountExists) {
        val email = e.email?.trim()?.takeIf { it.isNotEmpty() }
        if (email == null) GoogleStep.Problem(GoogleCopy.NO_EMAIL) else GoogleStep.NeedsPassword(email, idToken)
    } catch (e: Exception) {
        GoogleStep.Problem(message(e))
    }

    /**
     * The password for [step]'s email: sign in to that account, then link Google to it. A wrong password keeps
     * [step] (the prompt stays, nothing is linked). A link that fails after a good password still leaves the user
     * signed in to their one account.
     */
    suspend fun withPassword(step: GoogleStep.NeedsPassword, password: String): GoogleStep {
        // No password, no sign-in and no link: the prompt stays as it was.
        if (password.isEmpty()) return step
        try {
            auth.withPassword(step.email, password)
        } catch (e: Exception) {
            return GoogleStep.Problem(message(e))
        }
        return try {
            auth.linkGoogle(step.idToken)
            GoogleStep.Done()
        } catch (e: Exception) {
            GoogleStep.Done(GoogleCopy.NOT_LINKED)
        }
    }
}

/** How deleting the account confirms who it is: re-authenticate with its password, or with Google. */
enum class DeleteConfirm { Password, Google }

object DeleteConfirmRule {
    /**
     * From the account's sign-in methods (Firebase providerData ids): a password ("password") is asked for only when
     * the account has one. An account Google made (or one Firebase took the unverified password off) confirms with a
     * fresh Google sign-in, never a password field it can't fill. Unknown (null): the password, as before.
     */
    fun of(providerIds: List<String>?): DeleteConfirm =
        if (providerIds == null || "password" in providerIds) DeleteConfirm.Password
        else if ("google.com" in providerIds) DeleteConfirm.Google
        else DeleteConfirm.Password
}

/**
 * A username for a new Google account: a neutral handle like "focus_4821", never anything from the email (friends
 * see the username). Desktop's charset is letters, digits and underscore, so "_", not "-". Changeable in Settings.
 */
object GoogleUsername {
    const val PREFIX = "focus_"
    fun candidate(random: Random = Random.Default): String = PREFIX + random.nextInt(1000, 10000)
}
