# Lock-In: cross-device sync and paywall design

Written 2 Dec 2026; decisions taken the same day (see "Decisions" at the end). Paths are repo-relative.

**Where the work lands**
- Android and server work: branch `android-v01`.
- Desktop, web and extension changes: a separate branch `desktop-sync` off `master`, reviewed and released from the main project.
- Launch scope: the paywall ships on Android first. Windows stays unchanged until desktop billing exists.

---

# JOB 2: Android ↔ Windows sync

## What exists today

### Desktop live session
The desktop UI is apps/web running inside Tauri (`apps/desktop/src-tauri/tauri.conf.json:7`). All Rust is in `apps/desktop/src-tauri/src/lib.rs`. The database is RTDB only; there is no Firestore.

- **Start** (`apps/web/src/hooks/useFocusSession.ts:448`):
  - Computes `endTime = Date.now() + seconds*1000` (`:480`), using the local clock.
  - One atomic `update` writes `users/$uid/sessionState = {isActive, endTime, objective, blockedUrls, originDeviceId}` and `config/focusActive: true` (`:487-496`).
  - Then calls `invoke("update_enforcement")` (`:508`).
- **End** (`:293`, `:352-353`): writes `sessionState = {isActive:false, originDeviceId}` and `focusActive: false`.
- **Remote arming already exists.**
  - `onValue(users/$uid/sessionState)` (`:240-291`) skips its own echoes by `originDeviceId`. The initial payload may arm but never disarm, and a session with no or a past `endTime` is ignored.
  - Rust refuses a remote arm while `disarm_latch` is set (`lib.rs:627`) and only arms locally approved exes (`lib.rs:643`).
  - **Gap:** the React countdown doesn't adopt a remote session (`useFocusSession.ts:534-593` adopts only on uid change).
- **Bail-out is local only.**
  - `arm_bailout` (`lib.rs:977-1023`) has a 5-minute fuse (`lib.rs:112`), one per local date (`lib.rs:101`).
  - Nothing is written to Firebase until the session ends (`useFocusSession.ts:174-178`).
- **Clock:** `Date.now()` everywhere. No `.info/serverTimeOffset`.

### Web Guard (laptop sites)
- Listens to the whole `users/$uid` (`apps/extension/background.js:148-229`).
- Locks on `config.focusActive && now < sessionState.endTime` (`:177-179`, `:298-305`).
- Its block list is the default sites minus `removedDefaults`, plus `customBlocks`, plus `sessionState.blockedUrls` (`:185-212`).

**Consequence:** an Android start that writes `sessionState` and `config/focusActive` the same way already locks the laptop's sites, and arms the desktop app if it's running.

### Android today
- Sign-in is email/password only (`cloud/Cloud.kt:42`).
- It uses `.info/serverTimeOffset` (`Cloud.kt:107-114`).
- It writes only `users/$uid/androidSessionHistory/{sessionId}` with `setValue` keyed by session id, so writes are idempotent (`Cloud.kt:144-164`).
- `CloudRules.kt:8-27` deliberately forbids `history/` and `devices/`.
- It never reads session data back. There is no FCM dependency (`app/build.gradle.kts:71-73`).

### Rules
- `users/$uid` has a blanket owner write (`database.rules.json:9`).
  - `sessionState`, `devices`, `history` and `config` have no validation.
  - `androidSessionHistory` validates only types (`:26-36`), with no time checks.
- Server-only nodes exist: `leaderboard` (`:63-66`) and `global_session` (`:68-71`).
- There is no `functions/` directory. Root `firebase.json` has only the rules.

### Web totals
- Streaks come from `users/$uid/history/{date}` (`apps/web/src/screens/Dashboard.tsx:116`, `:259-290`).
- Session list and average session come from `users/$uid/sessionHistory` (`Dashboard.tsx:138-150`).
- Nothing reads `androidSessionHistory`, so Android minutes are invisible on the web.

## a) One session locks both devices

### Source of truth
`users/$uid/sessionState`, extended rather than replaced, so today's desktop builds keep working:

```
sessionState: {
  isActive: true,
  endTime: <ms, SERVER time>,   // existing field; desktop + Web Guard already read it
  objective, blockedUrls,         // existing
  originDeviceId: "<deviceId>",   // existing
  id: "<sessionId>",              // NEW: one id across devices (history dedupe)
  startedAt: <ms server>,         // NEW
  lengthMs: <ms>,                 // NEW (progress bars, widget)
  kind: "manual" | "scheduled",   // NEW
  guard: 2, bailoutEnd: <ms server>,   // existing since 1.3.1 (B2): the bail-out fuse
  bailoutBy: "<deviceId>",       // NEW: which device armed the fuse
  v: 2
}
```

### Transport recommendation: hybrid, with FCM only as the wake-up
- **Desktop keeps its RTDB listener.** It's a long-running tray app, the listener already exists, and it costs nothing extra.
- **Android gets a Cloud Function `onSessionStateWritten`.**
  - Trigger: RTDB `onValueWritten("users/{uid}/sessionState")`.
  - It sends an FCM **high-priority data message** `{t:"session", id}` to every token in `users/$uid/devices/*/fcmToken` except the origin's.
  - The phone treats it as a tickle only:
    - `onMessageReceived` reads `sessionState`, with a one-shot `get()` and a timeout.
    - It reconciles and starts `BlockerService`. A high-priority FCM message is one of Android 12+'s allowed ways to start a foreground service from the background.
    - The heavy work goes in an expedited WorkManager job if the read is slow.
- **Fast path:** while `GuardService` or the app is alive, also hold an RTDB listener. That gives sub-second sync and needs no FCM.
- **Why not RTDB-only on Android:** a socket that's always open needs an always-on foreground service and its notification all day. That costs battery and is exactly what EMUI kills. FCM uses Play services' shared socket, so idle cost is close to zero.
- **Reliability:**
  - Android deprioritizes high-priority messages that don't lead to a visible notification. Ours do: the session notification appears. Sessions are a handful a day, far under any quota.
  - **EMUI and MIUI** can still kill or delay the app. Mitigations:
    - Onboarding already sends users to phone settings (`Route.PhoneSettings`); add "App launch → manage manually" for Huawei and "Autostart" for Xiaomi.
    - Catch up on every wake we get: boot, app open, unlock while `GuardService` is alive, and the schedule alarm.
  - **Huawei phones without GMS** (2019+ models on HMS) get no FCM. They sync only when the app opens. HMS Push Kit could be added later (L).
  - The founder's EVR-L29 runs Play services (YouTube and Play work on it).
- **Expected latency:**
  - Phone → laptop: 1–3 s.
  - Laptop → phone: 1–5 s typically, worse under EMUI battery modes and Doze. Doze delivers high-priority FCM immediately.

### Ending
- Natural end happens independently on each device at `endTime`, computed from the shared server time.
- **Bail-out** is shared:
  - The device that bails writes `sessionState.bailoutEnd` (1.3.1's fuse) and `bailoutBy`.
  - Both devices show the fuse.
  - When it runs out, the bailing device writes `isActive:false` with `endReason:"bailed-out"`.
  - Both devices stand down.
  - **Decided (4):** one bail-out per account per day, across devices.

### Mixed fleet and release order (decided 3 Dec 2026)
- **Release-order rule: the desktop-sync release ships before, or together with, the Android sync release.** Never the
  Android sync release first.
- Why: on a laptop still running 1.3.1, a phone's shared session is refused by the app (Rust `RefuseRemoteArm`, so no
  app blocking and no laptop history), but 1.3.1's Web Guard blocks the laptop's sites until the session's end or
  burnt fuse. That's the product working (accepted), but the 1.3.1 app shows nothing while it happens. Shipping
  desktop-sync first keeps that window short: laptops that update show and follow the session.
- Other mixed-fleet facts (checked in `apps/firebase-rules-tests/v131-compat.test.cjs`):
  - A 1.3.1 laptop can't end, disarm or overwrite a phone's guarded session (the 1.3.1 freeze refuses it).
  - 1.3.1's daily reset deletes `devices/*`, including the phone's row and FCM token. The phone re-registers, and
    catches up on app open and on the watcher tick until it does.
  - A phone's bail-out on a 1.3.1 laptop's session (no `v:2`) stays on the phone, so it can't lift that laptop's
    Web Guard early while the laptop app keeps blocking apps.
  - Android 0.2.0 and 0.3.0 never read `sessionState`.

## b) One block list

Each platform has different keys: Android package names, Windows exe names (`users/$uid/blockedApps`, `App.tsx:418-421`), and domains (`customBlocks` and the defaults in `BlockRegistry.tsx:16-20`). One raw list can't serve all of them, so the design uses **services**:

```
users/$uid/blocks/services/{serviceId}: true      // "youtube", "instagram", "reddit"… shared, user-facing
users/$uid/blocks/android/{pkg_with_dots_as_underscores}: "<pkg>"   // raw, Android-only extras
(existing) blockedApps / customBlocks / removedDefaults / permanent*   // desktop + Web Guard, unchanged
users/$uid/devices/{deviceId}/overrides/{serviceId}: false            // "not on this device"
```

- **Catalogue:** a bundled `services.json` maps each service to its Android package(s), Windows exe(s) and domain(s), starting with about 60 services. It ships in both apps; no server is needed.
- **Writes:** turning a service on writes `blocks/services/x` and also adds its domains to `customBlocks`. That lets today's Web Guard pick it up with no extension change.
- **Desktop exes from another device** go through the existing approval step (`lib.rs:54-57`, `confirm_pending_exe` `:1244`). That's a good safety default for a block arriving from the phone.
- **At session start** each device blocks the union of the shared services for its own platform, its raw platform list, and its overrides. `blockedUrls` keeps carrying the sites, for Web Guard.

## c) Shared history without breaking web totals

- On session end, Android writes one atomic multi-path update, the same shape the desktop writes (`useFocusSession.ts:364-382`). Every record carries `device` (decided 3); desktop records gain `device:"windows"` on the `desktop-sync` branch. The update writes:
  - `sessionHistory/{sessionId}` = `{objective, minutes, timestamp, status, bailedOut?, device:"android", sessionId}`
  - `history/{YYYY-MM-DD local}` = `increment(minutes)`
  - **Overnight:** the whole session counts on the local date it ENDS, as desktop does (`useFocusSession.ts`
    `new Date(ended_at).toLocaleDateString("en-CA")`). Nothing is split across midnight.
  - **Caps:** a record tagged `device:"android"` may carry up to 1440 minutes (24 h schedules); others keep
    hardening's caps (sessionHistory ≤ 300, androidSessionHistory ≤ 240). `history/{date}` ≤ 1440.
- **No double counting on retry:**
  - Key it by the session id, not a push key.
  - Add a rule that `sessionHistory/$id` is create-once (`!data.exists()`).
  - A retried update then fails as a whole, so the increment can't apply twice.
- **A shared session counts once:** only the device in `originDeviceId` writes history. A follower writes nothing, and its minutes are the same minutes.
- **Keep `androidSessionHistory` for two releases** (decided 3), so old app versions keep backing up. Web ignores it.
- **Backfill:** on the first signed-in launch, the new app copies every record in the account's `androidSessionHistory` (from this install or an earlier one) into `sessionHistory` and `history`. It uses the same key as the record (`android-<endedAt>`), so a backfilled session and its normal upload are one create-once record. `androidSessionHistory` itself isn't touched.
- **Leaderboard** (`leaderboard`, server-only) is written by something outside the repo. Check how it's computed before counting Android minutes in it.

## d) Later: limits across devices

- Each device writes `usage/{date}/{serviceId}/{deviceId} = ms`, about once a minute and only while the service is in use. A device only writes its own key, so there are no conflicts.
- Each device sums all devices for that service when checking the limit.
- Limit definitions move to `users/$uid/limits/{serviceId}`.
- Android already keeps local ledgers; desktop would need usage tracking per exe and site (L).

## Data model rules (additions) and emulator tests

> Built on the live v1.3.1 rules (2 Dec 2026): the additions sit on top of 1.3.1's session freeze (`guard: 2`, `bailoutEnd`), friends, study and Pro-interest rules; all five suites (structure, rules, B2, Phase B, sync-paywall) run against the one file.

```
users/$uid/sessionState: .validate
  isActive boolean; endTime number && endTime <= now + 24h + 10min;
  originDeviceId string ≤ 64; id string ≤ 64 (when v==2); bailoutEnd number <= now + 15 min (1.3.1 writes now + 5 min); bailoutBy string ≤ 64
users/$uid/devices/$deviceId: name string ≤ 40, fcmToken string ≤ 4096, platform in [android, windows, web]
users/$uid/sessionHistory/$id: .validate !data.exists() || newData.val() === data.val()   (create-once)
                               + existing minutes/bailedOut checks; timestamp <= now + 60s
users/$uid/history/$date: key matches ^\d{4}-\d{2}-\d{2}$, number >= 0, newData >= data (increments only)
users/$uid/blocks/**: strings ≤ 253 / true
/entitlements/$uid: .read auth.uid === $uid; .write false (server only; Admin SDK bypasses rules)
```

- Tests go in `apps/firebase-rules-tests/rules.test.cjs` using its `check()` helper (`:17-25`), run with `pnpm test:rules`.
- **Should fail:**
  - Bob writes to Alice's `sessionState`, `devices`, `sessionHistory`, `history` or `blocks`.
  - Bob reads any of Alice's nodes.
  - `endTime` set 3 days out.
  - A rewrite of an existing `sessionHistory/$id`.
  - A decreasing `history/$date`.
  - Alice writes `/entitlements/alice` or `users/alice/entitlements`.
- **Should pass:**
  - Alice starts, ends and bails out of her own session.
  - Alice reads her own entitlement.
  - Desktop-shaped payloads still pass. This is a regression check that today's Windows build isn't broken.

## Conflicts

| Case | Behaviour |
|---|---|
| **Simultaneous starts** | Start with an RTDB **transaction** on `sessionState`: abort if `isActive && endTime > serverNow`. The loser adopts the running session ("already locked in from your laptop until 3:40"). Desktop currently uses `update` (`:487`) → switch it to a transaction. |
| **Offline start** | Starts locally at once; this matters most. The write queues (Android persistence is on, `Cloud.kt:52-56`). On reconnect the transaction checks again. If `endTime` has already passed, the other side's listener ignores it (`useFocusSession.ts:262`); history still uploads. If a different session is running, ours stays local-only and both count (rare overlap, accepted). |
| **Clock skew** | `endTime` is server time. Each device converts with `.info/serverTimeOffset`. Android already does this; desktop needs it (S). Rules cap `endTime` at now+24h. |
| **Signed out on one device** | That device isn't part of the account: its sessions are local, and it neither receives nor sends. Signing out mid-session never ends the running session. |
| **Account deletion** | `users/$uid` is deleted. The desktop listener gets `null` and returns without disarming (`useFocusSession.ts:248`), so Rust ends the session at `endTime` by itself, which is safe. A Function `onUserDeleted` removes the FCM tokens and `/entitlements/$uid`. Android's delete path is `Cloud.kt:253-263`. |
| **Emergency disarm (desktop)** | Stays local to the laptop. It doesn't end the phone's session (decided 5). |

## Work lists (S ≤ 1 day, M 2–4 days, L 1–2 weeks)

**Server**
- S: `functions/` scaffold (Node 22, 2nd gen), `firebase.json` functions plus emulators (database, functions, pubsub).
- M: Rules for sessionState / devices / sessionHistory / history / blocks / entitlements, plus emulator tests.
- M: `onSessionStateWritten`: FCM fan-out with stale-token pruning.
- S: `onUserDeleted` cleanup.

**Android**
- M: Shared session: transaction start, `bailoutEnd`/`bailoutBy` mirroring, end, all in server time.
- M: FCM: dependency, token in `devices/$id`, `onMessageReceived` → reconcile → `BlockerService`, plus an RTDB listener while alive.
- M: History in `sessionHistory` + `history` (create-once), plus backfill.
- L: Services catalogue, shared block list, per-device overrides UI.
- L (later): Limits across devices.

**Desktop / web / extension** (all on branch `desktop-sync` off `master`)
- S: `.info/serverTimeOffset` for `endTime` and every comparison.
- S: Transaction start, so desktop never overwrites a live phone session.
- M: Countdown adopts a remote session (the gap at `:534-593`), plus shared bail-out (write and react to `bailoutEnd`/`bailoutBy`).
- M: Services UI (shared with the phone), and a "from your phone" label on approvals.
- S: Extension listens to `sessionState` + `config` + `customBlocks` instead of all of `users/$uid`. That cuts RTDB download, see the costs.

---

# JOB 3: Paywall and billing

## Products (Play Console)

**Play Billing Library 9.1.0** (2026-06-18). Version 8 is the minimum today; 7 passed its Nov 1 2026 extension. `docs/android/PRO_PLAN.md:9` already says 9.1.0.

### Structure
- One subscription, `lockin_pro`, covering phone and laptop.
  - Base plan `yearly`: auto-renewing, P1Y, **S$44.98** (default price).
  - Base plan `monthly`: auto-renewing, P1M, **S$7.98**.
  - Offer `trial-7d` on `yearly` only: free-trial phase P7D, eligibility "New customer acquisition → never had any subscription" (decided 9).
  - Offer `founder` on `yearly`: "Developer determined" eligibility, for grandfathered Windows users (decided 2). The app shows it only when the server says the account is grandfathered. Suggested: first year 50% off.

### Regional prices
- Play converts the default price per country. Override per country in each base plan's price table. Templates were removed in Oct 2025.
- **Proposed table** (not market-tested). Approximate USD in brackets, at Dec 2026 rough rates:

  | Country | Yearly | Monthly | vs Singapore |
  |---|---|---|---|
  | Singapore (default) | S$44.98 (~US$34.60) | S$7.98 (~US$6.10) | 100% |
  | Malaysia | RM 99.90 (~US$22) | RM 19.90 (~US$4.40) | ~65% |
  | Thailand | ฿699 (~US$20) | ฿139 (~US$4) | ~60% |
  | Indonesia | Rp 299,000 (~US$18.80) | Rp 59,000 (~US$3.70) | ~55% |
  | Philippines | ₱899 (~US$15.40) | ₱179 (~US$3.10) | ~45% |
  | Vietnam | ₫399,000 (~US$15.70) | ₫79,000 (~US$3.10) | ~45% |

- Monthly is about 18% of yearly everywhere, so yearly stays the clear better deal (about 5.6 months' price for 12).
- The trial and the founder offer inherit these prices.
- Check Play's per-country minimums and rounding in the Console before saving.
- Other countries take Play's automatic conversion of S$44.98 / S$7.98.

### Setup steps
1. Create a payments profile.
2. Upload a build with the BILLING permission (comes from the library) to internal testing.
3. Monetize → Subscriptions → create `lockin_pro`.
4. Add the two base plans and activate them.
5. Add the offer and activate it.
6. Edit country prices.
7. Monetization setup → RTDN topic `projects/<id>/topics/play-rtdn`; grant `google-play-developer-notifications@system.gserviceaccount.com` the Publisher role.
8. API access → link a service account with "View financial data" and "Manage orders and subscriptions".
9. Send a test notification.

## Entitlements (server-written)

`/entitlements/$uid` (top level, outside `users/`, so the blanket owner write at `database.rules.json:9` can't reach it):

```
{ active: bool, state: "trial"|"active"|"grace"|"on_hold"|"canceled"|"expired"|"grandfathered",
  plan: "yearly"|"monthly"|null, expiresAt: ms, autoRenewing: bool,
  source: "play"|"grandfathered"|"stripe", platforms: ["android","windows"], updatedAt: ms }
```

### Server-only nodes
- `/purchaseTokens/$sha256(token) = {uid, productId}`: binds a Play token to one account.
- `/rtdnSeen/$messageId`: de-duplicates notifications.
- Both have read and write false.

### Functions
- **`verifyPlayPurchase` (callable, auth required):**
  1. Takes `{purchaseToken}` and calls `purchases.subscriptionsv2.get`.
  2. Checks `externalAccountIdentifiers.obfuscatedExternalAccountId == sha256(uid)`. The app sets it via `setObfuscatedAccountId` in `launchBillingFlow`.
  3. Checks the token isn't bound to another uid.
  4. Acknowledges if needed; unacknowledged purchases are auto-refunded after 3 days.
  5. Writes the entitlement.
- **`onPlayRtdn` (Pub/Sub):** de-dupes, re-reads `subscriptionsv2`, finds the uid through `purchaseTokens`, and rewrites the entitlement.
  - `linkedPurchaseToken` covers re-subscribe, upgrade and downgrade.
  - Voided notification → revoke.
- **`sweepVoided` (daily):** a backstop using the Voided Purchases API.
- **Mapping (entitled = `active`):**
  - ACTIVE and IN_GRACE_PERIOD → active.
  - CANCELED with expiry in the future → active until expiry.
  - ON_HOLD, PAUSED, EXPIRED, PENDING → not active.

### Grace and hold
- Grace (default on, length set per base plan; set 7 days): the user stays entitled and sees "payment issue, fix it in Google Play" with the deep link.
- Account hold (60 days minus grace): not entitled, with the same banner. Recovery is automatic through RTDN.

### Offline
- The app caches the entitlement (DataStore) and treats it as valid until `expiresAt + 72 h`.
- With no network and no cache, a fresh `queryPurchasesAsync` with an active, non-suspended purchase counts as entitled for 72 h while the server can't be reached.
- That trades a small root-device risk for never locking out a payer.

### Tests that a client can't grant itself Pro
**Rules emulator:**
- Alice `set /entitlements/alice {active:true}` → fail.
- Alice `set users/alice/entitlements` → fail, via `.validate: false`, defence in depth.
- Bob reads `/entitlements/alice` → fail.
- Alice reads her own → pass.
- `/purchaseTokens` and `/rtdnSeen`: any client read or write → fail.

**Functions emulator** (`firebase emulators:exec --only database,functions`), with the Play API stubbed:
- A forged token → 403 and no write.
- A token whose account id is Bob's, called by Alice → refused.
- A valid token → entitlement written.
- The same token from a second account → refused.

## Paywall placement and the free floor

### Flow
`Welcome → Question → Reflection → Picker → Deal → Plan ("your plan") → Account (create or sign in) → Paywall → Permissions → PhoneSettings → FirstSession`

- The paywall shows the disclosures Play requires: "7 days free, then S$44.98/year, renews automatically, cancel anytime in Google Play". Yearly is not shown as a monthly price.
- Two buttons (start the trial / monthly) and a quiet "restore purchase".
- It must not be dismissible into the full app (hard paywall).
- The existing waitlist (`Route.Pro`, `main/Pro.kt`) is replaced.

### Never paywalled
Whatever the subscription state:
- Calls, messages, settings and emergency: these are already unblockable (`Unblockable` / `SystemApps.unblockable`), and stay so.
- A running session always runs to its end, and **ending it or bailing out of it** always works.
- Account deletion (`Route.DeleteAccount`) and sign-out.
- The cancel link, the refund help link (Play's refund page), and "restore purchase".
- Turning things off: removing limits, pauses and schedules, and the app's own uninstall help.

### After the trial with no active subscription (decided 8: hard paywall)
- The app shows the paywall. It **cannot start new sessions, or add new limits, pauses or schedules**.
- A session that's already running always finishes. Ending it and bailing out always work.
- History stays readable.
- The never-paywalled list keeps working.
- **Decided (8a):** existing limits, pauses and schedules stop being enforced once the subscription lapses.
  - The user can still turn each one off.
  - They come back on resubscribing.
  - Reason: limits that keep enforcing with no way to change them would trap the user, and Play's policy wants no penalty for cancelling beyond losing the feature.

### Other paywall pieces
- **Restore:** on sign-in and on every app start, run `queryPurchasesAsync` and verify each token. "This Google Play purchase belongs to another Lock-In account" when it's bound elsewhere.
- **Manage/cancel:** Settings → subscription opens `https://play.google.com/store/account/subscriptions?sku=lockin_pro&package=com.lockin.android`.
- **Trial-ending reminder:** a local notification on day 5 of 7, scheduled from `expiresAt` when `state == trial`: "your free week ends on fri. it's s$44.98/yr after that, or cancel in google play." Honest, with no countdown pressure.

## Testers without paying
- Play Console → Settings → License testing: add every closed-test tester's Gmail.
- They get test cards (always approves, declines, slow).
  - Trial → 3 min.
  - Yearly renews every 30 min, up to 6 renewals.
  - Grace → 5 min, hold → 10 min.
- Play Billing Lab can reset the trial and change the country.
- **Anyone on the closed track who isn't a license tester pays real money**, so add all of them.
- The Function accepts `testPurchase` tokens. Mark them `source:"play", test:true` so they're excluded from revenue reports.

## Account requirement
- **Yes, sign-in is required before purchase.**
  - The entitlement is keyed by uid, the laptop reads the same node, and binding a token to a uid prevents account sharing.
  - It also makes cross-device "just work" after paying.
- **Placement:** after "your plan", before the paywall. The user has invested in the plan by then, and it's needed anyway.
  - Email verification can finish later; purchase only needs the uid.
  - **Email/password only for now** (decided 11): desktop has no Google sign-in. Add Google sign-in to both later.
- **Huawei without GMS** can't use Play Billing. Out of scope; say so on the store listing.

## Grandfathering existing Windows users
- A one-time admin script (`scripts/`, firebase-admin is already present, root `package.json:17`) writes `/entitlements/$uid = {active:true, state:"grandfathered", source:"grandfathered", platforms:["windows"], expiresAt: null}`.
- It covers every uid with `sessionHistory` before the cutoff date.
- Desktop never gates them.
- **Decided (2):** Windows only. On Android they see the `founder` offer.

## Firebase Blaze costs (monthly, rough)

### Assumptions per active user
- About 60 sessions a month.
- RTDB download is mostly the extension's whole-`users/$uid` listener. That's about 1–5 MB a month now, or about 0.3 MB after the extension listener fix.
- About 70 Function calls a month.
- Storage about 50 KB.

| Users | RTDB download | Functions | FCM / Auth / Pub/Sub | Total |
|---|---|---|---|---|
| 100 | ≤0.5 GB → free (10.8 GB/mo free) | 7k calls → free (2M free) | free | **$0** |
| 1,000 | 1–5 GB → free | 70k → free | free | **$0** |
| 10,000 | 10–50 GB → $0–40 (≈$0–5 after the extension fix) | 700k → free | free | **≈$0–40** |

- Storage stays under the free 1 GB until about 20k users.
- Play keeps 15% of subscription revenue: about S$38.23 of S$44.98 yearly in Singapore, before tax.
- **Budget:** budgets alert but don't cap.
  - Set alerts at S$5 / 20 / 50.
  - A hard cap (a function that unlinks billing) would also stop entitlement Functions, so paying users could lose access.
  - **Decided (10): alerts only** at S$5 / 20 / 50.

---

# Decisions (taken 2 Dec 2026)

1. **Sync transport:** the database is the source of truth. Desktop keeps its listener. Android gets an FCM high-priority wake-up from a Cloud Function, plus a listener while the app or guard is alive. **Yes.**
2. **Grandfathering:** Windows users keep what they have. On Android they get the `founder` offer. **Yes.**
3. **History:** Android writes `sessionHistory` + `history` (create-once keys), and every record is tagged with `device`. `androidSessionHistory` is kept for two releases. **Yes.**
4. **Bail-out:** one per account per day; the fuse shows on both devices. **Yes.**
5. **Desktop emergency disarm:** local to the laptop only. **Yes.**
6. **Simultaneous start:** a transaction; the second device joins the running session. **Yes.**
7. **Block list:** a services catalogue, built late as planned. **Yes.**
8. **CHANGED: hard paywall.** After the trial with no active subscription, Android shows the paywall and can't start new sessions, limits, pauses or schedules. Unchanged: a running session finishes, history stays readable, and the never-paywalled list keeps working (calls and emergency apps, ending or bailing out of a running session, account deletion, cancel/refund/manage links). **8a (decided):** after a lapse, existing limits, pauses and schedules stop being enforced, can still be turned off, and return on resubscribing.
9. **Trial:** 7 days, yearly only, first-time subscribers. **Yes.**
10. **Spend:** budget alerts at S$5 / 20 / 50, no automatic cap. **Yes.**
11. **Sign-in:** required before paying. Email/password only for now; Google sign-in comes later to both desktop and Android.
12. **Product ids:** `lockin_pro`, base plans `yearly` / `monthly`, offer `trial-7d`, plus `founder`. **Yes.**

**Prices:** S$44.98 a year (default) and S$7.98 a month; the regional table is under "Regional prices".

# Build order
1. Server foundation: `functions/` scaffold, emulators, new rules and tests (entitlements, sessionState, history create-once, devices). No user-visible change; tests prove no cross-user writes and no self-granted Pro.
2. Desktop small fixes (**branch `desktop-sync` off `master`**): serverTimeOffset, transaction start, extension listener narrowed. Safe on their own, and needed before the phone starts writing `sessionState`.
3. Android history into `sessionHistory` + `history`, plus backfill. Android minutes then show on the web.
4. Shared session, phone → laptop: Android writes `sessionState` + `focusActive`. The desktop and Web Guard already react.
5. Shared session, laptop → phone: FCM fan-out Function and Android FCM; desktop countdown adopts remote sessions; shared bail-out.
6. Billing backend: `verifyPlayPurchase`, `onPlayRtdn`, `sweepVoided`, grandfather script. Play Console products, RTDN and service account.
7. Android paywall: account step, paywall, restore, manage link, trial reminder, lapsed-state behaviour. License testers on the closed track.
8. Shared block list (services).
9. Later: limits across devices; desktop reads entitlements; HMS for phones without GMS.
