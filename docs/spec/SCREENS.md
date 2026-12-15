# Lock-In screens (Android 0.6)

Every screen, what it is for, its states, and its exact copy, taken from the Android code. Platform-neutral: an
iOS app builds the same screens from this file, DESIGN.md (look), PARROT.md (the bird), RULES.md (behaviour) and
BILLING.md (plans).

**Kept in sync by `SpecSyncTest`** (`apps/android/app/src/test/java/com/lockin/android/spec/SpecSyncTest.kt`): it
fails when a string the screens use is not in this file verbatim. It reads every string constant of the copy
objects (`SessionText`, `PaywallCopy`, `FinishA` …), the sample output of the main templates, and every string
literal passed straight to a `Text`, button, link or label in the screen code. Changing words in Kotlin means
changing them here in the same commit.

Conventions:
- `{name}` is a value filled in at run time; the function that builds the line is named next to it.
- Copy is written exactly as shown, including lower-case starts, the curly-free apostrophe (') and "—" / "·" / "✓".
- Code paths are under `apps/android/app/src/main/java/com/lockin/android/`.
- "Parrot: X" names a moment or row from PARROT.md.

## Navigation

- First run (Onboarding V2, Dec 2026): Welcome → Goal → Apps (→ the whole app list, only when it's needed) → Real
  number → Your number → When → Quiet hours → Laptop → Tried before → One lock → Follow through → First wait → Turn on
  by itself → Your plan → Make it official → Permissions → Create your account (→ Focus with friends, signed in only) → First session → Home.
- Billing on: **How your free week works → Paywall → Trial started** after Permissions.
- A first-run screen shows a progress bar (its place in the order). After a kill, first run resumes at the same step
  with the earlier steps behind it for Back.
- Main has three identical tabs, all there from the start (same shape and text, no icons; the current one is yellow):
  **Plan** · **Lock in** (Home; from the other tabs it goes back there) · **Pack**. System back on Plan or Pack goes to Home. The photo on
  Home opens **You**, and You opens Settings.
- During a session the Session screen covers the tabs; a slim bar over every tab shows the session when it's not on
  screen.
- Every screen has a visible way back or a close. Any screen that can go back shows a Back link on top
  (`LocalBack`, drawn by the shared page scaffolds), except those that draw their own (`OWN_WAY_BACK`): the
  paywall (×), Keep your sessions with Lock-In Pro (Back), the session, Delete account (Keep my account),
  the app pickers (Done). Welcome and Main are roots. System back does the same.
- Code: `ui/AppNav.kt` (`FIRST_RUN_ORDER`, `BILLING_FIRST_RUN_ORDER`).

---

## Billing screens (billing on)

"Billing on" = the build allows it and the server's `/config/paywall/enabled` is a literal `true` (BILLING.md).

Billing on always uses these billing screens (decided 12 Dec 2026, no separate flag): first run is
`BILLING_FIRST_RUN_ORDER` (… Permissions → How your free week works → Paywall → Trial started → Create your account → Focus with friends → First session), a lapsed account
gets the free version (below), and Settings › Subscription is below (`BillingRoutes06Test`). The paywall
itself is under "Paywall (Onboarding V2)".

### Paywall messages (copy `PaywallCopy`, `PaywallMore`, `PurchaseCopy`)
Shown on the offer, at the top of its fixed area (polite live region):
- Prices not loaded: Prices aren't loading right now. Check your connection and try again.
- Signed out: Sign in first, so the plan follows your account.
- Already subscribed: You already have Lock-In on this account.
- Entitlement unreadable: Couldn't check your subscription. Try again.
- Billing off: Buying isn't on in this version.
- Store down: Google Play isn't answering. Try again in a moment.
- Plan missing: That plan isn't available right now.
- Launch failed: Google Play couldn't open the purchase ({code}).
- Pending: Your payment is pending. Lock-In opens as soon as Google Play confirms it.
- Not verified: Couldn't confirm the purchase ({reason}). Try Restore in a moment.
- Restore, nothing found: Nothing to restore on this account.

Links under the button: Restore · Terms (https://lockinme.com/terms) · Privacy (https://lockinme.com/privacy).

### Trial started (`billing/BillingScreens.kt` `TrialStartedScreen`, copy `TrialStartedCopy`)
- Parrot: happy.
- Title: Your 7 free days start now. (trial) / You're in. Thanks for backing Lock-In. (paid)
- Trial with notifications off: Turn on notifications so we can remind you before your free week ends. · button Turn on notifications · link Not now
- Trial with notifications already on: We'll remind you before your free week ends. · button Next
- Paid: button Next

### Keep your sessions with Lock-In Pro (`billing/BillingScreens.kt` `NotebookSafeScreen`, copy `NotebookSafeCopy`)
Purpose: since 12 Dec 2026 only the "can't check" form below is shown: an account known to have no plan gets
the upgrade sheet instead. Nothing is lost; no countdown.
- Link: Back. Title: Keep your sessions with Lock-In Pro ("Back up your sessions" is only the sign-in card). Parrot:
  asleep.
- Line (`NotebookSafeCopy.saved`), one plain line on what's kept (session history is what goes to the account):
  - signed in: Your sessions are kept in your account, next to your laptop's.
  - signed out: Sign in to keep your sessions in your account, next to your laptop's.
- Access unknown (the read failed, or offline with nothing kept for this account): no plans. Under the line:
  Couldn't check your subscription. Try again. · button Try again (reads again). A paying account
  offline is unlocked from what was kept, so it never gets here.

### Trial reminder card on Home (`billing/BillingScreens.kt`, copy `TrialReminder`)
- Shows from the reminder time (`TrialReminder.due`, RULES E7) until the trial ends.
- Text: Your free week ends on {end date}. Then Lock-In {Yearly|Monthly} starts at {price} {a year|a month}. To cancel
  before then: Manage in Google Play. You've locked in {time} so far.
  e.g. "Your free week ends on Monday 14 December 2026. Then Lock-In Yearly starts at S$44.98 a year. To cancel before then: Manage in Google Play. You've locked in 3 h 20 m so far."
  - {end date}: the trial end in the phone's time zone, "EEEE d MMMM yyyy". {price}: Play's price for the plan, as
    Play last listed it (kept when the paywall loads, refreshed when the reminder fires). With no price kept:
    "Lock-In Yearly starts at the price shown in Google Play".
- Links: Keep it · Manage in Google Play (Play's subscription page)
- The same text is the reminder notification, with a "Manage in Google Play" button.

### Settings › Subscription (`billing/BillingScreens.kt` `SubscriptionScreen`, copy `SubscriptionCopy`)
- Title: Subscription
- Rows plan / status / date (`SubscriptionCopy.info`):

| Case | Plan | Status | Date |
|---|---|---|---|
| can't read | — | Couldn't check right now | |
| none | None | Not subscribed | |
| trial | Yearly | Free trial | Trial ends {date} |
| legacy | Early supporter | Active | |
| cancelled, still on | {plan} | Cancelled, still on | Ends {date} |
| grace | {plan} | Payment issue, still on | Fix by {date} |
| on hold | {plan} | On hold: payment failed | |
| active | Yearly / Monthly | Active | Renews {date} |
| lapsed | {plan} | Expired | Ended {date} |

- Button: Manage in Google Play. Secondary: Restore purchases

---

## Main

### Take a break sheet (`main/SessionScreen.kt`)
- Heading: Take a 5-minute break?
- Body (`SessionText.breakSheet`): After 5 minutes your apps open. Today's session won't count. You have 1 break left today.
  With none left: After 5 minutes your apps open. Today's session won't count. You have no breaks left today.
  With more: "… You have {n} breaks left today."
- Rules: Keep going keeps your break for later. Once you take it, it can't be undone.
- Shared session, under the rules: It uses today's break on all your devices.
- Hold button (2 s): Hold to take a break · link Keep going (closes the sheet). Parrot: BailSheet (sad).

### Taking a break (the fuse) (`main/SessionScreen.kt`)
- Heading: Taking a break
- Orange ring with the countdown and under it: Until it ends. Screen reader: Break ends in {n} minutes (e.g. "Break ends in 5 minutes").
- Shared, started here: Your other device is taking a break with you. A break on both can't be undone.
- Shared, started elsewhere: Your other device started this break. It ends on both at the same time.
- Button: Keep going. Under it, live: Your apps open in {m:ss}. (e.g. "Your apps open in 4:20.")
- Whatever you wanted will still be there.
- Parrot: Fuse (droopy).

### You (`main/You.kt`)
Opened from the round photo on Home, the widget's streak and the goal notifications; Back on top, pinned.

- The photo and "You"; the weekly-goal question when it's due; this week's card (Locked in this week with the counted
  session time, "1 h 40 min"; streak; bars Monday–Sunday; goal; Breaks); Phone time this week; the ways on; Limits today; then today's
  sessions, newest first, at most 5 (none today: the last 5 of any day, `RecentSessions`), and See all history ›. Empty: No sessions yet.
- Goal line: {done} of {goal} this week / {done} sessions this week · goal met ✓

| Key | Text |
|---|---|
| `YouCopy.TITLE` | You (also the photo's name for a screen reader) |
| `YouCopy.OPEN` | Open your page (the photo's action label) |
| `YouCopy.LOCKED_IN` | Locked in this week (every device on the account, like the streak, the goal, the recap and the Pack: docs/sync/SYNC_SPEC.md). Only sessions you start: a schedule's add nothing |
| `YouCopy.kept` | Schedules kept: 6 of 8 › (on the week card, only when a schedule ran this week: every schedule together; a tap opens the sheet below) |
| `YouCopy.KEPT_SHEET` | Schedules this week (the sheet: a `Scheduled.lines` line for each) |
| `Scheduled.lines` | Night lock kept: 6 of 7 nights (in You's Schedules this week sheet, in the recap for last week; also Morning lock / Focus time / Me time kept: 4 of 5 days, Your schedule kept: 2 of 3 times). Kept: not ended early with a break. In the list such a session has its schedule's name under it |
| `YouCopy.ON_LAPTOP` | On your laptop (under a session the laptop started) |
| `YouCopy.PHONE_TIME` | Phone time this week |
| `YouCopy.PHONE_TIME_NOTE` | Measured on this phone since Monday. |
| `YouCopy.PHONE_TIME_NONE` | Nothing measured yet. |
| `YouCopy.PHONE_TIME_OFF` | Turn on usage access to see it. It stays on this phone. |
| `YouCopy.PHONE_TIME_ON` | Turn on (opens Permissions) |
| Phone time | Android's daily totals since Monday 00:00, for apps with an icon, without the home screen (`UsageWeek.sinceMonday`). Read when the page opens, not kept, never sent. |
| `YouCopy.RECAP` | Weekly recap (Pro in the free version) |
| `YouCopy.BLOCKED_APPS` | Blocked apps (opens the blocklist) |
| `YouCopy.SUBSCRIPTION` | Subscription (only with billing on) |
| `YouCopy.SETTINGS` | Settings |
| `YouCopy.SEE_ALL` | See all history › (under the short list, whenever there is any session; opens History) |
| `YouCopy.NO_SESSIONS` | No sessions yet. (You and History, with nothing at all) |

### History (`main/HistoryPage.kt`, `HistoryWeeks`)
Every session the phone holds, opened from See all history › on You; Back on top.

- The title, then a week at a time, newest first, only weeks with sessions. Each week: "Mon 7 – Sun 13 · 107 min", its
  locked-in minutes counted as on You (only sessions you start), then its days ("Today", "Yesterday", "Monday 7 December") with
  the same rows as You. A week in another month names it ("Mon 2 – Sun 8 Nov"), a week across two months both
  ("Mon 30 Nov – Sun 6 Dec"), another year adds it.
- Four weeks at first; four more each time the list nears its end.

| Key | Text |
|---|---|
| `YouCopy.HISTORY` | History |

### Pack tab (`main/Pack.kt`, copy `PackCopy`, rules `domain/Pack.kt`, data `cloud/PackSync.kt`)
Free on every plan. The same data as the laptop app's Pack: usernames, friends, requests and presence.
- Signed out: L.White, Sign in to use the Pack, and the sign-in button. Nothing else.
- Friend requests (only when there are some): the username, Accept, Decline. Accepting sends a request back, so both Packs show
  each other within about 2 seconds; a request from someone already a friend is never shown, only cleared.
- Locked in now: friends in a session they started (a schedule's isn't shown), newest first, "18 min so far". Offline it says so and names nobody.
- This week: you and the friends who share, ranked by locked-in minutes only (Monday to Sunday, phone and laptop together),
  your own row yellow; the same minutes share a place. Share my minutes is off until it's turned on; off, there is no board
  and the minutes are taken off the server.
- Invite friends opens the share sheet: "Lock in with me on Lock-In. My username is FOCUS_4821. Search Lock-In on Google
  Play." No link until the listing is public.
- Add by username (`AddFriendScreen`, a page with Back): the field, Add right under it so the keyboard never covers it, what went
  wrong, and Done once someone is added. It needs a confirmed email: without one, the line says so with Resend email under it. Adding tells them; until they add you back, "Waiting for them to add you back".
- Friends: each with Locked in / Not locked in, and Remove, which asks first and takes both people out of each other's Pack.
- What a friend sees: your username, whether you're locked in now (and since when), and, only if you share them, your
  locked-in minutes this week. Never apps, sites, screen time, schedules or sessions (`PackTest`, `database.rules.json`).

| Key | Text |
|---|---|
| `PackCopy.TITLE` | Pack |
| `PackCopy.SIGN_IN_TITLE` | Sign in to use the Pack |
| `PackCopy.SIGN_IN_BODY` | Add friends, see who's locked in, and lock in together. It's free. |
| `PackCopy.SIGN_IN` | Sign in |
| `PackCopy.NOW` | Locked in now |
| `PackCopy.NOW_NONE` | No one right now. |
| `PackCopy.OFFLINE` | You're offline. This updates when you're back. |
| `PackCopy.LOADING` | Loading… |
| `PackCopy.WEEK` | This week |
| `PackCopy.SHARE` | Share my minutes |
| `PackCopy.SHARE_NOTE` | Friends see your username and your locked-in minutes this week. Never your apps or your screen time. |
| `PackCopy.SHARE_OFF` | Turn it on to see friends who share theirs. |
| `PackCopy.SHARE_ALONE` | Friends who share their minutes show up here. |
| `PackCopy.YOU` | You |
| `PackCopy.INVITE` | Invite friends |
| `PackCopy.ADD` | Add by username |
| `PackCopy.FRIENDS` | Friends |
| `PackCopy.FRIENDS_NONE` | No friends yet. Add someone and you'll see when they're locked in. |
| `PackCopy.FRIENDS_NOTE` | People you add see your username and whether you're locked in now. |
| `PackCopy.LOCKED_IN` | Locked in |
| `PackCopy.NOT_LOCKED` | Not locked in |
| `PackCopy.WAITING` | Waiting for them to add you back |
| `PackCopy.REMOVE` | Remove |
| `PackCopy.REMOVE_BODY` | You'll leave each other's Pack. |
| `PackCopy.CANCEL` | Cancel |
| `PackCopy.REQUESTS` | Friend requests |
| `PackCopy.ACCEPT` | Accept |
| `PackCopy.DECLINE` | Decline |
| `PackCopy.USERNAME` | Username |
| `PackCopy.ADD_BUTTON` | Add |
| `PackCopy.ADDING` | Adding… |
| `PackCopy.DONE` | Done |
| `PackCopy.BAD_USERNAME` | Usernames are 1 to 20 letters, numbers or underscores. |
| `PackCopy.NOT_FOUND` | No one has that username. |
| `PackCopy.SELF` | That's your own username. |
| `PackCopy.ALREADY` | Already in your Pack. |
| `PackCopy.UNVERIFIED` | Confirm your email first (check your inbox), then add friends. |
| `PackCopy.FAILED` | That didn't go through. Check your connection and try again. |
| `PackCopy.STEP_TITLE` | Focus with friends |
| `PackCopy.STEP_BODY` | See when a friend is locked in, and lock in together. They see your username and whether you're locked in now. |
| `PackCopy.SKIP` | Skip |
| `PackCopy.SOMEONE` | Someone |
| `PackCopy.added("ANA")` | ANA is added. They'll be asked to add you back. |
| `PackCopy.addedBoth("ANA")` | ANA is in your Pack. |
| `PackCopy.removeTitle("ANA")` | Remove ANA? |

### Plan tab (`main/Plan.kt`, `main/Limits.kt`)
- Today, at the top (`TodayPlan`): this phone's schedules that are on and fall on today, in order, with last night's if it
  ends this morning. Each row: its time, its name (Night lock, Morning lock, … or Your schedule) and Earlier / Now / Next; a
  tap edits it. Free version: Paused — Pro instead. Sessions planned on the laptop are not here: they don't sync.

| Key | Text |
|---|---|
| `TodayCopy.TITLE` | Today |
| `TodayCopy.NONE` | Nothing planned today. |
| `TodayCopy.NEW` | + New schedule |
| `TodayCopy.EARLIER` | Earlier |
| `TodayCopy.NOW` | Now |
| `TodayCopy.NEXT` | Next |
| `TodayCopy.until` | Until 7:00 am |

- Title: Plan. Schedules: A schedule starts a session on its own. · Needs usage access and display over other apps.
- A schedule's row: "Weekdays · 9–10 am" on one line (`ScheduleMath.range`: minutes only when not :00, am/pm once
  when both ends share it; 24-hour "9:00–10:00"). During a session an on switch can't be turned off (it still looks on: blue track, a little paler); tapped, it says
  "You can change this after this session" (`SessionEdits.AFTER_SESSION`) under that row.
- Blocked list: Blocked during sessions · + Add an app · Add an app · Done
- Limits: Daily limit · Apps in this group · Add apps. On a paused app, over the 1/5/10/15 min chips (one setting for every
  paused app): After you tap Open anyway, skip the pause for:
- A change that blocks less waits: new limit starts tomorrow · ends at midnight · Less time starts now. More time, or off, starts tomorrow.
- During a session, anything that would block less is greyed out: Available after this session
- Schedule editor: Days · ends the next day · a session needs at least 5 minutes · Save · Delete this schedule
- Recap: the last complete Monday-to-Sunday week, "Mon 7 – Sun 13" on Monday the 14th; on Sunday it is still the week before. Empty: A quiet week. This week's a fresh page.

### Block screen (overlay over a blocked app) (`GuardOverlay.kt`, copy `SessionText`)
- You're locked in until {time}
- {n} minutes left / Under a minute left
- During a break: Taking a break: this session ends in {m:ss} (e.g. "Taking a break: this session ends in 0:30")
- With a why, first reach: {Why}'s waiting. (first letter a capital)
- Limits (not a session): Breathe in. Breathe out. · Open anyway
- Parrot: Block (talks).

### Notification, bar and widget (`BlockerService.kt`, `ui/AppNav.kt`, `domain/WidgetModel.kt`)
- Limits being watched (no session): Lock-In is watching your limits
- Session notification: title Locked in until {time} (followed: "Locked in from your PC until {time}"), text {n} min left · blocking {n} apps (`SessionText.notificationText`)
- During a break: title Taking a break · {m:ss} left (e.g. "Taking a break · 4:12 left"), text Apps stay blocked until then
- Bar over the tabs (`SessionText.bar`): Locked in · 18:42 left · YouTube +2; during a break: Ending in {m:ss} · tap to keep going (a break on the account: Ending in {m:ss} on all your devices)
- Widget: Locked in (Or Locked in from your PC) / Taking a break

---

## Account and settings

### Sign in / create account (`main/Account.kt`, copy `GoogleCopy`, `AccountText`)
- Every one of these screens (Sign in, Create an account, Forgot password, You're signed in) has a Back link on top (`BackLink`); system back does the same.
- Button: Continue with Google · divider: or with email
- back up your sessions and see them next to your laptop ones. · optional: everything works without one. we'll email a link to confirm the address. (billing off) / Your account holds your subscription and backs up your sessions. We'll email a link to confirm the address. (billing on)
- Forgot password? · New here? Create an account
- Google: No Google account picked. · There's no Google account on this phone. Add one in Settings, or sign in with email. · Google didn't share an email for this account, so it can't be joined to yours. Sign in with email instead.
- Existing password account: {email} already has a Lock-In account. Enter its password once and Google is added to it. (e.g. "sam@example.com already has a Lock-In account. Enter its password once and Google is added to it.") · Add Google to your account · button Add Google · Cancel
- Link failed: Signed in. Google couldn't be added this time; next time, sign in with your password.

### Check email / Forgot password (`main/Account.kt`)
- check your email to verify your account. you'll need that to sign in on your laptop. · Resend email → sent. check your inbox.
- Settings shows "not verified yet" until verified.
- Forgot: we'll email you a link to set a new password. → check your email for a link to set a new password. · Back to sign in · Done

### Change username (`main/Account.kt` `ChangeUsernameScreen`, copy `UsernameCopy`)
- A new Google account gets a neutral username, `focus_` and four digits (e.g. focus_4821), never anything from its
  email (friends see the username). Settings shows Username: {name} with Change username under the email.
- Change username · Friends see this. Letters, numbers and underscore. · field: username · Save (Saving…)
- One update claims the new name, frees the old one and renames the account (rules: `usernames/$name`,
  `config/username`; proof `apps/firebase-rules-tests/username-change.test.cjs`). Taken: that username is taken. pick
  another. An unverified email: confirm your email first (check your inbox), then change your username.

### Delete account (`main/Account.kt`)
- this deletes your Lock-In account everywhere: your laptop sessions, streak, friends and this phone's … (continues with the account details)
- Billing builds, first, before anything is deleted: Deleting your account doesn't cancel your subscription. Cancel it in Google Play first. · Payment records we're required to keep for tax are kept for up to 7 years after your last payment. · link: Open Google Play subscriptions (Play's subscriptions page for Lock-In)
- Delete my account · Keep my account
- Confirm: an account with a password: type your password to confirm · Delete forever · Cancel. An account without
  one (Google): Confirm with Google and delete · Cancel (a fresh Google sign-in; RULES A2).
- After: your account is deleted. · also clear the sessions saved on this phone? · Clear them · Keep them

### Settings (`main/Settings.kt`)
- Back up your sessions · Sign in · Sign out · Delete account · Subscription (billing on only; with billing off there is
  no Pro or Subscription row: the Pro waitlist was removed 12 Dec 2026)
- Licences (`LicencesCopy`): "Lock-In is built with these libraries and fonts. Thank you to everyone who made them."
  Then every library in the release build, grouped by licence (Apache 2.0; Android Software Development Kit License;
  Play Core SDK Terms of Service; Play Integrity API Terms of Service; MIT-0; SIL Open Font License 1.1), then the full
  texts of both font licences (Patrick Hand, Nunito) and Apache 2.0, reflowed for the phone (each paragraph one
  wrapped line, no hard-wrapped indents; the files are unchanged, `LicencesCopy.reflow`). `LicencesTest` fails when build.gradle.kts gains a
  library the list doesn't name.

## 0.6 screens (the release UI)

Release first run, billing off: the order under "Navigation", without the paywall (`FirstRunWalkTest`).

The 0.6 screens from docs/redesign/0.6-REDESIGN.md; the pre-0.6 first run, Home, Session, Finish, Pro and paywall
are gone from the code (Dec 2026). The parrot's name is fixed: `ParrotName.NAME` = L.White, used only on the block screen, the finish screen and the streak line.

### Home (0.6)

The streak line
shows once at 3, 7 and 30 days. The device row shows only with the device status flag on (`DeviceWatch`).

| Key | Text |
|---|---|
| `HomeCopy06.READY` | Ready when you are. (in the middle, only with "Show the parrot" off) |
| L.White | The middle of Home, as big as the width and the room allow (`HomeParrot`, up to 1.5×). Each time the app opens he says one line (`ParrotLines.pick`, PARROT.md "He says one line"); the first that fits: |
| · A friend locked in within the last 30 minutes | ANA just locked in. Join them? (`Pack.justLockedIn`, the newest; "them" because a username doesn't say) |
| · No friends yet | Add a friend to your Pack? (`Pack.ASK`: signed in, no friends and no one asking, at most once a week) |
| · a schedule within 12 hours | Night lock at 11:30. A quick 25 first? (`ScheduleNames`: Night lock / Morning lock / Focus time / Me time / Your schedule. Under 30 minutes away, only "Night lock at 11:30.") |
| · the weekly goal | 2 sessions to your goal! / 1 session to your goal! (goal met or none: skipped) |
| · else, in turn | Ready when you are. / Good to see you. / One short session? / I'll keep watch. |
| Time boxes | 15 · 25 · 50 · + over the button, four equal boxes (`LengthBox`, the picked one yellow); + opens "Custom length", and a length set there shows in that box |
| `HomeCopy06.CUSTOM_A11Y` | Custom length (a screen reader's name for the + box; picked: "40 minutes, Custom length") |
| `HomeCopy06.HOLD_LOCK_IN` | Hold to lock in (the main button: held about 1.5 s, `HOLD_TO_START_MS`, a ring in it fills and the session starts with a haptic tick; let go early and nothing happens; a plain tap never starts it) |
| `HomeCopy06.holdA11y(25)` | Lock in for 25 minutes (TalkBack: the button's long-click action, so double-tap and hold starts it) |
| `HomeCopy06.PICK_APPS` | Pick apps to block first |
| `HomeCopy06.BACK_TO_SESSION` | Back to session |
| Top row | Left, the greeting by the phone's clock (`Greeting.now`): Good morning (5–11) / Good afternoon (12–17) / Good evening (18–23) / Hi (0–4). Right, a round 48 dp photo: the account's own (`ProfilePhoto`), else its first letter, signed out a plain figure. It opens You. |
| `HomeCopy06.streak(3)` | 3 days in a row. L.White noticed. |
| `HomeCopy06.THIS_PHONE` / `PHONE_LOCKED` / `LAPTOP_LOCKED` | This phone / Phone · locked / Laptop · locked |
| `HomeCopy06.NUDGE_TITLE` | Keep Lock-In running |
| `HomeCopy06.NUDGE_BODY` | Some phones close apps in the background. Check that Lock-In isn't restricted. |
| `HomeCopy06.NUDGE_OPEN` | Open phone settings (opens Lock-In's own settings page) |
| `HomeCopy06.NUDGE_LATER` | Not now |
| `HomeCopy06.NUDGE_SMALL` | It stays in Settings. (after the body, same line) |
| Phone-maker nudge, 0.6 | A card on Home under the parrot (in the part that scrolls), once: after session 1, on phones whose own page doesn't open by itself (Samsung, Pixel and the rest; on Samsung it opens Samsung's steps), never during a session; Open or Not now ends it (`HomeGates06.makerNudge`, `PhoneNudge06Test`). Settings → Keep Lock-In running → Phone settings stays. |
| `DeviceLinks` labels | Laptop · not connected / Laptop · online / Laptop · offline |
| `ParrotName.NAME` | L.White |

### Session (0.6)

The ring, L.White asleep on top of it (right after "Lock in" it takes off, flies in and lands there: `RingStart`), the
why under it, the device row with device status on, and the break as one quiet link (the sheet and hold under Main).
No app chips and no "ends at" line. An offline or unconnected laptop is never called locked.

| Key | Text |
|---|---|
| `SessionCopy06.until` | Until 10:12 am |
| `SessionCopy06.forWhy` | For study |
| `SessionText.NEED_A_BREAK` | Need a break? (opens the break sheet under Main) |
| `SessionText.rideOut` | Ends in 3 min, ride it out (in the last 5 minutes, instead of the link) |
| `SessionText.BAIL_REFUSED` | You've used today's break. This one runs to the end. |
| `SessionText.followed(pc)` | Started on your PC. It ends here at the same time. (also: Joined your session from your PC. Ends at {time}. / Your PC stopped locking early. This phone stays locked until {time}.) |
| Back link | ‹ Back to app (when opened from the bar; the session keeps running) |
| Device row, in a session | Phone · locked · Laptop · locked (online) / Laptop · offline / Laptop · not connected |

### First run (Onboarding V2)

One question a screen (`onboarding/OnboardingV2.kt`): Back on top, the progress bar, the question, one pinned button.
Every answer is saved in DataStore as it is tapped and stays on the phone (`OnboardingKeys`, `V2Answers`); a killed app
comes back at the same step. Every number says where it comes from: "Measured on this phone" or "An estimate". The bird
is "the parrot" here, never L.White.

| Step | What it does |
|---|---|
| Goal | Any of `Goal`: Studying · Work · Sleep · People I care about · Exercise · A side project. The first one tapped is the goal said back later ("for studying", "for the people I care about", "for my side project"). |
| Apps | Any of `TimeApp`: TikTok · Instagram · YouTube · Reddit · X · Games · Other. The ones on this phone go on the block list (Games: every installed game). Other, or none of them installed: the whole app list next. |
| Real number | Show my real number: usage access, then last week's time is added up once on the phone (`UsageWeek`, Android's daily totals for apps with an icon, without the home screen). Less than about a week of history: the guess. I'll guess: a slider, 1 to 12 h a day in half hours. |
| Your number | 34 h a week, big, with its label; measured: the three biggest apps. At this pace: about 74 days a year. An estimate. (weekly hours × 52 / 24, rounded) |
| When | One of `WhenLost`: Late at night in bed · First thing in the morning · While studying or working · On the go. |
| Quiet hours | Bedtime and wake time (11:30 pm and 7:00 am until changed). |
| Laptop | Any of `LaptopTime`: YouTube or Netflix · Games · Social sites; or No, just my phone, alone, which takes the laptop out of later lines. |
| Tried before | Any of `TriedBefore`: Digital Wellbeing limits · Deleting apps · Other blocker apps · Just willpower. |
| First wait | `FirstWait`: Gentle 10 seconds · Firm 30 seconds · Strict 60 seconds. It becomes the pause before opening of every app on the block list. The pause works outside sessions only: during one there is no Open anyway. |
| Turn on by itself | `AutoLock`: Night (every day, the quiet hours; already picked), Focus time (weekdays, 2–4 pm), Me time (every day, 7–8 pm), and your own from the schedule editor. They become real schedules once Permissions is done (`OnboardingStore.makePlan`). |
| Your plan | 1. Tonight, 11:30 pm: Night lock starts by itself. 2. When you study: hold to lock in. 3. Every Monday. The first line is the next schedule, whichever it is; none picked, no line. Android 12+ without "Alarms & reminders": the schedule posts a notification to tap, and the line says "We'll send a tap to start your night lock." instead (the switch comes two screens later, under Permissions). Edit opens the block list. |
| Make it official | Held 1.5 s, like the lock; a tick, the parrot's happy hop, and on. |
| Create your account | After Permissions (billing on: after the paywall), skipped when signed in. Continue with Google; Continue with email opens the account form, with Sign in behind it; Later (this phone only) goes on. Signed in on the way: on to Focus with friends. |
| Focus with friends (18b, `PackStepScreen`) | Signed in only, after Create your account, whose place in the progress bar it shares. Title and line `PackCopy.STEP_TITLE`, `STEP_BODY`; Invite friends (the share sheet), Add by username (its page), Skip. |
| First session, then the phone-maker page | After the first session's finish screen, on Huawei (and Honor), Xiaomi (Redmi, Poco), Oppo (Realme, OnePlus) and Vivo (iQOO) only, "Keep Lock-In running on your …" opens once; again only when the last session ended because the phone closed Lock-In (`PhoneMaker.pageDue`, `MakerPageTest`). |

| Key | Text |
|---|---|
| `OnboardingV2Copy.ACCOUNT_TITLE` | Create your account |
| `OnboardingV2Copy.ACCOUNT_WHY` | So your laptop can link and your progress is saved. |
| `OnboardingV2Copy.ACCOUNT_WHY_PHONE` | So your progress is saved. (after "No, just my phone") |
| `OnboardingV2Copy.ACCOUNT_EMAIL` | Continue with email |
| `OnboardingV2Copy.ACCOUNT_LATER` | Later (this phone only) |
| `OnboardingV2Copy.WELCOME_TITLE` | Get your nights back. |
| `OnboardingV2Copy.WELCOME_BODY` | One lock for your phone and laptop. |
| `OnboardingV2Copy.GOAL_TITLE` | What do you want time back for? |
| `OnboardingV2Copy.PICK_ANY` | Pick any. |
| `OnboardingV2Copy.APPS_TITLE` | Which apps take the most time? |
| `OnboardingV2Copy.APPS_SMALL` | We put the ones on this phone on your block list. |
| `OnboardingV2Copy.REAL_TITLE` | Want your real number instead of a guess? |
| `OnboardingV2Copy.REAL_BODY` | Lock-In can count last week's phone time on this phone. |
| `OnboardingV2Copy.REAL_SMALL` | It stays on this phone. Android asks you to turn on usage access first. |
| `OnboardingV2Copy.REAL_SHOW` | Show my real number |
| `OnboardingV2Copy.REAL_GUESS` | I'll guess |
| `OnboardingV2Copy.REAL_NOT_YET` | Usage access isn't on yet. Find Lock-In in the list and turn it on, or guess. |
| `OnboardingV2Copy.REAL_NO_HISTORY` | This phone doesn't have a full week to count yet. A guess is fine. |
| `OnboardingV2Copy.GUESS_TITLE` | How many hours a day are you on your phone? |
| `OnboardingV2Copy.GUESS_A11Y` | Hours a day |
| `OnboardingV2Copy.NUMBER_TITLE` | Your number |
| `OnboardingV2Copy.MEASURED` | Measured on this phone, last 7 days. |
| `OnboardingV2Copy.ESTIMATE` | An estimate from your answer. |
| `OnboardingV2Copy.TOP_APPS` | Where most of it went (three apps; never the home screen, Settings, System UI, the phone's own apps or Lock-In, but YouTube, browsers, games and social apps count even when they came with the phone: `UsageMath.tools`) |
| `OnboardingV2Copy.WHEN_TITLE` | When do you lose the most time? |
| `OnboardingV2Copy.QUIET_TITLE` | When should your phone go quiet? |
| `OnboardingV2Copy.QUIET_BEDTIME` | Bedtime |
| `OnboardingV2Copy.QUIET_WAKE` | Wake up |
| `OnboardingV2Copy.QUIET_TONIGHT` | Your night lock starts tonight. |
| `OnboardingV2Copy.QUIET_TOMORROW` | Your night lock starts tomorrow night. |
| `OnboardingV2Copy.QUIET_SMALL` | Only the apps you picked are blocked. |
| `OnboardingV2Copy.LAPTOP_TITLE` | Do you lose time on your laptop too? |
| `OnboardingV2Copy.TRIED_TITLE` | What have you tried before? |
| `OnboardingV2Copy.ONE_LOCK_TITLE` | One lock, every device. |
| `OnboardingV2Copy.ONE_LOCK_BODY` | Your Android phone, tablet and Windows laptop lock together when they're online. |
| `OnboardingV2Copy.ONE_LOCK_BODY_PHONE` | Your Android phone and tablet lock together when they're online. |
| `OnboardingV2Copy.ONE_LOCK_PARROT` | Plus a parrot buddy that keeps watch. |
| `OnboardingV2Copy.FOLLOW_TITLE` | Built so you follow through. |
| `OnboardingV2Copy.FOLLOW_PAUSE` | A pause first |
| `OnboardingV2Copy.FOLLOW_PAUSE_BODY` | Outside sessions: a short wait. In a session: a break is the only way out. |
| Tried before, on that card | Its first line answers the "tried before" question (`TriedBefore.line`; several picked: the first in this order; not answered: no line). |
| `OnboardingV2Copy.TRIED_WELLBEING` | Limits are easy to tap past. |
| `OnboardingV2Copy.TRIED_DELETING` | Deleting apps lasts until you reinstall them. |
| `OnboardingV2Copy.TRIED_BLOCKERS` | Some blockers can be switched off in a tap. |
| `OnboardingV2Copy.TRIED_WILLPOWER` | Willpower runs out. A pause doesn't. |
| `OnboardingV2Copy.FOLLOW_PROGRESS` | Progress you can see |
| `OnboardingV2Copy.FOLLOW_PROGRESS_BODY` | Saved to your profile when you sign in. |
| `OnboardingV2Copy.WAIT_TITLE` | Outside a session, how long should you wait before a blocked app opens? |
| `OnboardingV2Copy.WAIT_SMALL` | During a session it stays blocked. |
| `OnboardingV2Copy.AUTO_TITLE` | When should Lock-In turn on by itself? |
| `OnboardingV2Copy.AUTO_SMALL` | Pick any. Change them anytime in Schedules. |
| `OnboardingV2Copy.AUTO_NIGHT` | Night |
| `OnboardingV2Copy.AUTO_MORNING` | Morning |
| `OnboardingV2Copy.AUTO_FOCUS` | Focus time |
| Already ticked | Night, always (the quiet-hours question set it up), and what fits "When do you lose the most time?": in the morning, Morning, every day 6:30–8 am (shown only for that answer; from the wake-up time when the night lock is still on at 6:30); studying or working, Focus time; late at night or on the go, nothing more (`WhenLost.extra`). |
| `OnboardingV2Copy.AUTO_ME` | Me time |
| `OnboardingV2Copy.AUTO_YOURS` | Your own |
| `OnboardingV2Copy.AUTO_ADD` | + Add your own |
| `OnboardingV2Copy.PLAN_TITLE` | Your plan is ready |
| `OnboardingV2Copy.PLAN_NEXT` | Here's what happens next. |
| `OnboardingV2Copy.PLAN_WEEK` | Every Monday |
| `OnboardingV2Copy.PLAN_WEEK_BODY` | See your week. |
| `OnboardingV2Copy.PLAN_HOLD_BODY` | Hold to lock in. The parrot keeps watch. |
| `OnboardingV2Copy.PLAN_BY_ITSELF` | starts by itself. |
| `OnboardingV2Copy.PLAN_TAP_TO_START` | We'll send a tap to start your night lock. (or morning lock, focus time, me time, schedule) |
| `OnboardingV2Copy.PLAN_EDIT` | Edit |
| `OnboardingV2Copy.OFFICIAL_TITLE` | Make it official |
| `OnboardingV2Copy.OFFICIAL_HOLD` | Hold to commit |
| `OnboardingV2Copy.OFFICIAL_A11Y` | Commit to your plan |
| `OnboardingV2Copy.hours` | 21 h a week |
| `OnboardingV2Copy.aDay` | 2.5 h a day |
| `OnboardingV2Copy.daysAYear` | At this pace: about 46 days a year. An estimate. |
| `OnboardingV2Copy.official` | I'm taking back my time for studying. |
| `OnboardingV2Copy.blocking` | Blocking TikTok, YouTube +1 |
| `Onboarding06Copy.GET_STARTED` | Get started |
| `Onboarding06Copy.HAVE_ACCOUNT` | I already have an account |
| `Onboarding06Copy.NEXT` | Next |
| `Onboarding06Copy.APPS_TITLE` | What pulls you away? (the whole app list) |
| `Onboarding06Copy.APPS_SMALL` | Change it anytime outside a session. |
| The whole app list | A search field (its hint: search), common picks first; the button is `PickerCopy.button`: Block 3 apps (none: Pick at least one app). |
| `Onboarding06Copy.permTitle` | Three switches so Lock-In can lock TikTok, YouTube +1. (`{apps}`: the first two names, "+N"; no apps: Three switches so Lock-In can lock your apps.) |
| `Onboarding06Copy.PERM_USAGE` | Usage access |
| `Onboarding06Copy.PERM_USAGE_WHY` | To see which app is open. Never sent anywhere. |
| `Onboarding06Copy.PERM_OVERLAY` | Display over other apps |
| `Onboarding06Copy.PERM_OVERLAY_WHY` | To show the block screen. |
| `Onboarding06Copy.PERM_NOTIFY` | Notifications |
| `Onboarding06Copy.PERM_NOTIFY_WHY` | Optional. For your timer and reminders. |
| `Onboarding06Copy.PERM_NOTIFY_WHY_TRIAL` | Optional. For your timer and your trial reminder. (billing on) |
| `Onboarding06Copy.PERM_ALARMS` | Alarms & reminders (optional) (a schedule picked, Android 12+; then the title says Four switches) |
| `Onboarding06Copy.PERM_ALARMS_WHY` | So your schedules start by themselves. |
| `Onboarding06Copy.PERM_ALARMS_MORE` | Without it, Lock-In sends a notification when a schedule is due, and you tap it to start. Android opens Lock-In's own page: turn it on there. (behind the "i") |
| `Onboarding06Copy.PERM_ALLOW` | Allow |
| `Onboarding06Copy.PERM_ALLOWED` | Allowed |
| `Onboarding06Copy.PERM_USAGE_MORE` | When no session is running and no limit or pause is set, Lock-In doesn't check. If you ask for your real number, it adds up last week once and keeps only the total and your top three apps. Your page adds up this week when you open it and keeps nothing. For the apps you put a limit or pause on, it counts the minutes used and the times opened each day, kept on your phone for 21 days. It doesn't keep a list of the other apps you open, and it never sends any of this anywhere. (behind the "i") |
| `Onboarding06Copy.PERM_OVERLAY_MORE` | Android warns that this lets apps see where you tap. Lock-In only uses it to draw the block screen. It doesn't read your taps or your screen. Android opens a list of apps: find Lock-In and turn it on. (behind the "i") |
| `Onboarding06Copy.PERM_NOTIFY_MORE` | Without them you won't see your timer in the shade or hear if a session breaks. (behind the "i") |
| `Onboarding06Copy.PERM_OVERLAY_NOT_YET` | Not on yet. Look for Lock-In in the list. (on the row, after a trip to the list that didn't turn it on) |
| `Onboarding06Copy.permMoreA11y` | More about Usage access (screen reader, the "i") |
| Permissions, 0.6 | About 30 words. Each row: name, one line why, an "i" (48 dp; shows or hides the long explanation), Allow / Allowed (its line goes once allowed; at large text the button sits under the words). Next once usage access and the overlay are on (`Permissions06UiTest`). |
| `Onboarding06Copy.FIRST_TITLE` | Do your first one now. |
| `Onboarding06Copy.firstBody` | 25 minutes. Then try opening TikTok. (no apps: a blocked app) |
| `Onboarding06Copy.FIRST_RULE` | Need out? Take a break: hold 2 seconds, wait 5 minutes. One a day. |
| `Onboarding06Copy.FIRST_NOT_NOW` | Not now |
| First session, 0.6 | Headline, one line, the way out in small print, the parrot idle; no card (the length, end time, apps and goal lines are gone). The button is Home's own Hold to lock in (held about 1.5 s, the ring fills; TalkBack: double-tap and hold): it starts 25 minutes (Home's length); refused without the switches: back to Permissions. |
| `Onboarding06Copy.CONNECT_TITLE` | Connect your laptop |
| `Onboarding06Copy.CONNECT_BODY` | Install Lock-In on your laptop and sign in with the same account. Then they lock together when online. |
| `Onboarding06Copy.CONNECT_EMAIL` | Email me the link (opens the email app, to the signed-in address) |
| `Onboarding06Copy.CONNECT_SIGN_IN` | Sign in to connect (signed out) |
| `Onboarding06Copy.CONNECT_SKIP` | Skip for now |
| `Onboarding06Copy.CONNECT_URL` | https://lockinme.com |
| `Onboarding06Copy.CONNECT_MAIL_SUBJECT` | Lock-In for your laptop |
| `Onboarding06Copy.CONNECT_MAIL_LINE_1` | Install Lock-In on your laptop: https://lockinme.com |
| `Onboarding06Copy.CONNECT_MAIL_LINE_2` | Sign in with the same account, and your phone and laptop lock together when they're online. |
| Connect, live line (device status on) | Laptop · not connected / Laptop · online / Laptop · offline; online: the button is Next |

Not in the first run any more; from Home (the laptop pill) and the finish screen: Connect your laptop.

Phone maker, 0.6 (`onboarding/Setup.kt`, `PhoneMakerCopy06`): only for Huawei/Honor, Xiaomi/Redmi/POCO, Oppo/Realme/
OnePlus, Vivo/iQOO and Samsung (`PhoneMaker.detect06`); Pixel and any other brand skip it. The brand is the phone's
own, in proper case (`PhoneMaker.brandName`: "Oppo", not "OPPO"). Back on top; Done and Skip for now below. Open
settings opens the maker's own screen where one opens (Huawei: App launch, else Battery; Xiaomi: Autostart; Samsung:
Battery; Vivo: Battery), else Lock-In's settings page (Oppo's steps start there). Only the Huawei steps have been
walked through on a phone (EMUI 10).

| Key | Text |
|---|---|
| `PhoneMakerCopy06.title` | Keep Lock-In running on your Huawei |
| `PhoneMakerCopy06.line` | Huawei phones close apps in the background to save battery. That would stop your blocks. |
| `PhoneMakerCopy06.OPEN` | Open settings |
| `PhoneMakerCopy06.DONE` | Done |
| `PhoneMakerCopy06.SKIP` | Skip for now |
| `PhoneMakerCopy06.HUAWEI[]` | 1. Open Settings → Battery → App launch. 2. Find Lock-In and turn off Manage automatically. 3. In the box that opens, keep Auto-launch, Secondary launch and Run in background on, then tap OK. |
| `PhoneMakerCopy06.XIAOMI[]` | 1. Open Settings → Apps → Manage apps → Lock-In. 2. Turn on Autostart. 3. Tap Battery saver and choose No restrictions. |
| `PhoneMakerCopy06.OPPO[]` | 1. Open Settings → Apps → App management → Lock-In. 2. Tap Battery usage. 3. Turn on Allow background activity and Allow auto launch. |
| `PhoneMakerCopy06.VIVO[]` | 1. Open Settings → Battery → Background power consumption management. 2. Find Lock-In and choose Allow. 3. Then Settings → Apps → Autostart, and turn Lock-In on. |
| `PhoneMakerCopy06.SAMSUNG[]` | 1. Open Settings → Battery → Background usage limits. 2. Tap Never sleeping apps, then + and add Lock-In. |

Home's laptop pill opens Connect your laptop; there, Next and Skip go back. Under the status row, a small picture with
no words: a phone and a laptop in the blue-paper sticker style, a dashed link between them, L.White standing on the
laptop's lid (bird hidden with the parrot off).

### Paywall (Onboarding V2, screens 16 and 17)

`billing/OfferScreens.kt`. Billing on only, at the end of first run and from a Pro feature; never from Hold to lock in.
**How your free week works** comes first, only when Play lists a free week this account hasn't used; its dates are the
app's own (`TrialReminder.due`, Play charges at the start + 7 days). A week with too many public holidays for 3 working
days leaves the number out. Only one plan has a free week: it names that plan.

**The offer**: × top-left (and system back) goes on without a plan. Half of the user's week on the phone (measured or
guessed), rounded, always called an estimate; no number known, no line. Monthly first, Yearly already picked. "1 week
free" shows on a plan only if the offer that would be bought has Play's 7-day free phase; "Save 53%" is worked out from
Play's two prices (yearly next to 12 × monthly, rounded down). No prices from Play: none shown, and the button is off.
Errors sit in the fixed area above the button.

| Key | Text |
|---|---|
| `OfferCopy.HOW_TITLE` | How your free week works |
| `OfferCopy.TODAY` | Today |
| `OfferCopy.HOW_TODAY` | Everything unlocks, free. |
| `OfferCopy.HOW_REMIND` | We remind you, at least 3 working days before any charge. |
| `OfferCopy.HOW_REMIND_SHORT` | We remind you before any charge. |
| `OfferCopy.HOW_STARTS` | Your plan starts: monthly or yearly, you pick next. |
| `OfferCopy.CANCEL` | Cancel anytime in Google Play. |
| `OfferCopy.NEXT` | Next |
| `OfferCopy.TITLE` | Get your nights back |
| `OfferCopy.ESTIMATE` | An estimate. |
| `OfferCopy.EVERYTHING` | Full lock on every device when they're online, from today. |
| `OfferCopy.PARROT` | Plus your parrot buddy. (after it, only where both plans and the button still fit on screen) |
| Large text | Both plan cards and the button are on screen together, without scrolling, on a 360 dp phone at text 1.3 (`Page(fits)`): the parrot and its line go first, then the words above the plans get smaller and each price moves up beside its plan's name. |
| `OfferCopy.MONTHLY` | Monthly |
| `OfferCopy.YEARLY` | Yearly |
| `OfferCopy.WEEK_FREE` | 1 week free |
| `OfferCopy.START_FREE_WEEK` | Start my free week |
| `OfferCopy.SUBSCRIBE` | Subscribe |
| `OfferCopy.RENEWS` | Renews automatically. Cancel anytime in Google Play. |
| `OfferCopy.CLOSE` | Close |
| `OfferCopy.howStarts` | Your yearly plan starts. (only one plan has a free week) |
| `OfferCopy.back` | About 11 h a week back for studying (no goal: About 11 h a week back) |
| `OfferCopy.detail` | S$7.98/month · 1 week free; S$44.98/year · 1 week free · Save 53% |
| `OfferCopy.charge` | Free until Fri 18 Dec, then S$44.98/year. (no free week: Today: S$44.98, then every year.) |

### The free version (Onboarding V2, item 3)

Billing on and no plan (the offer's ×, or a trial or plan that ended): 1 session a day up to 25 min, up to 3 blocked
apps, no schedules, no laptop sync, no weekly progress (`domain/FreeMode.kt`, RULES F1-F7). Nothing is deleted.

- **Upgrade sheet** (`billing/UpgradeSheet.kt`): opens only when a Pro feature is tapped. Title and line per feature,
  button See plans (the offer), link Not now. It never shows for the day's free session.
- Focus: lengths over 25 min open the sheet; a second hold on the same day opens it. Top line: the streak only.
- Plan: every schedule and daily limit stays on the page marked paused; schedule switches show off. A pause before
  opening still works, and any limit or pause can be turned off.
- Blocked apps: a longer list is kept; the first 3 in the list's order are blocked and the note names them.
- You: streak, breaks and sessions stay; one Pro row stands in for the bars, the total and the goal.
- Widget: today and the streak, at any size. No Monday recap notification.
- First session after the ×: two plain lines on what's free.

| Key | Text |
|---|---|
| `FreeCopy.PAUSED` | Paused — Pro |
| `FreeCopy.PRO` | Pro |
| `FreeCopy.FREE_LINE` | Free: 1 session a day, up to 25 min and 3 apps. |
| `FreeCopy.SCHEDULES_LINE` | Your schedules are kept, paused until you have Pro. |
| `FreeCopy.WEEK_ROW` | Your week, day by day |
| `FreeCopy.SEE_PLANS` | See plans |
| `FreeCopy.NOT_NOW` | Not now |
| `FreeCopy.SESSION_TITLE` | That's today's free session |
| `FreeCopy.SESSION_BODY` | Your next one is tomorrow. With Pro you can start as many as you like. |
| `FreeCopy.LENGTH_TITLE` | Longer sessions are Pro |
| `FreeCopy.LENGTH_BODY` | Free sessions run up to 25 min. |
| `FreeCopy.APPS_TITLE` | More apps are Pro |
| `FreeCopy.APPS_BODY` | Free sessions block up to 3 apps. Take one off the list to swap it. |
| `FreeCopy.SCHEDULES_TITLE` | Schedules are Pro |
| `FreeCopy.SCHEDULES_BODY` | With Pro, Lock-In turns on by itself at the times you set. Any you made are kept. |
| `FreeCopy.LIMITS_TITLE` | Daily limits are Pro |
| `FreeCopy.LIMITS_BODY` | Any you set are kept, and work again with Pro. |
| `FreeCopy.LAPTOP_TITLE` | Laptop sync is Pro |
| `FreeCopy.LAPTOP_BODY` | With Pro, your phone and laptop lock together when they're online. |
| `FreeCopy.WEEK_TITLE` | Weekly progress is Pro |
| `FreeCopy.WEEK_BODY` | See your minutes day by day and set a weekly goal. Your sessions are kept. |
| `FreeCopy.appsNote` | Free sessions block TikTok, YouTube, Instagram. The other 2: paused — Pro. |

### Finish (0.6)

Completed: L.White wakes, hops and flies back (`Finish`); the minutes count up. The devices line shows only with
device status on: the phone plus every other device with locked minutes in `sessionDevices/{sessionId}`; signed out,
never shared, offline or no answer: "Phone only", never more than the data shows. After a break: one calm line,
L.White droopy (`AfterBreak`). No stickers, no days-back bar.

| Key | Text |
|---|---|
| `FinishCopy06.LOCKED_IN` | Locked in. |
| `FinishCopy06.minutesFor` | 25 minutes for study (no why: 25 minutes) |
| `FinishCopy06.devices` | Locked in on 2 devices |
| `FinishCopy06.PHONE_ONLY` | Phone only |
| `FinishCopy06.CONNECT` | Connect your laptop (quiet link under Phone only; opens Connect your laptop) |
| `FinishCopy06.streak` | 3-day streak ✓ · L.White kept watch. (from 2 days in a row) |
| `FinishA.SAME_TIME` | Same time tomorrow? (when a schedule can repeat it) |
| `FinishCopy06.DONE` | Done (a quiet link under Same time tomorrow?, else the button) |
| `FinishCopy06.NOT_COUNTED` | This one didn't count. That's fine. |
| `FinishCopy06.stoppedEarly` | Stopped early. 12 minutes still count. |

### You: honest minutes (device status on) and the weekly goal

A card above the week: honest minutes and phone only this week, the same weight, no colour coding.

| Key | Text |
|---|---|
| `ProgressCopy06.honest` | Honest minutes: 75 |
| `ProgressCopy06.HONEST_NOTE` | Minutes when every connected device was locked. |
| `ProgressCopy06.phoneOnly` | Phone only: 25 min |
| `ProgressCopy06.GOAL_TITLE` | How many sessions a week? |
| `ProgressCopy06.GOAL_SMALL` | Pick one if it helps. It's only a target. |
| `ProgressCopy06.goalOption` | 3 · Easy start / 5 · Weekdays / 7 · Every day |
| `ProgressCopy06.GOAL_NOT_NOW` | Not now |
| `ProgressCopy06.GOAL_SET` / `GOAL_CHANGE` | Set a goal › / Change goal › (under this week's sessions on You; the whole block is the tap target; not in the free version) |
| `ProgressCopy06.GOAL_SHEET` | Weekly goal (the sheet it opens: None, then the three options, the current one highlighted; a tap picks and closes) |
| `ProgressCopy06.GOAL_NONE` | None |
| `ProgressCopy06.GOAL_RULE` | A higher goal starts now. A lower one, or None, starts next Monday. (under the sheet's title) |
| `ProgressCopy06.goalDrops` | Goal 5 · drops to 3 from Mon / Goal 5 · no goal from Mon (in place of Change goal › while a lower goal waits; the block still opens the sheet; picking the goal now again takes the change back) |
| Weekly goal, changing it | Higher, or one where there was none, counts at once. Lower, or None, waits for next Monday (`GoalChange`): the goal now stays for this week everywhere (You, Home, the widget, the finish screen), then the new one takes over on that Monday, on every device (`config/weeklyGoalNext`, docs/sync/SYNC_SPEC.md 7). |
| Weekly-goal question, 0.6 | On You, at the top, once: from session 3, only with no goal set (a goal from before 0.6 is kept and never asked about), until answered (a goal or Not now; `HomeGates06.askGoal`, `GoalQuestion06Test`). |

## Sentence case (Dec 2026 review)

Every user-facing string now starts each sentence with a capital. Left lower case on purpose: fragments that sit
mid-line after a "·" or inside a sentence ("goal met ✓", "ends at midnight", "new limit starts tomorrow", "no limit",
"pause 30 s", "your PC", "your other phone", "a blocked app", "your blocked apps", "usage access", "display over other
apps", "at 9:40 for 25 min"), and stored keys (why answers).
Every string changed:

| File | Was | Now |
|---|---|---|
| Account.kt | back up your sessions and see them next to your laptop ones. | Back up your sessions and see them next to your laptop ones. |
| Account.kt | backup. you'll be asked whether to keep the sessions saved on this phone. this can't be undone. | backup. You'll be asked whether to keep the sessions saved on this phone. This can't be undone. |
| Account.kt | check your email for a link to set a new password. | Check your email for a link to set a new password. |
| Account.kt | email (field label: sign in, create account, forgot password) | Email |
| Account.kt | password (field label: sign in) | Password |
| Account.kt | password (at least 6 characters) | Password (at least 6 characters) |
| Account.kt | this deletes your Lock-In account everywhere: your laptop sessions, streak, friends and this phone's  | This deletes your Lock-In account everywhere: your laptop sessions, streak, friends and this phone's  |
| Account.kt | type your password to confirm | Type your password to confirm |
| Account.kt | username (friends see this) | Username (friends see this) |
| Account.kt | we'll email you a link to set a new password. | We'll email you a link to set a new password. |
| AccountText.kt | also clear the sessions saved on this phone? | Also clear the sessions saved on this phone? |
| AccountText.kt | check your email to verify your account. you'll need that to sign in on your laptop. | Check your email to verify your account. You'll need that to sign in on your laptop. |
| AccountText.kt | not verified yet | Not verified yet |
| AccountText.kt | optional: everything works without one. we'll email a link to confirm the address. | Optional: everything works without one. We'll email a link to confirm the address. |
| AccountText.kt | sent. check your inbox. | Sent. Check your inbox. |
| AccountText.kt | your account holds your subscription and backs up your sessions. we'll email a link to confirm the address. | Your account holds your subscription and backs up your sessions. We'll email a link to confirm the address. |
| AccountText.kt | your account is deleted. | Your account is deleted. |
| AppNav.kt | usage checks: no session yet | Usage checks: no session yet |
| Cloud.kt | can't reach the internet. try again when you're online. | Can't reach the internet. Try again when you're online. |
| Cloud.kt | confirm your email first (check your inbox), then change your username. | Confirm your email first (check your inbox), then change your username. |
| Cloud.kt | couldn't finish setting up the account. nothing was kept. try again. | Couldn't finish setting up the account. Nothing was kept. Try again. |
| Cloud.kt | something went wrong. try again. | Something went wrong. Try again. |
| Cloud.kt | that email and password don't match. | That email and password don't match. |
| Cloud.kt | that email doesn't look right. | That email doesn't look right. |
| Cloud.kt | that username is taken. pick another. | That username is taken. Pick another. |
| Cloud.kt | there's already an account with that email. sign in instead. | There's already an account with that email. Sign in instead. |
| Cloud.kt | there's no account with that email. | There's no account with that email. |
| Cloud.kt | too many tries. wait a minute and try again. | Too many tries. Wait a minute and try again. |
| Cloud.kt | use at least 6 characters for the password. | Use at least 6 characters for the password. |
| Components.kt | step $step of $total | Step $step of $total |
| FinishA.kt | every day | Every day |
| FinishA.kt | sign in | Sign in |
| FirstRun.kt | not blocked | Not blocked |
| GoogleLink.kt | or with email | Or with email |
| Guard.kt | a permission lock-in needs was turned off | A permission Lock-In needs was turned off |
| Guard.kt | back to the thing you picked. | Back to the thing you picked. |
| Guard.kt | breathe out. then back to it. | Breathe out. Then back to it. |
| Guard.kt | i'll keep watch. you keep going. | I'll keep watch. You keep going. |
| Guard.kt | it'll still be there later. | It'll still be there later. |
| Guard.kt | limit broken · ${b.reason} | Limit broken · ${b.reason} |
| Guard.kt | lock-in was force-stopped | Lock-In was force-stopped |
| Guard.kt | lock-in was stopped | Lock-In was stopped |
| Guard.kt | lock-in's data was cleared | Lock-In's data was cleared |
| Guard.kt | not now. later is fine. | Not now. Later is fine. |
| Guard.kt | past you blocked this for a reason. | Past you blocked this for a reason. |
| Guard.kt | reaching for it is a habit, not a failure. | Reaching for it is a habit, not a failure. |
| Guard.kt | squawk. back to work. | Squawk. Back to work. |
| Guard.kt | stay here with me a sec. | Stay here with me a sec. |
| Guard.kt | the urge usually fades in a minute or two. | The urge usually fades in a minute or two. |
| Guard.kt | these sites still open in $b. add $b too if that's your loophole. | These sites still open in $b. Add $b too if that's your loophole. |
| Guard.kt | you opened this on autopilot. that's normal. | You opened this on autopilot. That's normal. |
| Guard.kt | you're doing the hard part right now. | You're doing the hard part right now. |
| Guard.kt | you've used your $minutes min of $name today. back tomorrow. | You've used your $minutes min of $name today. Back tomorrow. |
| You.kt | pauses won: ${limits.pausesWon} | Pauses won: ${limits.pausesWon} |
| Home.kt | custom length | Custom length |
| Home.kt | edit blocked apps | Edit blocked apps |
| Home.kt | open settings | Open settings |
| Home.kt | open the session | Open the session |
| Home06.kt | change the length | Change the length |
| Home06.kt | custom length | Custom length |
| Home06.kt | open settings | Open settings |
| Limits.kt | a quiet week. this week's a fresh page. | A quiet week. This week's a fresh page. |
| Limits.kt | a session needs at least 5 minutes | A session needs at least 5 minutes |
| Limits.kt | ends the next day | Ends the next day |
| Limits.kt | limits broken: ${r.limitsBroken} | Limits broken: ${r.limitsBroken} |
| Limits.kt | limits kept: ${r.limitsKept} | Limits kept: ${r.limitsKept} |
| Limits.kt | pauses won: ${r.pausesWon} | Pauses won: ${r.pausesWon} |
| Onboarding.kt | easy start | Easy start |
| Onboarding.kt | every day | Every day |
| Onboarding.kt | more than 4 hours | More than 4 hours |
| Onboarding.kt | under 1 hour | Under 1 hour |
| Paywall.kt | every day | Every day |
| Paywall.kt | for | For |
| PhoneMaker.kt | battery saver \"No restrictions\" | Battery saver \"No restrictions\" |
| PhoneMaker.kt | keep your phone from stopping Lock-In | Keep your phone from stopping Lock-In |
| PhoneMaker.kt | lock Lock-In in Recents | Lock Lock-In in Recents |
| PhoneMaker.kt | tap app launch, find lock-in, set it to 'manage manually' and turn on all three switches, so huawei doesn't close it mid-session. | Tap App launch, find Lock-In, set it to 'Manage manually' and turn on all three switches, so Huawei doesn't close it mid-session. |
| Plan.kt | edit blocked apps | Edit blocked apps |
| Plan.kt | edit schedule | Edit schedule |
| Plan.kt | ends the next day | Ends the next day |
| Plan.kt | schedule on | Schedule on |
| Plan.kt | why it's locked | Why it's locked |
| Progress.kt | no streak yet | No streak yet |
| QuickStart.kt | until ${QuickStart.endsAt(this@QuickTile, deadline)} | Until ${QuickStart.endsAt(this@QuickTile, deadline)} |
| Redesign06Copy.kt | for $it | For $it |
| Redesign06Copy.kt | minutes when every connected device was locked. | Minutes when every connected device was locked. |
| Redesign06Copy.kt | until $endsAt | Until $endsAt |
| Schedules.kt | every day | Every day |
| SessionLog.kt | $m minutes. done. | $m minutes. Done. |
| SessionLog.kt | 1 minute. done. | 1 minute. Done. |
| SessionLog.kt | a permission was turned off | A permission was turned off |
| SessionLog.kt | ended early | Ended early |
| SessionLog.kt | monday 9 november | Monday 9 November |
| SessionLog.kt | not counted | Not counted |
| SessionLog.kt | restarted with the clock set by hand | Restarted with the clock set by hand |
| SessionLog.kt | the session stopped early | The session stopped early |
| SessionLog.kt | today | Today |
| SessionLog.kt | took a break | Took a break |
| SessionLog.kt | yesterday | Yesterday |
| SessionLog.kt | your phone restarted and Lock-In couldn't start again | Your phone restarted and Lock-In couldn't start again |
| SessionLog.kt | your phone restarted and was off past the end | Your phone restarted and was off past the end |
| SessionLog.kt | your phone stopped Lock-In | Your phone stopped Lock-In |
| SessionLog.kt | your phone's battery settings stopped Lock-In | Your phone's battery settings stopped Lock-In |
| SessionScreen.kt | ends at $endsAt | Ends at $endsAt |
| SessionScreen.kt | take a break | Take a break |
| SessionScreen.kt | until it ends | Until it ends |
| SessionText.kt | blocking $count apps | Blocking $count apps |
| SessionText.kt | blocking 1 app | Blocking 1 app |
| SessionText.kt | break ends in $m minutes | Break ends in $m minutes |
| SessionText.kt | break ends in 1 minute | Break ends in 1 minute |
| SessionText.kt | need a break? | Need a break? |
| Setup.kt | blocking: ${SessionText.apps(apps)} | Blocking: ${SessionText.apps(apps)} |
| Setup.kt | not on yet. look for Lock-In in the list. | Not on yet. Look for Lock-In in the list. |
| Setup.kt | start $minutes minutes. then try opening $first, just to see what happens. | Start $minutes minutes. Then try opening $first, just to see what happens. |
| Unblockable.kt | phone, messages and settings can't be blocked. emergency calls and your way out always stay open. | Phone, messages and settings can't be blocked. Emergency calls and your way out always stay open. |
| WhyAnswer.kt | for: $it | For: $it |
| WhyAnswer.kt | something else, in a few words | Something else, in a few words |
| WhyAnswer.kt | that's my why | That's my why |
| WidgetModel.kt | until $endsAtClock | Until $endsAtClock |
| widget_session.xml | until 3:40 pm | Until 3:40 pm |
| FirstRun.kt (why chips) | study · build my thing · sleep · train · people I love · something else | Chips shown with a capital first letter (the saved answers are unchanged) |
| widget_session.xml | until 3:40 pm (layout preview) | Until 3:40 pm |
| Guard.kt (PauseRules.opensLine) | you've opened {app, lower-cased} 4 times today | You've opened Instagram 4 times today (the app's own name) |
| WhyAnswer.kt (WhyCopy.blockLine) | study's waiting. | Study's waiting. |
