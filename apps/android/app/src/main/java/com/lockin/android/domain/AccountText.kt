package com.lockin.android.domain

/**
 * The account screens' words, and when the "not verified" line shows. Android itself never requires a verified
 * email: only the laptop app does, so the phone just says so and offers to resend.
 */
object AccountText {
    /** Create an account, under the title. Billing off: an account is optional. */
    const val CREATE_OPTIONAL = "Optional: everything works without one. We'll email a link to confirm the address."
    /** Billing on (BILLING_ENABLED): a subscription needs an account, so it isn't optional. */
    const val CREATE_WITH_BILLING = "Your account holds your subscription and backs up your sessions. We'll email a link to confirm the address."
    fun createLine(billing: Boolean): String = if (billing) CREATE_WITH_BILLING else CREATE_OPTIONAL
    /** Delete account, before anything is deleted (billing builds): a subscription lives in Google Play, not here. */
    const val SUBSCRIPTION_WARNING = "Deleting your account doesn't cancel your subscription. Cancel it in Google Play first."
    const val OPEN_PLAY_SUBSCRIPTIONS = "Open Google Play subscriptions"
    /** Same card: what deleting can't remove (functions/BILLING.md: payment records, 7 years from the last payment). */
    const val TAX_RECORDS = "Payment records we're required to keep for tax are kept for up to 7 years after your last payment."
    /** Shown on the screen right after "create account". */
    const val CHECK_EMAIL = "Check your email to verify your account. You'll need that to sign in on your laptop."
    const val RESEND = "Resend email"
    const val RESENT = "Sent. Check your inbox."
    /** Settings, under the email, until the account is verified: "not verified yet · resend email". */
    const val NOT_VERIFIED = "Not verified yet"

    /** After a successful delete. "keep them" is the default (first, primary, focused). */
    const val DELETED = "Your account is deleted."
    const val CLEAR_QUESTION = "Also clear the sessions saved on this phone?"
    const val CLEAR = "Clear them"
    const val KEEP = "Keep them"

    /** Signed in, and Firebase says the email isn't verified. Unknown (null) shows nothing. */
    fun showNotVerified(signedIn: Boolean, verified: Boolean?): Boolean = signedIn && verified == false
}

/** Settings → Change username. A Google account starts with a neutral one ("focus_4821"), never its email's name. */
object UsernameCopy {
    const val ROW = "Username"
    const val CHANGE = "Change username"
    const val TITLE = "Change username"
    const val LINE = "Friends see this. Letters, numbers and underscore."
    const val FIELD = "username"
    const val SAVE = "Save"
    const val SAVING = "Saving…"
}
