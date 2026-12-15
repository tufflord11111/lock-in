# Desktop 1.3.3: what Android 0.5 needs from the PC

Written 8 Dec 2026 for Android 0.5.0 (branch `sync-0.5`). Proposal only: no desktop, web or extension code is changed by
the Android work. Line numbers are at `release-1.3.2` (500b03f) unless a line says `desktop-sync` (4bf932a).

**Release order (DESIGN.md, decided 3 Dec):** desktop 1.3.3 ships before, or together with, Android 0.5. Never Android
0.5 first.

## What 1.3.2 does with a phone's session today

- **Sites lock, apps don't.** Web Guard 1.3.2 locks while `config/focusActive && now < sessionState.endTime`, with the
  phone's `blockedUrls` added (`apps/extension/sessionSites.js`), and holds a `guard:2` session to its end
  (`apps/extension/sessionHold.js`).
- **The app refuses it.** The listener passes the phone's session to Rust with `fromRemote: true`
  (`apps/web/src/hooks/useFocusSession.ts:265-310`). Rust then returns `RefuseRemoteArm` for a remote start and
  `IgnoreRemoteStop` for a remote stop (`apps/desktop/src-tauri/src/lib.rs:1380-1393`, handled at `:1425` and
  `:1433`). So the 1.3.2 app shows nothing and blocks no apps during a phone session.
- **The start isn't a transaction.** Start is a plain `update` (`useFocusSession.ts:565-590`), so a PC start can
  overwrite a running phone session, but only once that session is past `endTime − 120 s` (the rules' freeze).
- **No server time.** `endTime` uses the PC's clock (`useFocusSession.ts:578-588`).

The `desktop-sync` branch (20 commits, `852c173`..`4bf932a`) already fixes all of that:
- server time
- transaction start and join
- following another device's session in Rust and in the countdown
- one bail-out per account per day
- history tagged `device`
- a narrower Web Guard listener

It is not rebased on 1.3.2.

## Proposed 1.3.3

### 1. Rebase `desktop-sync` onto `release-1.3.2`
Take every `desktop-sync` commit from `852c173` to `4bf932a`. Conflicts to expect:
- `useFocusSession.ts`: the start at `:565-590` and the listener at `:265-310`.
- `lib.rs`: `enforcement_decision` at `:1380-1393`, and its tests at `:4176-4185`. 1.3.2's refusal of remote arms must give way to `desktop-sync`'s "follow a v2 session with an id".

Then run:
- the rules suites
- `cargo test`
- the web tests

### 2. Disarm recovery: say who switched the session off, and only switch off this PC's own
**Where:**
- `apps/web/src/hooks/useDisarmRecovery.ts:74`: `update(config, {focusActive:false})`
- `apps/web/src/hooks/useDisarmRecovery.ts:77`: `update(sessionState, {isActive:false})`
- The same two writes on `desktop-sync`, at `useDisarmRecovery.ts:90` and `:93`.

**The problem:**
- The write keeps the session's old `originDeviceId` and adds no `endReason`.
- On a phone session, that reads like the phone's own write. Phase B's origin check would drop it as the phone's echo.
- It also switches off another device's session, which DESIGN decision 5 says a desktop emergency disarm must not do.

**Change:**
1. Before writing, read `sessionState` once (`get`, with the same timeout the file already uses for IPC failures).
2. Only if `sessionState.originDeviceId === deviceId` (this PC's own session), or the session is no longer running (`isActive !== true` or `endTime <= serverNow`), write **one** update instead of the two at `:74` and `:77`:
   ```
   users/$uid/config/focusActive        = false
   users/$uid/sessionState/isActive     = false
   users/$uid/sessionState/originDeviceId = <this PC's deviceId>
   users/$uid/sessionState/endReason    = "disarmed"
   users/$uid/sessionState/endedAt      = serverTimestamp()
   ```
   The live rules (tag `rules-2026-12-03`) already accept every field: `endReason` is a string of 32 or fewer, and `endedAt` is a number no later than now + 24 h.
3. If another device's session is still running, write nothing to `sessionState` or `focusActive`. Log the disarm record (`:83-88`) and release the latch. That device's session then runs on; this PC stays disarmed, because the latch refuses re-arming until the next local start.
4. Keep the existing failure path: if the write fails, leave the latch armed.

**Note:** while a guarded session has more than 120 s left, the rules refuse both writes, even on 1.3.2. Today that leaves the latch armed until the session's end. After the change, only this PC's own session is written, so this only affects this PC.

**Android 0.5 already handles both shapes:**
- `{isActive:false}` with no `endReason` (1.3.2).
- `endReason:"disarmed"` (1.3.3).

In both cases the phone treats the write as `StoppedElsewhere`: it keeps blocking to its own end and says "Your PC stopped locking early. This phone stays locked until …". It owes no end write and keeps any bail-out on the phone. See `apps/android/.../cloud/SharedSession.kt` (`stoppedElsewhere`) and `MirrorRulesTest`.

**Tests to add (web, vitest):**
- Own session → one update with exactly the five paths above.
- Another device's live session → no write at all; the latch is still released.
- Expired session → the update is written.
- A failed write → the latch stays armed.

### 3. Reconcile and end paths keep their own id
`useFocusSession.ts:356-361` (reconcile) and `:457-468` (end) already write `originDeviceId: deviceId`. Add `endReason`
(`"completed"` or `"bailed-out"`) and `endedAt` there too, as `desktop-sync` does. Android reads `endReason` to tell
a real end from a disarm.

### 4. Server-side: the wake-up Function
`onSessionStateWritten` (`functions/src/sessionWake.ts`, region `asia-southeast1`, see `functions/DEPLOY.md`) is **not
deployed**: `firebase functions:list` on 8 Dec 2026 reports no functions. Without it, a PC start reaches a phone whose
app is closed only when one of these happens:
- the app opens
- the phone boots
- a schedule alarm fires
- the watcher ticks (only while limits or pauses keep it alive)

Deploying it is a separate decision. It needs the Blaze plan's Functions, and the user's OK.

## Not in 1.3.3
- The services catalogue (shared block list).
- Desktop billing.
