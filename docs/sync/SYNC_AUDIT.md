# Sync audit: phone and laptop

14 December 2026. Read-only: nothing was changed in either app, and nothing was deployed.

- **Phone:** this repo, branch `onboarding-v2`.
- **Laptop:** `C:\dev\lock-in-desktop-14`, branch `desktop-1.4`, commit `9bf7712`.
- **How:** by reading the code. The live rules and Cloud Functions weren't queried; "live rules" means the tag
  `rules-2026-12-03` (docs/RULES_SOURCE_OF_TRUTH.md). Nothing below was tested with two devices.
- Paths are under `users/{uid}/` unless they start with `/`.

## In short

- **Syncs today:** cross-device lock (with limits), each session's minutes going up to the account, usernames and
  friends, "locked in now".
- **Half syncs:** history and weekly time (the laptop adds up the account, the phone shows only itself), streak (two
  different rules), the Pack's board (the phone has it, the laptop doesn't), Pro (both read it; not switched on).
- **Doesn't sync:** block lists, schedules, plans, settings.

## The table

| Item | Phone writes | Phone reads | Laptop writes | Laptop reads | Syncs today? | Broken or missing | Smallest change, both ways | Needs |
|---|---|---|---|---|---|---|---|---|
| **Sessions and history** | `sessionHistory/{id}`, `history/{date}` (+minutes), `androidSessionHistory/{id}`; once per account, a backfill of old ones | `sessionHistory` for "already bailed out today" only; `history` for the Pack only | `sessionHistory/session-{ms}`, `history/{date}` (+minutes) | `sessionHistory`, `history` | **One way:** phone → laptop | The phone never shows a laptop session, and a reinstall or new phone starts with empty history. A followed session is written only by the device that started it, so nothing counts twice: keep that | Phone: read `sessionHistory`, merge by session id with its own log (the local entry wins), and show the merged list in history and You | App only |
| **Streak** | Nothing of its own | Its own log: days with a **completed** session | Nothing of its own | `history`: days with **any minutes**, every device | **No** | Two rules and two sources, so the two apps can show different streaks on the same day | Agree one rule, then both work it out from the merged `sessionHistory`. Recommended: a completed session on any device. Store no streak number | App only, both; **your choice of rule** |
| **Weekly locked-in time** | `history/{date}`; `pack` if shared | You, recap and widget: its own log. Pack: `history` | `history/{date}` | `history`: the home chart (last 7 days, not Mon–Sun). Redesign Progress (off in release builds): its own sessions, split with `sessionDevices` | **Half** | Same account, different totals. On the phone, You leaves out laptop-started sessions the phone didn't follow, while the Pack counts them | Both add up `history` from Monday for "this week". Keep "Phone only" and "This PC only" as a second line | App only. The honest-minutes split also needs the **rules merge** |
| **Blocked-app lists** | Nothing lasting. During a session, the sites its apps stand for, in `sessionState/blockedUrls` | During a laptop session, `sessionState/blockedUrls`, matched to a fixed list of 13 sites | `blockedApps`, `blockedApps_meta`, `permanentExe`, `customBlocks`, `removedDefaults`, `permanentBlocks` | The same | **Only during a session**, for well-known sites | Nothing carries over outside a session. `.exe` names and Android package names can't be matched as they are | Share **sites**, not apps: the phone offers the well-known apps for the laptop's `customBlocks`, and can add sites there. Adding only; each device confirms before it blocks more | App only for adding sites to `customBlocks`. A new shared list: **rules** |
| **Schedules** | Nothing. A schedule that starts makes a normal shared session (`kind: "scheduled"`) | Local only | No schedules exist (the plan page shows a Google Calendar) | `settings/calendarUrl`, for that calendar | **The effect, not the list** | The laptop can't show or edit them. If the phone is off at the start time, nothing starts anywhere. The laptop holds a joined session for at most 240 minutes, so a 10:30 pm–7 am night lock can outlast it there | 1) Phone saves its schedules to `schedules/{id}`; laptop shows them read-only. 2) Later, the laptop edits and starts them (the start transaction already stops doubles). Fix the 240-minute limit first | **Rules** (check the shape of `schedules`); laptop Rust for the limit |
| **Plans** | None: the Today plan is made from its schedules | Local only | Nothing: `localStorage` `lockin_weekly_plan` and `lockin_intentions` | `localStorage` | **No** | Laptop to-dos stay on one PC and are lost if its app data is cleared. They aren't the same thing as the phone's plan | Decide first whether the phone should have to-dos. If so, `plan/{Monday}/{id}` = `{ day, text, done }` on both. If not, leave it | **Rules** (length limits on typed text); **your choice** |
| **Cross-device lock** ("locks your other devices when they're online") | `sessionState` (start transaction, `bailoutEnd`, end), `config/focusActive`, `devices/{id}` (push token); debug builds also `lastSeen`, `kind`, `sessionDevices` | `sessionState`, `devices` (device status, off by default), `sessionDevices` | `sessionState`, `config/focusActive`, `devices/{id}`, `sessionDevices` | `sessionState`, `devices`, `sessionDevices` | **Yes**, with limits | 1) With the phone app closed, a laptop start reaches it only if the Cloud Function `onSessionStateWritten` is deployed; it wasn't on 8 December (E2E-TEST-0.5.md). 2) The 240-minute limit above. 3) Once the paywall is on, a phone without Pro neither sends nor follows sessions, while a laptop without Pro can't start one but has no check on following. 4) The phone's "my laptop is online" reporting is off in release builds | Deploy the Function, merge and deploy the rules, then turn on `DEVICE_REPORT`. Give both apps the same free rule for following | **Functions deploy** and **rules merge**; laptop Rust for the limit |
| **The Pack** | `friends`, `/friendRequests`, `/usernames`, `public`, `presence` (locked in / offline, only with friends), `pack` (week and minutes, opt-in) | The same for its friends, plus their `pack` | `friends`, `/friendRequests`, `/usernames`, `public`, `presence` (online, offline, locked in: always) | The same, plus `/leaderboard/all_time` | **Friends, requests, status: yes. Board: no** | Friends can't read `pack` until the rules are deployed. The laptop doesn't read or write it, and shows an all-accounts, all-time list under a weekly heading. It has no sharing switch and no way to remove a friend. After a reconnect mid-session it says "online" instead of "locked in". Both devices write one `presence`, so either can overwrite the other | Deploy the `pack` rule. Laptop: use `pack` for its board with the same opt-in switch, stop reading `/leaderboard/all_time`, write "locked in" again after a reconnect, add Remove | **Rules** (`pack` is written in this repo, not deployed) |
| **Settings** | Nothing | Local only | `config/theme`, `themeAccent`, `companion`, `study`, `baselineHoursLost`, `lockMode`, `autostartEnabled`; `settings/calendarUrl` | The same | **No** (laptop to laptop only) | Parrot on/off, weekly goal, sounds and limits stay on the phone | Share only what means the same on both: the weekly goal and parrot on/off. Leave device settings (permissions, autostart, lock mode) alone | App only for parrot on/off (`config/companion/enabled` exists). Weekly goal: **rules**, to check a new `config/weeklyGoal` |
| **Subscription and Pro** | Nothing: a Play purchase goes to the `verifyPlayPurchase` function | `/entitlements/{uid}`, `/config/paywall/enabled` | Nothing: Stripe checkout goes through `createCheckoutSession` | `/entitlements/{uid}`, `/config/paywall/enabled` | **Built both ways, not on** | The tagged rules have no `/config/paywall`, so neither app can read the switch, and both act as if there were no paywall. The phone's release build also has `BILLING_ENABLED` off. Buying on one device unlocks the other only once the functions are live | Merge and deploy the rules, deploy the billing functions, test one purchase each way, then switch on | **Rules merge** and **billing-server deploy**. No new billing code found to be needed |

## Rules

Neither repo's `database.rules.json` is complete. Deploying either one as it is drops the other's additions.

| Rule | This repo | desktop-14 | In the tag |
|---|---|---|---|
| `users/{uid}/pack` | yes | no | no |
| `users/{uid}/sessionDevices/…` | no | yes | no |
| `users/{uid}/devices/{id}/lastSeen`, `kind` | no | yes | no |
| `/config/paywall/enabled`, `launchedAt` | no | yes | no |

Merge both onto `rules-2026-12-03`, run every rules suite from both repos, then deploy with your OK and tag it.
Adding `schedules`, `plan` and `config/weeklyGoal` to the same merge would save a second deploy, if you want them.

As written, `users/{uid}` lets its owner write a path that has no rule of its own. So some of these writes may already go
through, without their shape being checked. The exceptions are reads by **other** people (`pack`) and anything outside
`users/{uid}` (`/config/paywall`): those fail until the rules are deployed.

## Billing server and functions

- **Cross-device lock:** `onSessionStateWritten` has to be deployed for a closed phone app to wake.
- **Pro:** `verifyPlayPurchase`, `onPlayRtdn`, `createCheckoutSession`, `createPortalSession`, `stripeWebhook` and
  `pruneBillingEvents` have to be deployed. I didn't check which are live.
- Nothing else in the table needs the server.
- `/leaderboard/all_time` can't be written by any app, and nothing in either repo writes it. Find out what does before
  relying on it or removing it.

## Suggested order

1. Merge the rules and deploy them. This unblocks the Pack's board, device status and the paywall switch.
2. Deploy `onSessionStateWritten`, then run E2E-TEST-0.5.md with a real phone and laptop.
3. Phone reads `sessionHistory`: history and weekly time then match, with no server change.
4. One streak rule in both apps.
5. Laptop Pack: the `pack` board, the sharing switch, the presence fix, Remove.
6. The laptop's 240-minute limit, then schedules.
7. Shared sites, weekly goal and parrot on/off.
8. Plans, only if you want to-dos on the phone.

## Your choices

- **Streak:** a completed session, or any minutes? Recommended: a completed session, on any device.
- **Plans:** should the phone have the laptop's to-dos? Recommended: not yet.
- **Free version:** once the paywall is on, should a laptop without Pro still follow a phone session, when a phone
  without Pro doesn't follow a laptop's? Recommended: the same rule on both.
