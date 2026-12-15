# Lock-In Android: navigation

Which button leads where. The source is `apps/android/app/src/main/java/com/lockin/android/ui/AppNav.kt` (one back
stack of `Route`s; system Back pops it). Screen pictures: [GALLERY.html](GALLERY.html). Button labels are the app's own
copy.

## First run (onboarding)

Billing off uses `FIRST_RUN_ORDER_06`; billing on uses `BILLING_FIRST_RUN_ORDER_06` (the paywall and Trial started
after Connect your laptop). Phone maker is shown only on Huawei/Honor, Xiaomi, Samsung, Oppo and Vivo phones. After a
kill, first run resumes at the step it was on.

```
Welcome ─ Get started ─────────────────────────▶ Daily time
        ─ I already have an account ────────────▶ Sign in ─(signed in)▶ Daily time
Daily time ─ Next ─▶ Apps ─ Block N apps ─▶ Where else ─ Next ─▶ Why ─ That's my why ─▶
Length ─ I'm committed ─▶ Rules (hold "Hold: I'm in") ─▶ Permissions ─ Next ─▶ Phone maker* ─▶
Connect your laptop ─ Email me the link / Sign in to connect / Skip for now / Next ─▶
        billing off: First session
        billing on:  Paywall ─ Start my free week / Subscribe ─▶ Trial started ─ Next / Not now ─▶ First session
                     Paywall ─ Not now / × ──────────────────────────────────────────────────▶ First session
                     Paywall ─ Sign in (when buying needs an account) ─▶ Sign in ─▶ back to Paywall
First session ─ Hold to lock in ─▶ session starts, first run ends ─▶ Session screen
              ─ Hold to lock in, but no access (billing) ─▶ Paywall
              ─ Hold to lock in, but a permission is missing ─▶ Permissions
              ─ Not now ─▶ Home, first run ends
```
\* Phone maker: Done or Skip for now both go on; "Open settings" opens the phone's own settings.

## Home (Main): three tabs

The tab bar switches between **Focus** (Home), **Plan** and **Progress**; Plan opens after the first session and
Progress after the third. During a session a bar sits above the tabs; tapping it opens the Session screen.

| From | Button / tap | Goes to |
|---|---|---|
| Focus | hold **Hold to lock in** | starts a session ▶ Session screen. No permissions ▶ Permissions. No access (billing) ▶ Paywall |
| Focus (in a session) | **Back to session** | Session screen |
| Focus | **N min** / custom length | stays (sets the length) |
| Focus | **Pick apps to block first** (no apps yet) | Blocklist |
| Focus | laptop row (device status on) | Connect your laptop |
| Focus | phone-maker nudge **Open phone settings** / **Not now** | Lock-In's settings page / hides it |
| Focus | settings (gear) | Settings |
| Focus | trial card **Keep it** | hides the card |
| Focus | trial card **Manage in Google Play** | Google Play's subscription page (outside the app) |
| Plan | blocked apps card | Blocklist ▶ **Done** back |
| Plan | **+ Add a schedule** / a schedule row | Schedule editor (new / edit). No access ▶ Paywall |
| Plan | schedule switch | turns it on (needs access) or off |
| Plan | **Allow** (exact alarms) | Android's "Alarms & reminders" setting |
| Plan | a group or app limit row | Limit editor. No access ▶ Paywall |
| Plan | **+ Add an app** | Add an app ▶ (pick one) ▶ Limit editor |
| Plan | **Turn on** (watching off) | Permissions |
| Progress | — | read-only |

| Screen | Button | Goes to |
|---|---|---|
| Limit editor | **Set** / chips / switches | stays (saves); a new limit or pause without permissions ▶ Permissions |
| Limit editor (group) | **Edit apps (N)** | Group apps ▶ **Done** back |
| Limit editor | **Done** | back to Plan |
| Schedule editor | **Save** | back to Plan |
| Schedule editor | **Delete this schedule** | back to Plan |

## A session

| From | Button | Goes to |
|---|---|---|
| Session | **‹ Back to app** | Home (tabs, with the session bar) |
| Session | **Need a break?** | the Take-a-break sheet |
| Take-a-break sheet | hold **Hold to take a break** | Taking a break (fuse). Already used today ▶ stays, with "You've used today's break" |
| Take-a-break sheet | **Cancel** | closes the sheet |
| Taking a break | **Keep going** | back to Session (the break is cancelled) |
| Taking a break | back | Home (tabs, with the bar) |
| Session ends (or the fuse runs out) | — | Finish screen |
| Block screen (over a blocked app) | **Go home** | the phone's home screen |
| Block screen | **Open Lock-In** | the app (Session screen) |
| Limit reached screen | **Go home** / **Open Lock-In** | home screen / the app |
| Pause screen | **Not now** | home screen |
| Pause screen | **Open anyway** (after the count) | the paused app |

## After a session

| From | Button | Goes to |
|---|---|---|
| Finish | **Done** | Home. If the week's goal was just reached ▶ Weekly goal screen |
| Finish | **Same time tomorrow?** ▶ weekdays / every day | makes a schedule, then as Done |
| Finish | **Connect your laptop** (Phone only, device status on) | Connect your laptop |
| Finish | **sign in** (back-up line) | Sign in |
| Weekly goal | **Done** | Home |

## Billing

| From | Button | Goes to |
|---|---|---|
| Paywall | **Start my free week** / **Subscribe** / **Subscribe monthly** | Google Play's purchase sheet ▶ Trial started |
| Paywall | **Or S$7.98/month** / **Or S$44.98/year** | switches the plan |
| Paywall | **Not now** / × | First session (first run) or back |
| Paywall | **Restore** / **Terms** / **Privacy** | restore / web pages |
| Trial started | **Turn on notifications** | Android's permission prompt |
| Trial started | **Next** / **Not now** | First session (first run) or back |
| Lapsed account starts a session | — | Paywall |
| Keep your sessions (access unknown) | **Try again** | checks again; known ▶ Paywall |
| Keep your sessions | **Back** | back |
| Trial reminder notification | **Manage in Google Play** | Play's subscription page |
| Subscription | **Manage in Google Play** / **Restore purchases** | Play / restore; signed out ▶ Sign in |

## Account

| From | Button | Goes to |
|---|---|---|
| Sign in | **Continue with Google** | Google's account picker ▶ back where sign-in was opened (from Welcome: Question). An email that already has a password asks for it once in a dialog |
| Sign in | **Sign in** | back where sign-in was opened (from Welcome: Question) |
| Sign in | **Forgot password?** | Forgot password ▶ **Send the link** ▶ **Back to sign in** |
| Sign in | **New here? Create an account** | Create an account |
| Create an account | **Create account** | You're signed in (check email) ▶ **Done** ▶ back where sign-in was opened |
| Create an account | **Continue with Google** | back where sign-in was opened (no email check) |
| Delete account | **Delete my account** | confirm: password (**Delete forever**) or Google (**Confirm with Google and delete**) |
| Delete account | **Keep my account** / **Cancel** | back to Settings |
| Delete account (done) | **Keep them** / **Clear them** (this phone's sessions) | back to Settings |

## Settings

| Row / button | Goes to |
|---|---|
| **Sign in** | Sign in |
| **Sign out** | stays, signed out |
| **Delete account** | Delete account |
| **Add the home-screen widget** | Android's pin-widget prompt |
| **{Maker}: stop the phone closing Lock-In** | Phone settings steps |
| **Phone settings** | Android's settings for Lock-In |
| **Send feedback** | email app |
| **Subscription** (billing on only) | Subscription |
| **Privacy policy** | web page |
| **Licences** | Licences |
| Debug builds only: Preview rows, fake billing, demo mode | the previewed screen |

## Notifications and the widget

| Opens | Goes to |
|---|---|
| Session notification | Session screen |
| Weekly recap (Mondays) | Your week (recap) |
| Limit / usage notifications | Plan tab |
| History notification | Progress tab |
| Scheduled session "tap to start" | Focus; starts the session (no permissions ▶ Permissions; no access ▶ Paywall) |
| Widget Start | Focus |
| Phone-settings reminder | Phone settings steps |
