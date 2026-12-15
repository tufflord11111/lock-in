# Sync spec: phone and laptop

Version 1, 14 December 2026. The one contract both apps follow. The phone side is in this repo (branch `onboarding-v2`);
the laptop side is still to do (last section). Background: SYNC_AUDIT.md. Rules: `database.rules.json`, the same file as
`docs/sync/database.rules.merged.json`, **not deployed yet**.

Paths are under `users/{uid}/` unless they start with `/`. Times are **server time** in ms (this device's clock +
`.info/serverTimeOffset`). `deviceId`: the phone's is `android-{uuid}`, the laptop's is its `lockin_device_id`; at most
64 characters. `platform`: `android`, `windows` or `web`. A "day" is this device's own calendar day.

## 1. Session history: `sessionHistory/{key}`

Written once, never changed, by the device that **started** the session. A device that followed it writes nothing.

| Field | Shape | |
|---|---|---|
| `sessionId` | text ≤ 64 | `sessionState.id` when the session was shared, else the key |
| `deviceId` | text ≤ 64 | **new**: who started it |
| `device` | platform | |
| `kind` | `manual` \| `scheduled` | **new**: as in `sessionState.kind` |
| `schedule` | `night` \| `morning` \| `focus` \| `me` \| `own` | **new**, only with `scheduled`: which one. Shown as Night lock, Morning lock, Focus time, Me time, Your schedule |
| `minutes` | whole number | counted minutes, to the nearest one (9:57 is 10), nothing under a full minute; 0 for a break |
| `timestamp` | server ms | when it **ended** |
| `status` | `completed` \| `aborted` \| `bailed-out` | `bailed-out` also has `bailedOut: true` |
| `objective` | text ≤ 500 | the phone writes "" |

- Keys stay as they are: `android-{ms}`, `session-{ms}`.
- Records from before this spec have no `deviceId` or `kind`, and can't get them. With no `kind`,
  read a record as `scheduled` if its `device` is `android` and it ran as a row in `schedules` does, on that row's day: its start
  (`timestamp` − `minutes`) is within the row's times, and either `minutes` is within 3 of the row's length (a sleeping
  phone records its end late), or it also ended within them with its start within 3 minutes of the row's, or with
  its end within 3 minutes of the row's and at least 4 `minutes`.
  Anything else is `manual`. Keep the answer, so changing a schedule later doesn't change a past week.
- `history/{YYYY-MM-DD}` (+minutes, in the same update) is still written, for desktop 1.3.x. **Nothing new reads it.**

## 2. Weekly locked-in time: one calculation

**Only sessions the user starts count as focus time.** A `scheduled` session (night lock, focus time, me time, any
schedule) locks every device and stays in history, but adds nothing to: the weekly time, `pack`, the weekly goal, the
streak, or "Locked in now". A 10:30 pm–7 am night lock adds 0. It gets its own line instead (below).

Every screen that says "this week" or "last week" uses this and nothing else (phone: You, recap, widget, Pack).

1. Take `sessionHistory`. Two records with the same `sessionId` count once, the one with more minutes.
2. Add this device's own finished sessions that aren't up yet, in whole minutes (each session to the nearest one). A session it followed
   counts until the starter's record arrives, which then replaces it.
3. Leave out `kind: "scheduled"`.
4. Keep those whose `timestamp` falls from Monday 00:00 up to now, this device's calendar. An overnight session counts
   whole on the day it ends.
5. Add up `minutes`.

**The schedules' own line**, for the week on You and for last week in the recap, one per `schedule` value that ran:
`Night lock kept: 6 of 7 nights`. Out of the scheduled sessions in the history for that week (a night that never started
isn't in it); kept = `status` isn't `bailed-out`. The unit is nights for `night`, times for `own`, days for the rest;
one of them is "1 of 1 night".

Signed out: only step 2. A device in another time zone can put a session near midnight in another day or week.
Read the last 400 days: `orderByChild("timestamp").startAt(now - 400 days)`.

## 3. Streak

Days in a row with at least one **completed** session the user started (`kind` isn't `scheduled`) on **any** device, from the same list as section 2. It ends today,
or yesterday while today has none yet. Breaks and stopped sessions don't count, whatever their minutes. Never stored.

## 4. Schedules: `schedules/{id}`

| Field | Shape |
|---|---|
| `days` | digits 1 (Monday) to 7 (Sunday), in order: `"12345"` |
| `startMin`, `endMin` | whole minutes after local midnight, 0–1439; `endMin` ≤ `startMin` runs past midnight |
| `enabled` | true \| false |
| `deviceId` | the phone it runs on |
| `updatedAt` | server timestamp |

- `{id}` is `{last 8 characters of deviceId}-{the phone's own id}`, so two phones never share one.
- **Now:** the phone writes and deletes its own rows, and puts them back if anything else changes them. Without Pro, and
  on sign-out, it takes them down (they don't run). The laptop **only reads**.
- **Later:** the laptop edits. The phone has to learn to read them first; until then don't write here.
- The row doesn't start anything. The phone starts the session, and it arrives as a normal `sessionState`
  with `kind: "scheduled"`.

## 5. Presence: `presence/{deviceId}`

`{ state: "locked-in" | "online" | "offline", lastChanged }`. Each device writes **only its own row**, and only about itself.
For `locked-in`, `lastChanged` is when the session started. **A `scheduled` session is never `locked-in`**, on the device that
started it or on one that follows it (`sessionState.kind`): the laptop says `online`, the phone nothing. Friends read the whole node, so nothing else may go in it.

**Combining** (the same for every reader), from all rows plus the old `presence/state` + `presence/lastChanged`, which
counts as one more row:
1. Any row `locked-in`, less than 24 hours old → **locked in**, since the earliest of them.
2. Else any row `online` → **online**.
3. Else **offline**.

**After a reconnect** say what's true now, not "online": on `.info/connected` = true, first register
`onDisconnect(presence/{deviceId})` → `offline`, then write `locked-in` with the session's own start if one that isn't `scheduled` is running here,
else `online`. If anything wipes your row while you're connected, write it again.

The phone writes only `locked-in` and `offline`, only once it has a friend, and registers no `onDisconnect`: its
connection drops in the background while the session goes on.

## 6. Pack board: `pack`

`{ week: "2026-12-14", minutes: 75 }`. `week` is the Monday; `minutes` is section 2's total, from the server's records
only. The node exists only while sharing is on: the switch is **off until turned on**, for the whole account. Turning it
off deletes the node.

- Accepting a request: your entry and their request's removal in one update, then a request back to them
  (`friendRequests/{them}/{you}`). A Pack listens to its requests live: one from someone already a friend means "added you
  back", so it asks for their presence and `pack` again at once and deletes the request. Older apps send none, so while the
  Pack is on screen a refused friend is also asked for every 2 seconds.
- Board: you and the friends whose `pack` you can read, by minutes. Another week's node counts as 0. Equal minutes share a place.
- Both devices may write it. Write when **your own total or the week changes**, never because `pack` changed: two devices
  in different time zones would otherwise correct each other for ever.
- Friends read `public/userName`, `presence` and `pack`. Never history, apps, schedules or settings.

## 7. Shared settings

| Path | Shape | Missing means |
|---|---|---|
| `config/weeklyGoal` | 3, 5 or 7: completed sessions a week that the user started, any device | no goal |
| `config/weeklyGoalNext` | `{goal: 3 \| 5 \| 7 \| 0, from: "2026-12-21"}`: a lower goal waiting (0 is None), and the Monday it starts, as a local date | nothing waits |
| `config/companion/enabled` | true \| false, written together with `companion/v: 1` | on |

Each device remembers the last value both sides agreed on. Changed here since → write it. Changed there → take it. First
time on an account → the account's value wins; if it has none, write yours. Everything else in settings stays on its device.

**Changing the weekly goal.** Raising it (or setting one where there was none) counts at once: write `weeklyGoal` and
delete `weeklyGoalNext` in the same update. Lowering it, or None, waits for next Monday: leave `weeklyGoal` as it is
and write `weeklyGoalNext` with the new goal and that Monday's date. Picking the goal in place again deletes
`weeklyGoalNext`. Until `from`, every device counts and shows `weeklyGoal` ("Goal 5 · drops to 3 from Mon"). From that
date on (the device's local date), every device counts the waiting goal, and the first to notice writes it to
`weeklyGoal` (or deletes it, for 0) and deletes `weeklyGoalNext`, in one update; doing it twice gives the same result.
The goal and its waiting change are one setting for the rule above. A `weeklyGoal` changed by an app that leaves
`weeklyGoalNext` alone (desktop 1.3.x knows nothing of it) replaces the waiting change too.

## 8. Pro, and following

- `/entitlements/{uid}` and `/config/paywall/enabled`: the server writes, both apps read. Pro = `active: true`.
- **Without Pro** (the paywall is on and the account isn't entitled) a device neither sends its sessions to
  `sessionState` nor follows another device's. The same rule on both. A session already running finishes.
- Paywall off: everyone follows.
- Always free: history, streak, presence, the Pack, settings.

## Not shared

The laptop's to-dos (decided 14 December 2026), blocked-app lists, limits, sounds, lock mode.

## What the laptop has to do

1. **History:** add `deviceId` and `kind` to each `sessionHistory` record. Cut `objective` to 500 characters before writing.
2. **Week:** section 2 for the Dashboard chart and Progress (Monday to now), from `sessionHistory`, not `history`.
   Leave `scheduled` sessions out, and show the "kept" lines.
3. **Streak:** section 3, in both `Dashboard.tsx` and `useLockInStats.ts`.
4. **Presence:** `usePresence.ts` writes `presence/{deviceId}` and deletes the old `presence/state` and
   `presence/lastChanged`. Reconnect as in section 5. A followed session is `locked-in` too, unless it is `scheduled`. `ThePack.tsx` combines rows.
   Friends still on desktop 1.3.x read only the old fields, so they will see this account as offline.
5. **Pack:** the `pack` board with the opt-in switch. Stop reading `/leaderboard/all_time`. Add Remove friend.
6. **Schedules:** show `schedules` read-only.
7. **Settings:** `config/weeklyGoal`, by section 7's rule. `config/companion` already works as it is.
8. **Free rule:** the `sessionState` listener in `useFocusSession.ts` must not arm this PC when `startGate` isn't `open`.
   It must still disarm, show and finish a session that is already running here.
9. **Rules:** copy `docs/sync/database.rules.merged.json` over `database.rules.json` byte for byte, and copy
   `apps/firebase-rules-tests/sync-spec.test.cjs`. Run every rules suite.
10. **Tests:** the shared cases in "Test cases" below.

## Test cases both apps should pass

| Case | Answer |
|---|---|
| This week: phone 25 + laptop 50 completed | 75 min, 2 sessions |
| Night lock 10:30 pm–7 am (`scheduled`, 510 min) + phone 25 | 25 min, 1 session; "Night lock kept: 1 of 1 night" |
| Only a completed night lock, every day | 0 min, no streak, goal 0 |
| 7 night locks, one ended with a break | "Night lock kept: 6 of 7 nights" |
| Phone in a night lock, the laptop following it | not locked in; online |
| The phone followed the laptop's 50 | 50 min once, 1 session |
| Laptop break (0 min) + phone aborted at 12 min | 12 min, no streak day |
| Completed Sat on the phone, Sun on the laptop, nothing yet today (Mon) | 2-day streak |
| Phone locked in + laptop online | locked in, since the phone's start |
| Phone offline + laptop online | online |
| Phone `locked-in` 25 hours old + laptop offline | offline |
