# Play Console "App content" answers: Lock-In for Android 0.3.0 (versionCode 3, com.lockin.android)

Written against branch `release-0.3.0-play` (0.3.0 at ffaf2cb, plus the package rename, the google-services.json
for com.lockin.android, and the exit-records lint fix). That build has **no** shared sessions, no FCM, no push token,
no WorkManager. If a later build adds sync, the Data safety and privacy answers below must be updated first.

**Section 6 (Data safety) is rewritten for 0.6.0 (8).** The rest still describes 0.3.0 and needs a review before
the 0.6 closed test (the content rating's "interact with other users" answer changes with The Pack).

What this build sends off the phone, all of it (checked in `cloud/Cloud.kt` and `cloud/CloudRules.kt`):

| When | Path | What |
|---|---|---|
| Create account (optional) | Firebase Auth | email, password (password kept by Firebase only) |
| Create account | `users/$uid/config` | username (display + lowercase), email copy, createdAt, emailVerified false, onboardingComplete false, usernameSet true |
| Create account | `users/$uid/public/userName` | display username (readable by signed-in users) |
| Create account | `usernames/$handle` | uid (handle reservation) |
| Each finished session, signed in | `users/$uid/androidSessionHistory/$id` | minutes, timestamp (end time), status, reason, device "android", bailedOut |
| Pro question answered, signed in | `users/$uid/proInterest` | at, source "android", features chosen, price chosen, version |
| Delete account | removes `users/$uid` and owned `usernames/*`, then the Auth user | |

Never sent: the list of apps, which app is open, usage minutes, limits, pauses, schedules, blocklist, goal, the
onboarding answers. Those stay on the phone (`allowBackup="false"`, so not in Google backups either).
No analytics, no Crashlytics, no ads SDK, no AD_ID permission (checked in the merged release manifest and the
release runtime classpath: only firebase-auth, firebase-database, play-services-auth/base, play review/integrity).

---

## 1. Privacy policy
```
https://lockinme.com/privacy
```
The in-app link is the same (`main/Settings.kt` PRIVACY_URL). Apply the website patch (step 5) before testers join:
today's Android section describes sync features this build doesn't have.

## 2. App access
Choose: **All or some functionality in my app is restricted.** (Everything works signed out; signing in only adds
uploading finished sessions and the Pro answer.)

Add instructions:
- Name: `Lock-In test account`
- Username / email: reviewer login is entered in Play Console only
- Password: *(type it into Play Console yourself; it is not written anywhere in this repo)*
- Any other information:
```
Signing in is optional. Every blocking feature works without an account.
1. Open the app and go through the short setup. When asked, allow "Usage access" and "Display over other apps" for Lock-In in Android Settings (the app opens the right screen). Allow notifications.
2. Pick an app to block (for example YouTube) and start a session. Opening that app shows the block screen until the session ends or you end it early.
3. To test the account: open settings, tap "sign in", and use the email and password from the login details in Play Console. Finished sessions then upload to the account. "delete account" is in settings (please don't delete this test account).
No payment, subscription or location is involved.
```

## 3. Ads
**No, my app does not contain ads.**

## 4. Content rating (IARC questionnaire)
- Email: support@lockinme.com
- Category: **All Other App Types** (not a game; Play may label it "Utility, Productivity, Communication, or Other")
- Violence: No · Sexuality / nudity: No · Language (profanity, crude humour): No · Controlled substances (drugs,
  alcohol, tobacco): No · Gambling / simulated gambling: No · Fear / horror: No
- Does the app let users interact or exchange content with other users? **No** (0.3.0 has no friends, chat or
  sharing; the username is shown only to the user)
- Does the app share the user's current physical location with other users? **No**
- Does the app allow users to purchase digital goods? **No** (the Pro screen is a waitlist question, no billing)
- Does the app contain any unrestricted web browsing / user-generated content? **No**
- Is the app a web browser or search engine? **No**
- Is the app primarily news or educational? **No**

Expected result: Everyone / 3+ / PEGI 3.

## 5. Target audience and content
- Target age groups: **18 and over** only.
- Could the store listing unintentionally appeal to children? **No.**
- (Not in Designed for Families; no child-directed content.)

## 6. Data safety (0.6.0, versionCode 8)
Written against `onboarding-v2` at 0.6.0 (8): `DEVICE_REPORT` on, `BILLING_ENABLED` off. Matches `privacy.html` on the
website's `privacy-onboarding-v2` branch (Last updated 14 December 2026). If a build turns billing on, add Purchase
history (and the trial-reminder email) first.

Overview questions:
- Does your app collect or share any of the required user data types? **Yes**
- Is all of the user data collected by your app encrypted in transit? **Yes** (Firebase Authentication, Realtime
  Database and Cloud Messaging use TLS)
- Which methods of account creation does your app support? **Username and password** (email and password) and
  **OAuth** (Continue with Google); users create the account in the app
- Delete account URL:
```
https://lockinme.com/delete-account
```
- Do you provide a way for users to request that some or all of their data is deleted, without requiring them to
  delete their account? **Yes** (remove a friend, turn off Share my minutes, delete a schedule, change the weekly goal;
  or email support@lockinme.com)

Rules used below:
- **Optional**: every item is collected only when the user signs in, and the app works fully signed out (blocking,
  limits, pauses, schedules). Friends and shared minutes need a further choice by the user.
- **Shared = No** for every item. Google Firebase processes the data for us as a service provider, which Play does
  not count as sharing. What friends see (username, whether you're in a session and since when, and your minutes
  only if you turn on Share my minutes) is shown because the user added them: a user-initiated transfer the user
  expects, which Play also does not count as sharing.
- **Processed ephemerally = No** for every item (it is stored in the account).

| Play category → type | What it is in this app | Collected | Shared | Required / optional | Purposes |
|---|---|---|---|---|---|
| Personal info → **Email address** | sign-in email (Firebase Authentication) and its copy in the profile | Yes | No | Optional | Account management, App functionality |
| Personal info → **Name** | Continue with Google only: Google gives Firebase Authentication the Google name; Lock-In doesn't copy it into its database (declared to be safe) | Yes | No | Optional | Account management |
| Personal info → **User IDs** | Firebase user ID, username and handle reservation, the user IDs of friends and friend requests | Yes | No | Optional | Account management, App functionality |
| App activity → **App interactions** | finished sessions (end time, minutes, completed / ended early / bailed out, why, "android", the phone's random ID, hand or schedule) and the day's total; the running session (start, end, hand or schedule, the device that started it, a break); locked minutes per device per session (minutes, from, to); whether the phone is online or in a session and when it was last seen (heartbeat every 60 s while signed in and online); for friends, whether you're in a session you started and since when; your minutes this week, only with Share my minutes on | Yes | No | Optional | App functionality |
| App activity → **Other user-generated content** | schedules (days, start and end, on or off, the phone's random ID, when it changed; not which apps), the weekly goal and a lower goal waiting for Monday, whether the parrot shows | Yes | No | Optional | App functionality |
| Device or other IDs → **Device or other IDs** | the phone's random device ID, "android", its model name as Android reports it, the Firebase Cloud Messaging token and when it was saved | Yes | No | Optional | App functionality |

Not declared, and why:
- **Installed apps / which app is open / phone time**: the apps you block, limits, pauses, per-app minutes and phone
  time are worked out and kept on the phone only and never uploaded (Play: data processed only on the device is not
  collected). Not in Android's cloud backup either (`allowBackup="false"`).
- **Photos**: the Google profile photo is downloaded from Google to the phone and cached there until sign-out; it is
  never uploaded or stored on our servers.
- **Purchase history / financial info**: billing is off in this build (`BILLING_ENABLED` false); no purchase is made
  or recorded.
- **Location**: none. No IP address is stored in the database (Firebase sees it only to provide its service).
- **Crash logs, diagnostics, analytics, advertising ID**: none in the app.
- **Feedback email**: opens the user's own email app with the app and Android version filled in; nothing is sent
  unless the user sends it.
- **Passwords**: kept by Firebase Authentication, never in our database; covered by account management.
- **Pro waitlist answer**: the 0.6 Android app no longer asks it.

## 7. Foreground service permissions
Permission: `FOREGROUND_SERVICE_SPECIAL_USE` (both services: `BlockerService`, `GuardService`).
Task type to tick: **Other** (special use).

Description (matches the manifest `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` word for word):
```
Focus sessions the user starts or schedules, and the user's own daily app limits and pause-before-opening: while a session runs, or while a limit or pause is set and the screen is on, the service checks which app is in front and covers apps the user chose to block or limit, or shows a pause screen. It stops when no session is running and no limit or pause is set.
```
Impact if the system deferred or stopped it:
```
The user's blocked or limited apps would open freely in the middle of a session they started, which is the one thing the app exists to prevent. The check must run while the user is using the phone, so it can't wait for a job window, and there's no other foreground service type for "cover an app the user chose to block". A notification shows the whole time it runs, and the user can end a session or remove a limit at any time.
```
User-initiated? **Yes**: started by the user starting a session, a schedule the user set, or a limit/pause the user set.

Video link: unlisted YouTube video of the 8 shots in `docs/android/demo-shot-list-v03.md` (on android-v01; 60–90 s):
1. start a session; the session notification appears;
2. open YouTube; the block screen covers it;
3. end the session early; the notification goes away;
4. a scheduled session starts by itself; Instagram is covered;
5. end it;
6. set a daily limit on YouTube; the "lock-in is watching your limits" notification; the limit screen when it runs out;
7. Chrome with a pause set: the pause screen ("breathe in. breathe out.");
8. remove the limit and the pause; the notification says "your youtube limit ends at midnight", then goes away.
Show the notification shade in each shot where the service starts or stops. Don't show any account email.

## 8. Other permission declarations (only if Play asks)
Play has no declaration form for these today; keep the text ready in case review asks:
- **Usage access (`PACKAGE_USAGE_STATS`)**:
```
Used only to tell which app is in front while a focus session the user started is running, or while the user has set a daily limit or a pause on an app, so Lock-In can cover that app. Per-app minutes are counted only for apps the user put a limit or pause on and stay on the phone for 21 days. If the user asks for their weekly number during setup, the last 7 days are added up once on the phone, and only the total and the top three apps are kept. The You page adds up this week's phone time the same way each time it is opened, and keeps nothing. Nothing about app usage leaves the device.
```
- **Display over other apps (`SYSTEM_ALERT_WINDOW`)**:
```
Used only to draw the block, limit or pause screen over an app the user chose to block or limit. Lock-In can't read what's on the screen.
```
- **Exact alarms (`SCHEDULE_EXACT_ALARM`, not `USE_EXACT_ALARM`)**: the user grants it in Settings (off by default on new Android 14+ installs). The policy pages read on 13 Dec 2026 name a declaration only for `USE_EXACT_ALARM`, which is for alarm-clock and calendar apps. Text if review asks:
```
Starts the user's own scheduled focus sessions on time. If the user doesn't allow it, the app shows a tap-to-start notification instead.
```
- No `QUERY_ALL_PACKAGES` (narrow `<queries>` only), no Accessibility service, no location, no contacts, no SMS/call log.

## 9. Other declarations
- **News app**: No.
- **Health apps**: No health features (it's a focus / screen-time tool; no health data, no medical claims).
- **Financial features**: My app doesn't provide any financial features.
- **Government app**: No.
- **COVID-19 contact tracing / status**: No.
- **Advertising ID**: No, the app doesn't use advertising ID (no AD_ID permission in the release manifest).
- **Data deletion**: in the app (settings → delete account) and https://lockinme.com/delete-account.

## Privacy policy gaps found (fixed by the step 5 patch)
1. The live Android section describes sync that this build doesn't do: storing the running session for the laptop,
   the phone's model name and a push token, and "your minutes per day". 0.3.0 writes none of those.
2. It doesn't say the account record is created by the app with `emailVerified`/`onboardingComplete` flags, or that
   the username is readable by other signed-in users (the general "What other users can see" covers it; the Android
   section should point there).
3. The Pro answer's purpose: the page says "to decide what to build"; the app says "we'll let you know". If that
   means emailing people, the purpose is also developer communications.
4. "send feedback" pre-fills app and Android version into an email; worth one line.
