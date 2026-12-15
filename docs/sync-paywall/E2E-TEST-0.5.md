# Android 0.5 ↔ PC: end-to-end test plan

For Android 0.5.0 (5), debug build (`com.lockin.android.debug`) from `sync-0.5`, on a real phone. On the PC: a
`build:dev` desktop build with Web Guard. Use **the test account only**, signed in on both. The tester does every
sign-in; nobody types a password for them.

**What to expect from each PC build:**
- **Desktop 1.3.2:** only the PC's **sites** lock for a phone session (Web Guard). The PC app refuses remote sessions (`RefuseRemoteArm`).
- **Desktop 1.3.3** (see `DESKTOP-1.3.3-PROPOSAL.md`): its apps lock too, and its countdown shows the phone's session.

**What to expect on the phone:** with the app closed, the phone only wakes for a PC start if the Cloud Function `onSessionStateWritten` is deployed. On 8 Dec 2026 it was **not** deployed. Without it, test 5 shows the phone catching up on app open, not right away.

## Before you start
1. **Phone:**
   - Install the debug APK (only when the tester says so).
   - Grant usage access and "display over other apps".
   - Battery: no restriction for Lock-In (Huawei: App launch → manage manually).
   - Sign in to the test account.
2. **PC:**
   - Open the dev desktop build and sign in to the same test account.
   - Web Guard: signed in to the same account.
3. **Phone, Focus tab:** under Start it says "Also locks your PC when it's online". Sign out → the line is gone. Sign back in.
4. **Keep a log tail running:**
   ```
   adb logcat -s LOCKIN
   ```
   Each step below says which line to look for.

## 1. Start on the PC → the phone locks
1. On the PC, start a 25-minute session.
2. **Phone** (app open or in the background), within ~5 s:
   - The session screen comes up with "Started on your PC. It ends here at the same time."
   - The bar over the tabs: "Locked in from your PC · 24:5x left · …"
   - The notification: "Locked in from your PC until <PC end time>".
   - The widget: "Locked in from your PC".
   - Log: `listener: follow <id> started=true`.
3. Open a blocked app: the block screen comes up.
4. Plan → Blocked apps: adding works; taking one off says "available after this session".
5. Both devices end at the same minute (±1 min).
6. History: the phone writes nothing for this session (the PC started it). PC history: one record.

## 2. Start on the phone → the PC locks
1. On the phone, Focus → Start (25 min). Log: `shared start <id>: Started`.
2. **PC**, within ~3 s:
   - Web Guard blocks the phone's sites: the default list, plus the sites the phone's apps stand for (e.g. youtube.com).
   - 1.3.3 only: the PC's apps lock too, and the countdown shows the phone's session.
3. Start on the PC during it:
   - 1.3.3: it joins and says so.
   - 1.3.2: the rules refuse the overwrite until the last 2 minutes.
4. At the end, the phone writes the end: log `shared end written for <id>: completed`. Then Web Guard lifts.
5. History: one `sessionHistory/android-…` record tagged `device:"android"`, and `history/<today>` goes up once.

## 3. Bail out on each side
1. **Phone bails out of a shared session:**
   - Before the hold: "This bail-out can't be taken back, and it uses today's one on all your devices."
   - The fuse screen has no "keep going".
   - 1.3.3 PC: shows the fuse. Both stand down 5 minutes later.
   - The phone writes the end: `bailed-out`.
2. **Next day, PC bails out of a shared session** (1.3.3):
   - The phone's fuse screen says "Your other device started this bail-out. It ends on both at the same time."
   - The phone stands down when the fuse burns. Log: `the fuse burned down elsewhere, standing down`.
3. **One per account per day:** after either bail-out, holding to bail out on the other device that day (in a later session) shows "You've used today's bail-out. This one runs to the end."
4. **A 1.3.2 PC's own session (no `v:2`):** the phone's bail-out stays on the phone (it still has "keep going"), and the PC keeps its lock.

## 4. Phone offline, then back online
1. **Offline start on the phone:**
   - Phone in flight mode. Start 25 min: it locks at once.
   - The PC sees nothing.
   - Back online within the session: the start goes through (log `Started`, or `Join` if the PC started one meanwhile), and the PC locks.
2. **Session that ends while offline:**
   - Start 25 min offline, and stay offline past its end.
   - Back online: nothing reaches the PC (log `TooLate`).
   - History still uploads once.
3. **PC start while the phone is offline:**
   - Back online with more than a minute left: the phone follows with the time that's left.
   - Back online after the end: nothing happens.
4. **Signed out mid-session:** the running session keeps going to its end.

## 5. App closed on the phone
1. Swipe the app away; no session is running. Start on the PC.
   - **With the Function deployed:** the phone locks within ~5 s (log `push: follow …`).
   - **Without it (today):**
     - Nothing happens until the app opens, the phone reboots, a schedule fires, or the limits watcher ticks (at most every 5 min while limits or pauses are set).
     - Then the phone follows with the time left.
2. Force-stop the app mid-session (Settings → Force stop), then open it: it rejoins the account's session as a follower, to the same end.

## 6. PC emergency disarm during a phone session
1. Phone starts a session; on the PC, use the emergency disarm, then quit and relaunch the PC app.
2. **More than 2 minutes left:**
   - The rules refuse the PC's recovery writes (log on the PC: `latch left ARMED`).
   - Web Guard keeps locking. The phone keeps locking.
3. **In the last 2 minutes:**
   - 1.3.2's recovery switches off the account's session (`isActive:false`, the phone's `originDeviceId` kept).
   - The phone keeps blocking and says "Your PC stopped locking early. This phone stays locked until …".
   - Log: `switched off on the account by another device`.
   - The phone writes no end for it.
4. **1.3.3 (proposal):** the PC leaves the phone's session alone, and only clears its own.

## 7. Update mid-session
1. Install 0.4.0, start a session (once local, once followed from the PC), then install the 0.5.0 debug APK over it.
2. Within a few seconds the blocking notification is back, with the same end. A followed session still says "Locked in from your PC".
3. Log: `update start started=true`, then `reconcile trigger=update ... armed=true`.
4. On Android 11-13, also check the update's exit record (`adb shell dumpsys activity exit-info com.lockin.android.debug`): its description must contain `replace pkg`. If it says something else, the update reads as a force stop and breaks the session. That's a bug to report.

## Pass criteria
- Nothing ever ends early on the phone because of a remote write. Only the phone's own end, its bail-out, or a shared fuse burning down ends a session.
- A session counts once in history.
- No PC start overwrites a running phone session (1.3.3), and no write lands outside `sessionState`, `config/focusActive`, `devices/<this phone>`, `sessionHistory/<id>` and `history/<date>`.
