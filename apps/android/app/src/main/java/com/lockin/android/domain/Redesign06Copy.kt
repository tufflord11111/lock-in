package com.lockin.android.domain

/**
 * 0.6 redesign (docs/redesign/0.6-REDESIGN.md): the parrot's one name, used in three places only (the block screen,
 * the finish screen, the streak line).
 */
object ParrotName {
    const val NAME = "L.White"
}

/** Home, 0.6: the words. Verbatim in docs/spec/SCREENS.md. */
object HomeCopy06 {
    const val READY = "Ready when you are."
    /** A screen reader's name for the + box. */
    const val CUSTOM_A11Y = "Custom length"
    const val LOCK_IN = "Lock in"
    /** 0.6: the main button. Held about 1.5 s it starts; let go early, nothing happens. */
    const val HOLD_LOCK_IN = "Hold to lock in"
    /** TalkBack's name for the hold (double-tap and hold): "Lock in for 25 minutes". */
    fun holdA11y(m: Int): String = "Lock in for $m minutes"
    const val BACK_TO_SESSION = "Back to session"
    const val PICK_APPS = "Pick apps to block first"
    const val THIS_PHONE = "This phone"
    const val PHONE_LOCKED = "Phone · locked"
    const val LAPTOP_LOCKED = "Laptop · locked"

    /** The streak line, once per milestone: "3 days in a row. L.White noticed." */
    fun streak(days: Int): String = "$days days in a row. ${ParrotName.NAME} noticed."

    /** The phone-maker nudge, once, after session 1, on phones whose own page doesn't open by itself (HomeGates06.makerNudge). */
    const val NUDGE_TITLE = "Keep Lock-In running"
    const val NUDGE_BODY = "Some phones close apps in the background. Check that Lock-In isn't restricted."
    const val NUDGE_OPEN = "Open phone settings"
    const val NUDGE_LATER = "Not now"
    const val NUDGE_SMALL = "It stays in Settings."
}

/** The You page (Phase 2), opened from the photo on Home. Verbatim in docs/spec/SCREENS.md. */
object YouCopy {
    const val TITLE = "You"
    /** TalkBack: what a double-tap on the photo does. */
    const val OPEN = "Open your page"
    /** Above this week's counted session minutes ("1 h 40 min"). */
    const val LOCKED_IN = "Locked in this week"
    /** Under a session the laptop started. */
    const val ON_LAPTOP = "On your laptop"
    const val PHONE_TIME = "Phone time this week"
    const val PHONE_TIME_NOTE = "Measured on this phone since Monday."
    const val PHONE_TIME_NONE = "Nothing measured yet."
    const val PHONE_TIME_OFF = "Turn on usage access to see it. It stays on this phone."
    const val PHONE_TIME_ON = "Turn on"
    const val RECAP = "Weekly recap"
    const val BLOCKED_APPS = "Blocked apps"
    const val SUBSCRIPTION = "Subscription"
    const val SETTINGS = "Settings"
    /** Under You's short list (today's sessions, or the last 5): opens the History page. */
    const val SEE_ALL = "See all history ›"
    const val HISTORY = "History"
    const val NO_SESSIONS = "No sessions yet."
    /** On the week card, one line for every schedule that ran this week; a tap opens [KEPT_SHEET] with each one. */
    fun kept(kept: Int, ran: Int): String = "Schedules kept: $kept of $ran ›"
    const val KEPT_SHEET = "Schedules this week"
}

/** When Home's and You's one-time things show: the streak line, the phone-maker nudge, the weekly-goal question. */
object HomeGates06 {
    private const val NUDGE_AFTER = 1
    private const val GOAL_AFTER = 3
    val STREAK_MILESTONES = listOf(3, 7, 30)

    /** The milestone the streak line announces now, or null: the highest reached, if it wasn't announced yet. */
    fun streakDue(streakDays: Int, announced: Int): Int? =
        STREAK_MILESTONES.lastOrNull { it <= streakDays }?.takeIf { it > announced }

    /**
     * The phone-maker steps as a one-time nudge on Home: after session 1, on every phone the first run didn't show
     * them to (not one of the five brands, PhoneMaker.detect06), until it's opened or put off. Not during a session.
     */
    fun makerNudge(sessionsEnded: Int, makerInFirstRun: Boolean, done: Boolean, inSession: Boolean): Boolean =
        sessionsEnded >= NUDGE_AFTER && !makerInFirstRun && !done && !inSession

    /**
     * You asks for a weekly goal once, from session 3 (the goal left first run): only with no goal yet (anyone who set
     * one before 0.6 keeps it and is never asked) and only until it's answered, a goal or Not now.
     */
    fun askGoal(sessionsEnded: Int, hasGoal: Boolean, asked: Boolean): Boolean =
        sessionsEnded >= GOAL_AFTER && !hasGoal && !asked
}

/** The session screen, 0.6: the words. Verbatim in docs/spec/SCREENS.md. */
object SessionCopy06 {
    /** Under the countdown, inside the ring: "until 10:12 am". */
    fun until(endsAt: String): String = "Until $endsAt"

    /** Under the ring: "for study", from the first why pick. */
    fun forWhy(why: String?): String? = why?.takeIf { it.isNotBlank() }?.let { "For $it" }
}

/** 0.6 first run (docs/redesign/0.6-REDESIGN.md, "Exact copy"). Verbatim in docs/spec/SCREENS.md. */
/**
 * 0.6's phone-maker screen: "Keep Lock-In running on your Huawei", one line, the family's numbered steps, Open
 * settings. Steps from each maker's settings as documented (dontkillmyapp.com and the makers' help pages); only Huawei
 * (EMUI 10) has been walked through on a real phone. Verbatim in docs/spec/SCREENS.md.
 */
object PhoneMakerCopy06 {
    fun title(brand: String): String = "Keep Lock-In running on your $brand"
    fun line(brand: String): String = "$brand phones close apps in the background to save battery. That would stop your blocks."
    const val OPEN = "Open settings"
    const val DONE = "Done"
    const val SKIP = "Skip for now"

    /** Huawei and Honor (EMUI / MagicOS): App launch. */
    val HUAWEI = listOf(
        "Open Settings → Battery → App launch.",
        "Find Lock-In and turn off Manage automatically.",
        "In the box that opens, keep Auto-launch, Secondary launch and Run in background on, then tap OK.",
    )
    /** Xiaomi, Redmi and POCO (MIUI / HyperOS). */
    val XIAOMI = listOf(
        "Open Settings → Apps → Manage apps → Lock-In.",
        "Turn on Autostart.",
        "Tap Battery saver and choose No restrictions.",
    )
    /** Oppo, Realme and OnePlus (ColorOS, realme UI, OxygenOS). */
    val OPPO = listOf(
        "Open Settings → Apps → App management → Lock-In.",
        "Tap Battery usage.",
        "Turn on Allow background activity and Allow auto launch.",
    )
    /** Vivo and iQOO (Funtouch OS / OriginOS). */
    val VIVO = listOf(
        "Open Settings → Battery → Background power consumption management.",
        "Find Lock-In and choose Allow.",
        "Then Settings → Apps → Autostart, and turn Lock-In on.",
    )
    /** Samsung (One UI). */
    val SAMSUNG = listOf(
        "Open Settings → Battery → Background usage limits.",
        "Tap Never sleeping apps, then + and add Lock-In.",
    )
}

object Onboarding06Copy {
    const val GET_STARTED = "Get started"
    const val HAVE_ACCOUNT = "I already have an account"

    const val NEXT = "Next"

    /** 3. Apps. The button is PickerCopy.button: "Block 3 apps" (none picked: "Pick at least one app"). */
    const val APPS_TITLE = "What pulls you away?"
    const val APPS_SMALL = "Change it anytime outside a session."

    /** 8. Permissions: "Three switches so Lock-In can lock TikTok, YouTube +1." ([apps] as SessionText.apps gives them). */
    fun permTitle(apps: String?, alarms: Boolean = false): String = "${if (alarms) "Four" else "Three"} switches so Lock-In can lock ${apps ?: "your apps"}."
    const val PERM_USAGE = "Usage access"
    /** Shown on the row, not behind the "i": what it's used for, and that it stays on the phone. */
    const val PERM_USAGE_WHY = "To see which app is open. Never sent anywhere."
    const val PERM_OVERLAY = "Display over other apps"
    const val PERM_OVERLAY_WHY = "To show the block screen."
    const val PERM_NOTIFY = "Notifications"
    const val PERM_NOTIFY_WHY = "Optional. For your timer and reminders."
    /** Billing on: the free week's reminder comes as a notification. */
    const val PERM_NOTIFY_WHY_TRIAL = "Optional. For your timer and your trial reminder."
    /** Only with a schedule picked, on Android 12+ (Alarms.asksExact). */
    const val PERM_ALARMS = "Alarms & reminders (optional)"
    const val PERM_ALARMS_WHY = "So your schedules start by themselves."
    const val PERM_ALLOW = "Allow"
    const val PERM_ALLOWED = "Allowed"
    /** Behind each row's "i": the long explanation, out of the way until asked for. */
    const val PERM_USAGE_MORE = "When no session is running and no limit or pause is set, Lock-In doesn't check. If you ask for your " +
        "real number, it adds up last week once and keeps only the total and your top three apps. Your page adds up this week when you open it and keeps nothing. For the apps you put a limit or pause on, it counts the minutes used and the times opened each day, kept on your phone for 21 days. " +
        "It doesn't keep a list of the other apps you open, and it never sends any of this anywhere."
    const val PERM_OVERLAY_MORE = "Android warns that this lets apps see where you tap. Lock-In only uses it to draw the block screen. " +
        "It doesn't read your taps or your screen. Android opens a list of apps: find Lock-In and turn it on."
    const val PERM_NOTIFY_MORE = "Without them you won't see your timer in the shade or hear if a session breaks."
    const val PERM_ALARMS_MORE = "Without it, Lock-In sends a notification when a schedule is due, and you tap it to start. " +
        "Android opens Lock-In's own page: turn it on there."
    /** After a trip to the overlay list that didn't turn it on: shown on the row, not behind the "i". */
    const val PERM_OVERLAY_NOT_YET = "Not on yet. Look for Lock-In in the list."
    /** What a screen reader says for the "i". */
    fun permMoreA11y(title: String): String = "More about $title"

    /** 11. First session. */
    const val FIRST_TITLE = "Do your first one now."
    /** "25 minutes. Then try opening TikTok." ([app] null: "a blocked app"). */
    fun firstBody(minutes: Int, app: String?): String = "$minutes minutes. Then try opening ${app ?: "a blocked app"}."
    const val FIRST_NOT_NOW = "Not now"
    /** What a session is, said before the first one starts. */
    const val FIRST_RULE = "Need out? Take a break: hold 2 seconds, wait 5 minutes. One a day."

    const val CONNECT_TITLE = "Connect your laptop"
    const val CONNECT_BODY = "Install Lock-In on your laptop and sign in with the same account. Then they lock together when online."
    const val CONNECT_EMAIL = "Email me the link"
    const val CONNECT_SIGN_IN = "Sign in to connect"
    const val CONNECT_SKIP = "Skip for now"
    const val CONNECT_URL = "https://lockinme.com"
    const val CONNECT_MAIL_SUBJECT = "Lock-In for your laptop"
    const val CONNECT_MAIL_LINE_1 = "Install Lock-In on your laptop: https://lockinme.com"
    const val CONNECT_MAIL_LINE_2 = "Sign in with the same account, and your phone and laptop lock together when they're online."
}

/** The question before Onboarding V2 ("Where else does the time go?"), for people who answered it. */
enum class WhereElse {
    LaptopGames, LaptopBrowser, OtherPhone, Nowhere;

    companion object {
        /** From the stored names: a laptop answer was picked. */
        fun laptop(stored: Set<String>?): Boolean = LaptopGames.name in stored.orEmpty() || LaptopBrowser.name in stored.orEmpty()
    }
}

/** The finish screen, 0.6 (docs/redesign/0.6-REDESIGN.md, "Finish"). Verbatim in docs/spec/SCREENS.md. */
object FinishCopy06 {
    const val LOCKED_IN = "Locked in."
    const val PHONE_ONLY = "Phone only"
    const val CONNECT = "Connect your laptop"
    const val DONE = "Done"
    /** After a break: no guilt, L.White droopy. */
    const val NOT_COUNTED = "This one didn't count. That's fine."

    /** "25 minutes for study"; no why: "25 minutes". */
    fun minutesFor(minutes: Long, why: String?): String {
        val m = if (minutes == 1L) "1 minute" else "$minutes minutes"
        return if (why.isNullOrBlank()) m else "$m for $why"
    }

    /** "Locked in on 2 devices"; a single device is plainly "Phone only". */
    fun devices(n: Int): String = if (n <= 1) PHONE_ONLY else "Locked in on $n devices"

    /** "3-day streak ✓ · L.White kept watch." */
    fun streak(days: Int): String = "$days-day streak ✓ · ${ParrotName.NAME} kept watch."

    /** "Stopped early. 12 minutes still count." */
    fun stoppedEarly(minutes: Long): String = if (minutes == 1L) "Stopped early. 1 minute still counts." else "Stopped early. $minutes minutes still count."
}

/** The You page, with device status on: honest minutes and phone only, side by side, same weight. */
object ProgressCopy06 {
    fun honest(minutes: Long): String = "Honest minutes: $minutes"
    const val HONEST_NOTE = "Minutes when every connected device was locked."
    fun phoneOnly(minutes: Long): String = "Phone only: $minutes min"

    /** The weekly-goal question, once (HomeGates06.askGoal). */
    const val GOAL_TITLE = "How many sessions a week?"
    const val GOAL_SMALL = "Pick one if it helps. It's only a target."
    const val GOAL_NOT_NOW = "Not now"
    /** The goal on You opens these, on every device of the account (config/weeklyGoal). */
    const val GOAL_SHEET = "Weekly goal"
    const val GOAL_NONE = "None"
    const val GOAL_SET = "Set a goal ›"
    const val GOAL_CHANGE = "Change goal ›"
    /** Under the sheet's title. */
    const val GOAL_RULE = "A higher goal starts now. A lower one, or None, starts next Monday."
    /** Under this week's sessions while a lower goal waits: "Goal 5 · drops to 3 from Mon". */
    fun goalDrops(now: Int, next: Int?): String = if (next == null) "Goal $now · no goal from Mon" else "Goal $now · drops to $next from Mon"

    /** "5 · Weekdays" */
    fun goalOption(g: WeeklyGoal): String = "${g.sessions} · ${g.label}"
}
