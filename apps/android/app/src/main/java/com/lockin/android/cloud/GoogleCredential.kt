package com.lockin.android.cloud

import android.app.Activity
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.lockin.android.R

/** What Credential Manager's "Sign in with Google" gave back. */
sealed interface GoogleToken {
    data class Token(val idToken: String) : GoogleToken
    data object Cancelled : GoogleToken
    data class Failed(val message: String) : GoogleToken
}

/**
 * Credential Manager's Sign in with Google (the button flow: every Google account on the phone, not only ones
 * that signed in before), for the Firebase project's web client id (google-services.json, client type 3).
 * Needs this app's signing key fingerprint on the Firebase Android app, or Google refuses with a developer error.
 */
suspend fun googleIdToken(activity: Activity): GoogleToken {
    val option = GetSignInWithGoogleOption.Builder(activity.getString(R.string.default_web_client_id)).build()
    val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
    return try {
        val c = CredentialManager.create(activity).getCredential(activity, request).credential
        if (c is CustomCredential && c.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            GoogleToken.Token(GoogleIdTokenCredential.createFrom(c.data).idToken)
        } else {
            GoogleToken.Failed("Google sign-in didn't return an account. Try again, or sign in with email.")
        }
    } catch (e: GetCredentialCancellationException) {
        GoogleToken.Cancelled
    } catch (e: NoCredentialException) {
        GoogleToken.Failed(GoogleCopy.NO_ACCOUNT)
    } catch (e: GetCredentialException) {
        GoogleToken.Failed("Google sign-in didn't work just now. Try again, or sign in with email.")
    } catch (e: GoogleIdTokenParsingException) {
        GoogleToken.Failed("Google sign-in didn't work just now. Try again, or sign in with email.")
    }
}
