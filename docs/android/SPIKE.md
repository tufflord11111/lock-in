# Android spike, part 1: emulator results

Run 2026-11-03 on branch `android-spike`, against `docs/android/PHASE0_MEMO.md` (the memo is untracked on master, so it is not on this branch).

**Result:** the mechanism works on a stock Pixel API 35 emulator. UsageStats polling plus the overlay covers a blocked app in under about a second, and survived Doze, App Standby, battery saver and 10 minutes screen-off. Part 1 found three gaps where a session stopped being enforced and nothing recorded it. Part 1b closes all three with a saved heartbeat and adds a boot restart. Part 1c changes the rule so a reboot resumes the session and leaves the off-time uncredited (see "Part 1c"). None of this says anything yet about Xiaomi's battery killer or real CPU sleep.

## Setup

| Item | Version |
|---|---|
| Android Studio | 2026.2.2.8 (winget `Google.AndroidStudio`), bundled JDK 25.0.4 |
| SDK location | `%LOCALAPPDATA%\Android\Sdk` (ANDROID_HOME and PATH not set; `scripts/build.mjs` finds it) |
| cmdline-tools | 19.0 |
| platform-tools / adb | 37.0.1 / 1.0.41 |
| emulator | 37.2.13 |
| Platform / build-tools | android-36 rev 2 / 36.0.0 |
| System images | `android-35;google_apis;x86_64` r9, `android-36;google_apis;x86_64` r7 |
| AVDs | `Pixel_API_35` (pixel_8), `Pixel_Tablet_API_36` (pixel_tablet) |
| Gradle / AGP / Kotlin | 9.8.2 / 9.4.1 (built-in Kotlin) / 2.4.21 |
| Compose BOM and AndroidX | BOM 2025.10.00, core 1.17.0, activity 1.11.0, lifecycle 2.9.4, datastore 1.1.7, coroutines 1.11.0 |

**Acceleration:** `emulator -accel-check` reports `WHPX(10.0.26200) is installed and usable`. No admin action or Windows feature change was needed.

**Things that differ from what you might assume:**
- **Libraries are pinned on purpose.** Current AndroidX (core 1.19, and others) requires compileSdk 37. The decision was compile/target 36, so I pinned older versions rather than raise it.
- **JDK 25 forces a recent Gradle.** Gradle 8.14 can't run on it.
- **Root `package.json` changed.** It's outside `apps/android` and `docs/android`, but a root `pnpm android:build` script can't live anywhere else. That one line is the only change outside those folders. `.gitignore` entries went in `apps/android/.gitignore`.
- **No Calculator on this image.** `Clock` (`com.google.android.deskclock`) stood in for it.
- **The tablet AVD was only used for the Android 16 boot drills in part 1b.** Landscape and tablet layout are still unchecked.

## What was built

`apps/android` (`com.lockin.android`, min 26, compile/target 36):
- Onboarding, with one sentence per permission and the buttons from the brief.
- A blocklist picker from the MAIN/LAUNCHER query.
- A `specialUse` foreground service polling `queryEvents(now-2000, now)` every second.
- A `TYPE_APPLICATION_OVERLAY` block screen.
- 25-minute and 2-minute DEV sessions, with the deadline in DataStore.
- Force-stop detection through `ApplicationExitInfo`.

Beyond the brief: `onResume` re-runs the session check (see finding 1), and a log line reports when battery use is Restricted.

## Latency: 20 switches

Pixel API 35, 10 launches each of Chrome and Clock, with a return to the launcher between each. Measured in-app, tag `LOCKIN`.

| Measure | Min | Median | 95th | Max |
|---|---|---|---|---|
| Detection (event timestamp to poll) | 32 ms | **320 ms** | **936 ms** | 955 ms |
| Overlay shown (event timestamp to `addView` returned) | 59 ms | 386 ms | 973 ms | 1000 ms |

**How to read this:**
- All 20 were detected and covered, and all 20 returns hid the overlay.
- The worst case is about the poll interval. The polling is the limit, not UsageStats: events were already readable within tens of milliseconds.
- So the blocked app is visible for up to about 1 s. Polling faster is the only way to shorten that.
- These are not 20 independent samples of the poll phase. The script switched on a fixed cadence, which is why Chrome (median 248 ms) and Clock (median 780 ms) differ. Expect a real median nearer 500 ms.
- The switches were `am start` commands, not taps. The overlay timing ends when `addView` returns, not at the first drawn frame.
- The emulator ran headless with software GPU.

```
06:42:06.117 I LOCKIN: detect pkg=com.android.chrome blocked=true eventTs=1793688125957 pollTs=1793688126115 latencyMs=158
06:42:06.157 I LOCKIN: overlay shown pkg=com.android.chrome totalMs=200
06:42:10.152 I LOCKIN: overlay hidden pkg=com.google.android.apps.nexuslauncher
```

## Drills

Each one was run during a live session, with blocked apps launched during the drill unless noted. This table is the part 1 result; the last three failures are re-run under "Part 1b".

| Drill | Service stays foreground? | Still blocks? | Blocked-app latency (ms) |
|---|---|---|---|
| Doze: `force-idle` (state confirmed IDLE) | Yes | Yes | 130–745 (6) |
| Doze: `deviceidle step` to IDLE, screen off 90 s | Not checked directly | Yes, after wake | 487, 764 |
| `am set-inactive true` | Yes | Yes | 228–788 (4) |
| Bucket `rare`, then `restricted` (confirmed 40, 45) | Yes | Yes | 56–705 (4) |
| Battery saver (`low_power 1`), clean re-run | Yes, including after 45 s idle | Yes | Blocked 4 of 4; latency not extracted |
| Screen off 10 min, unplugged, clean run | Yes, at all 20 checks | Yes, on wake | Heartbeat every minute, no poll gap |
| `kill -9` the process | Restarts in about 2 s (START_STICKY) | Yes | 723 |
| `am force-stop` | Dead, as expected | **No** | Recorded broken on next launch, not resumed |
| `cmd activity stop-app` (Task Manager Stop) | Dead, as expected | **No** | Recorded broken on next launch, not resumed |
| Reboot | **Not running after boot** | **No, until the app is opened** | See finding 2 |
| **`RUN_ANY_IN_BACKGROUND ignore`** | **Stopped at once** | **No** | See finding 1 |
| 25-min and DEV 2-min completion | Ends on time, notification removed | Chrome free afterwards | |

Also confirmed:
- **Overlay input:** Back and touches are absorbed; "Go home" works.
- **Onboarding buttons:** from an ungranted state, each opens the right screen (`UsageAccessSettingsActivity`, the overlay settings page, the notification prompt). "Allow" on the notification prompt updates the row.
- **Memo's UNVERIFIED adb grants:** `appops set GET_USAGE_STATS allow` and `SYSTEM_ALERT_WINDOW allow` both work here, and the app's checks agree.
- **Package visibility:** with `pm log-visibility` on, no BLOCKED lines for Chrome or Clock, and non-launcher packages such as `healthconnect.controller` are BLOCKED. So `<queries>` gives what the picker needs.
- **Manifest:** in part 1 the built APK held exactly the five requested permissions, plus AndroidX's own `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`. Part 1b adds `RECEIVE_BOOT_COMPLETED`. No QUERY_ALL_PACKAGES.

**Exit records:** both user stops give reason 10:
```
exit ts=1793689247032 reason=10 desc=[FORCE STOP] stop com.lockin.android due to from pid 6696
exit ts=1793689292727 reason=10 desc=[STOP APP] fully stop com.lockin.android/0 by user request
W LOCKIN: session BROKEN by user stop at 1793689247032 (started 1793688119964, deadline 1793689619964)
```

## Part 1d: the clock can't end a session

**The rule now:** moving the clock forward past the deadline does nothing. The session keeps running to its real end and credits only real minutes.

- **Session time** (deadline, credit, heartbeat gaps, the boot wait) now runs on `SystemClock.elapsedRealtime()`, tied to `boot_count`.
- **Across a reboot** that clock restarts, so the session stores what's left and sets a new deadline in the new boot.
- **Wall time** is left in two places: off-time across a reboot (nothing else survives one) and UsageStats queries (its events are stamped with it). Part 1e took exit records off it.
- **Credit** is always `elapsedRealtime` the session actually ran.

### The drill

Android 15, DEV 2-minute session. About 21 s in, the clock moved forward 1 hour, well past the deadline.

| Check | Result |
|---|---|
| Right after the jump | Service still foreground, process unchanged |
| Chrome opened after the jump | Covered |
| The app's own countdown at +32 s | `1:23 left` |
| Session end | At the real 120 s, not at the jump |
| Credit | `120000` ms, `complete` |

```
13:35:37.417 I LOCKIN: session start durationMs=120000 deadline=279462
14:36:02.997 I LOCKIN: overlay shown pkg=com.android.chrome totalMs=1034
14:37:36.715 I LOCKIN: session ENDED: 1793716656706|120000|0|complete
```

The logged times show the 1-hour jump. Elapsed time from start to end was 120 s.

### Tests and re-runs

`GapRulesTest.kt` now has 28 tests, all passing, including these clock cases: past the deadline, a dead process, a real gap under a moved clock, and a jump combined with a reboot.

This change touched all the session timing, so I re-ran these on the final build (Android 15 only):

| Drill | Result |
|---|---|
| Restricted, 240 s | Broken, `185187` ms, `restricted` |
| Force-stop with the process dead, 135 s | Broken, `147619` ms, `killed` |
| Power off and on, 25-min session | Resumed, `109633` ms, `reboot-resumed`, Chrome covered |
| Power off and on, then the app's countdown | `21:36 left`, matching the log |
| Deadline passed while off | Ended, `30886` credited, `89114` uncredited, `reboot-ended` |

Not re-run on this build: Android 16, a PIN reboot, Restricted plus reboot, and BOOT_COMPLETED never arriving. Unit tests cover their rules.

### How this compares with desktop

From the code on master, not from running desktop:
- **Credit: same.** `awake_in_gap` in `lib.rs` gives a forward jump zero credit.
- **Ending: Android goes further.** Desktop's deadline is still wall-clock, so a forward jump ends the session early, with no credit for the jump (`BailOut.tsx:46`). `docs/day-plan/PHASE_A.md` plans to change that. Android keeps blocking to the real end.
- **Sleep: different.** Desktop gives no credit while the PC sleeps. `elapsedRealtime` keeps counting during sleep, so a locked phone earns credit. That seems right for a phone, where locked is the goal, but it's a real difference between the two.

### What's still open

- **A jump while the phone is off still affects the session,** because the clock is the only measure of off-time. Forward: it ends early or resumes with less time left, but credit stays at real minutes (unit tested). The uncredited number in that record can be wrong. Back: off-time counts as zero, so the session blocks for longer but earns nothing extra.
- **The notification's "Session ends at" time** is worked out once when the service starts, so it's wrong after a clock change. The session itself is unaffected.

## Part 1e: moving the clock back can't stop blocking

**The bug was real.** On the part 1d build (Android 15), with the clock moved back 1 hour, Chrome opened uncovered. There was no `detect` line in the log, the service was still foreground, and UsageStats was reporting the event. The poller ignored any event older than the newest it had seen, and after the move every new event looked older. Blocking would have stayed off until the clock caught up.

**The fix:** the poller no longer remembers event times. Each poll takes the newest resume in its 2-second window. Seeing the same event twice changes nothing, because `overlay.show` does nothing new if the overlay is already up.

| Drill (DEV 2-minute session) | Result |
|---|---|
| Android 15, clock back 1 h, open Chrome twice | Covered both times, `totalMs` 289 and 555 |
| Android 15, back 10 s more | Covered, `totalMs` 345 |
| Android 15, forward 2 h | Covered, `totalMs` 156 |
| Android 15, all of the above, session end | `120000` ms, `complete`, 121 s by the host's clock. Chrome free afterwards |
| Android 15, tap "Go home" just after the overlay appears, 3 times | Launcher in front, overlay stays hidden |
| Android 16, clock back 1 h | Covered, `totalMs` 446. Ended `120000` ms, `complete` |

No new unit test: the fix removes state from the poller, which needs real UsageStats, so the drills are the check. The 28 existing tests still pass. The other drills from part 1d were not re-run, as only the poller's event check changed.

Not checked: a jump within about a second of the app opening. The event is stamped on the old clock and falls outside the new window, so it could be missed until the next app change. It would take a clock change at the same moment as opening the app.

### A force stop after moving the clock back

**This bug was real too.** On the build above (Android 15): clock back 1 hour, force stop, reopen after about 4 s. No exit was logged and no break was recorded, so the session stayed armed. Without the clock change, the same stop breaks as `killed`. Exit records are stamped with wall time, and `Session.reconcile` skipped any older than the last check or the session's start, which a new record now was.

**The fix:** exit records are tracked by id (`pid|timestamp`), and a new id means new. `Session.start` marks everything already in the history as seen, so an older stop can't count against a new session. All records are now read, not the newest 10, because Android sorts by stamp and a record made after moving the clock back sorts last. This also closes forward, force stop, then back, which the old end-time check would have missed.

**A false break the drills caught.** My first version kept only the ids currently in the history. Android keeps 16 records, and on the emulator a power-off brought back an older copy of the history, including records it had already dropped. Those looked new, so a clean power-off broke as `killed` (`82584` ms, from a stop about 21 hours earlier). Seen ids now outlive the records, up to the newest 64.

| Drill (final build) | Result |
|---|---|
| Android 15, no clock change, force stop, reopen | Broken, `7225` ms, `killed` |
| Android 15, back 1 h, force stop, reopen | Broken, `11495` ms, `killed` |
| Android 15, forward 1 h, force stop, back 1 h, reopen | Broken, `13025` ms, `killed` |
| Android 15, stop outside a session, then a full session with a back jump | No false break, `120000` ms, `complete` |
| Android 15, history trimmed so old stops are dropped, then power off and on | Dropped `STOP APP` record came back, session still `reboot-resumed`, `76375` ms, Chrome covered |
| Android 16, back 1 h, force stop, reopen | Broken, `11872` ms, `killed` |

On the earlier version, before seen ids outlived the records, a full history with the clock back 2 days also broke correctly (`11346` ms, `killed`), even though the new record had the oldest stamp of the 16. That drill wasn't repeated on the final build. `GapRulesTest.kt` now has 35 tests, all passing.

### What's still open

- **One unexplained reading.** In the stop-outside-a-session drill, Chrome was still in focus 3 s after opening, before any clock change. The session's logs went with the emulator, so I can't say whether it was slow or missed. The same sequence then ran 4 times with timing, and Chrome was covered in about 1.3 s each time. A missed detection isn't ruled out.
- **A force stop just before a reboot may go unrecorded.** After a power-off, the emulator's history had lost its newest records. If that happens on a real phone, the stop can't be seen and the gap is treated as a reboot: off-time uncredited, blocking back. Not drilled. Worth checking on the Redmi.
- **A false break is still possible after a very long history:** a dropped user stop outside the newest 64 seen ids that came back at a reboot would look new. That would take more than 48 further exits before a reboot brought it back.

## Part 1f: a hand-set clock can't end a session at a reboot

**The hole:** off-time across a reboot is `nowWall - heartbeatWall`, and the heartbeat is saved only every 30 s. Two ways to end a session early with a record that looks normal (`reboot-ended`):
- set the clock 10 h ahead mid-session, then reboot within 30 s;
- reboot, then set the clock ahead before the boot reconcile runs (about 16 to 20 s after unlock).

Credit was never inflated, but enforcement stopped and the record didn't say why.

**What changed:**
- **Heartbeat on a clock jump.** Each poll compares how far the clock moved with how far `elapsedRealtime` moved (`clockJumpMs` and `isClockJump` in `GapRules.kt`). Past 60 s either way, the poller logs `clock jump <signed ms>` and saves the heartbeat at once. A reboot after that measures off-time from the moved clock, so the jump counts for nothing.
- **A hand-set clock at a reboot is a break.** The boot reconcile reads `Settings.Global.AUTO_TIME`. If the off-time would end the session and automatic time is off, the session is recorded as BROKEN `reboot-clock-suspect`, with the credit it had at its last heartbeat in the record. With automatic time on, nothing changes: `reboot-ended`.
- **Back jumps are unchanged.** With no new heartbeat, off-time can't go below 0, so the session resumes with all the time it had left. After a jump-triggered heartbeat, real off-time is subtracted.
- **The saved session** after a reconcile now comes from a pure `nextSession`, so a test can check that a forward jump leaves the saved deadline alone.

**Tests:** 8 new, 43 in all, all passing. They are named after what they check: a forward jump of 490 min leaves the saved deadline and the credit alone; a hand-set clock that ends the session at a reboot is a break; the same with automatic time on ends as before; a jump that re-anchored the heartbeat counts only real off-time; a back jump of 1 h then a reboot; and three threshold cases (under a minute, over a minute either way, and sleep).

### Drills (Android 15)

| Drill | Result |
|---|---|
| D1: automatic time off, clock +10 h mid-session, power off about 5 s later | `clock jump` logged, heartbeat saved at the moved time. After boot, `reboot-resumed` with 0 off-time and Chrome covered. Not `reboot-ended` |
| D3: automatic time on, power off and on | `reboot-resumed`, `81758` ms off, Chrome covered |
| D2: automatic time off, power off and on, clock +10 h the moment `sys.boot_completed` was 1 | BROKEN `reboot-clock-suspect`, off-time read as `36101069` ms, credit `62475` ms |

```
D1  18:01:29.426 W LOCKIN : clock jump 35999579
    08:02:35.739 W LOCKIN : session RESUMED on boot: 1794211355695|0|reboot-resumed|heartbeat 1794247289426 (1458 s left)
D3  09:01:14.606 W LOCKIN : session RESUMED on boot: 1794214874554|81758|reboot-resumed|heartbeat 1794214792796 (1386 s left)
D2  19:03:26.673 W LOCKIN : session BROKEN on boot: 1794251006597|36101069|reboot-clock-suspect|clock set by hand, credited 62475, heartbeat 1794214905528
```

**Emulator limits:**
- **D1:** a cold boot resets the emulator's clock to the host's time, so the +10 h was gone after boot and off-time came out as 0. A real phone keeps a hand-set clock, so there off-time should be the real time off. That path is unit tested only.
- **D2:** the change landed in time on the one attempt. The clock was set the moment `boot_completed` was 1, and the reconcile's log time is already 10 h ahead.
- **Not run:** D1 with the clock kept ahead after boot, and D2 on Android 16.

### What this rule costs, and what's still open

- **A false break is possible with automatic time off.** A phone that is really off for longer than the time left now breaks as `reboot-clock-suspect`, where it used to end as `reboot-ended`. The rule can't tell real off-time from a moved clock without a clock it can trust. Unit tested (`with automatic time on…` and the break test), not drilled with real off-time.
- **No notification.** `reboot-clock-suspect` is recorded quietly. The "Your session ended" notification is still only for a restart that failed.
- **Credit stops at the last heartbeat,** so up to 30 s of real blocking before a reboot goes uncredited. That was already true.

## Copy

FAQ:
- Restarting your phone pauses blocking for up to about 20 seconds after you unlock it. We'll update this once we've measured it on real phones.

"About 20 seconds" comes from this emulator, which took 16 to 20 s. It isn't measured on a real phone yet, so check it against the Redmi (step 9 below) before shipping it.

## Part 1c: a reboot resumes the session

Part 1d moves session time to `elapsedRealtime`. The rule and drills below still hold, except that a moved clock no longer causes a gap at all.

### The rule

| What happened | Outcome | Record |
|---|---|---|
| Reboot, deadline not passed | Service restarts, session carries on, off-time not credited | `reboot-resumed` in uncredited gaps |
| Reboot, deadline passed while off | Session ends, only the time before the gap is credited | `reboot-ended` in ended sessions |
| Reboot, service can't start or BOOT_COMPLETED never arrives | Broken | `reboot-no-restart` |
| Gap over 2 min with no reboot | Broken | `restricted` or `killed` |
| User stop in the exit history | Broken, even across a reboot | `killed` |

The rules are plain functions in `GapRules.kt`, covered by `GapRulesTest.kt`. They are the first automated tests in `apps/android`, so this adds a JUnit 4.13.2 test dependency. Run them with:
```bash
node apps/android/scripts/build.mjs testDebugUnitTest
```

**New records:**
- **Uncredited gaps:** `detectedAt|gapMs|reboot-resumed|heartbeat H`.
- **Ended sessions:** `endedAt|creditedMs|uncreditedMs|reason`. Normal completions are recorded here too, with reason `complete`.

Both are local and show in the spike's UI. Nothing reads the credit yet.

### Can blocking resume before the first unlock? No, so I didn't build it.

I tested a temporary probe on API 35 with a PIN set, using `LOCKED_BOOT_COMPLETED` and `directBootAware` on the receiver and service. It isn't committed.

| Piece | Before first unlock | Result |
|---|---|---|
| `LOCKED_BOOT_COMPLETED` delivered | Yes, 37 s after boot | Works |
| `specialUse` foreground service | `Background started FGS: Allowed`, `startForeground` succeeded | **Works** |
| Overlay | `addView` succeeded and `isShown` is true, but the lock screen is on top and a screenshot shows no overlay | **Starts, but can't be seen** |
| `queryEvents` | Throws `IllegalStateException: User 0 is locked or not running`. The [docs](https://developer.android.com/reference/android/app/usage/UsageStatsManager#queryEvents(long,%20long)) say null on Android 11+; on API 35 it threw. | **Can't see the foreground app** |
| Normal DataStore | Reads as empty with no error, so a session would look unarmed | Needs [device-protected storage](https://developer.android.com/privacy-and-security/direct-boot) |
| Opening a blocked app | `am start` on Chrome: `Activity class does not exist`. Only the lock screen is usable. | **Nothing to block** |

So direct boot would add nothing before the first unlock: the lock screen already does the blocking.

**The real gap is just after unlock.** The service only starts when `BOOT_COMPLETED` arrives, which was 16.5 s after `USER_UNLOCKED` in the probe and about 20 s after entering the PIN in a drill. A blocked app can be used during that window on this slow emulator. A service started at `LOCKED_BOOT_COMPLETED` could listen for `USER_UNLOCKED` and close most of it, but session state and the blocklist would have to move to less protected storage, which the docs advise against for private data. I haven't built that. Measure the window on the Redmi first.

### Drills

Android 15 unless noted. The app was not opened unless the row says so.

| Drill | Outcome | Record |
|---|---|---|
| **PIN set, 3 min at the lock screen** | Resumed about 20 s after unlock, service foreground, Chrome covered | `241665` ms, `reboot-resumed` |
| Power off and on (final build) | Resumed, Chrome covered | `65803` ms, `reboot-resumed` |
| **Android 16,** power off and on, normal limit (final build) | Resumed, overlay shown. This case broke under part 1b. | `80008` ms, `reboot-resumed` |
| **Deadline passed while off** (DEV 2 min) | Ended, Chrome free | `30350` credited, `89650` uncredited, `reboot-ended` |
| DEV 2 min, reboot in the middle, runs to the deadline | Resumed, then completed | `95091` gap, then `24909` credited, `95091` uncredited, `complete` |
| DEV 2 min with no reboot | Completed | `120000` credited, `complete` |
| **Restricted plus reboot** | Broken on boot, notification "Your session ended" | `399953` ms, `reboot-no-restart`, battery restricted |
| **BOOT_COMPLETED never arrives** (receiver disabled, then app opened) | Resumed on opening, broken 3 min later | `80987` ms, `reboot-no-restart` |
| **Restricted,** 240 s with no reboot (final build) | Still broken | `185461` ms, `restricted` |
| **Force-stop with the process dead,** no reboot | Still broken | `149086` ms, `killed` |
| **Clock moved forward 1 h,** process dead, no reboot (final build) | Broken, not excused | `1499927` ms, `killed` |

```
W LOCKIN: session RESUMED on boot: 1793702592637|241665|reboot-resumed|heartbeat 1793702350972 (deadline 1793703850517)
I LOCKIN: session ENDED: 1793703297161|30350|89650|reboot-ended
W LOCKIN: session BROKEN on boot: 1793703736894|399953|reboot-no-restart|battery restricted
W LOCKIN: session BROKEN on boot wait: 1793704128580|80987|reboot-no-restart|no BOOT_COMPLETED since 1793703948055
```

**A bug the drills caught.** I first detected reboots by comparing timestamps. My laptop then slept during a drill, the emulator's clock jumped forward, and a session that never rebooted ended as `reboot-ended` instead of breaking (`61011|1438989|reboot-ended`). Anyone could have used that to avoid a break by changing the clock. Reboots are now detected from `Settings.Global.BOOT_COUNT`, saved with the session.

**Which build ran what.** Rows marked "final build" ran after that fix, which was final for part 1c. The others ran just before it, on a build that differs only in how a reboot is detected. Unit tests cover those rules on the final code, but those drills weren't repeated on it.

### Decisions I made that you may want to change

- **Zero credit for off-time.** The desktop rule in `useOmniSync.ts` credits a gap up to 15 minutes and drops the rest. You asked for the off-time to be uncredited, so Android credits none of it, even a 1-minute reboot.
- **The deadline doesn't move.** A resumed 25-minute session still ends at its original time, with the off-time taken out of its credit.
- **Off-time starts at the last heartbeat.** It can include up to 30 s from before the phone went down, so credit can run up to 30 s short. In the deadline drill the session ran about 35 s and got 30.35 s.
- **Opening the app before BOOT_COMPLETED resumes the session,** then waits up to 3 minutes for the broadcast. If it never comes, the session breaks. Without this, someone opening the app quickly after unlocking would break a healthy session. On a phone with its boot receiver blocked, the session runs for those 3 minutes and then breaks.
- **The notification changed.** With a failed restart now breaking the session, there's nothing to resume, so "Tap to resume your session" became "Your session ended / Lock-In couldn't restart after your phone rebooted."
- **`reboot-no-restart` keeps both records.** The off-time is logged as a gap first, then the failure as broken, so a failed restart shows in both lists.

### What this rule makes possible, and what's still open

- **Rebooting is now a free way out of blocking for a short time.** It costs only credit for the off-time. The blocked app is usable from unlock until `BOOT_COMPLETED`, about 20 s here. That follows from the rule, and it's the number to check on the Redmi.
- **Moving the clock forward used to end a session early with full credit.** Fixed in part 1d.
- **Force-stop with a dead process, then reboot,** would likely count as `reboot-resumed`, since no exit record exists. Not tested. Android also doesn't deliver `BOOT_COMPLETED` to force-stopped apps until they next open, per part 1b.
- **Not run:** Restricted plus reboot on Android 16, and a PIN on Android 16.
- **Phones that don't report `BOOT_COUNT`:** a reboot is still noticed while `elapsedRealtime` is below the last heartbeat's value, which covers the usual case. Past that, it would count as a gap with no reboot and break after 2 minutes. Stock Android reports it. Check on the Redmi.

## Part 1b: heartbeat and boot restart

Part 1c replaces how reboots are treated. The `reboot` reason, the reboot rows below, the boot-time question in "What's still open" and "Tap to resume your session" are kept as the record of what part 1b did.

**What changed:**
- **Heartbeat:** the service saves one to DataStore every 30 s while a session is armed.
- **Check:** `Session.reconcile` runs on every app start (`onResume`), service start and boot. If the heartbeat is more than 2 minutes old, it records the session as broken and disarms it.
- **Record format:** `detectedAt|gapMs|reason|detail`. The older exit-record check for live force-stops now writes the same format.
- **Boot:** a `BOOT_COMPLETED` receiver restarts the service if the session is still armed, and adds the `RECEIVE_BOOT_COMPLETED` permission.

**How the reason is chosen:**

| Reason | Rule |
|---|---|
| `reboot` | The last heartbeat is older than this boot |
| `restricted` | Battery use is Restricted now, or this same process wrote the last heartbeat (it was frozen, not killed) |
| `killed` | Anything else, or an exit record showing a user stop |

### May a specialUse service start from BOOT_COMPLETED? Yes.

- **Docs:** `BOOT_COMPLETED` is a [listed background-start exemption](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start#background-start-restriction-exemptions). [Android 15's ban](https://developer.android.com/about/versions/15/behavior-changes-15#fgs-boot-completed) covers `dataSync`, `camera`, `mediaPlayback`, `phoneCall`, `mediaProjection` and `microphone`, not `specialUse`. Neither Android 16 behaviour-change page ([target 36](https://developer.android.com/about/versions/16/behavior-changes-16), [all apps](https://developer.android.com/about/versions/16/behavior-changes-all)) changes this.
- **Tested on real boots:** API 35 and API 36 both log `Background started FGS: Allowed`, and the service runs in the foreground with the overlay working. The app was not opened first.
- **The API 36 pass used a temporary build.** That emulator never booted inside the 2-minute limit, so I raised the limit to 10 minutes for that one drill. The change was reverted and is not committed.

**The exception is battery Restricted.** There, `startForegroundService` succeeds and Android then refuses `startForeground()` with no exception (`not allowed due to bg restriction`). The receiver now checks for Restricted first and shows "Tap to resume your session" instead. It shows the same notification if the start call throws or returns null, though neither of those was seen in a drill.

### Drills

| Drill | Android | Outcome | Record |
|---|---|---|---|
| **Restricted**, frozen over 2 min, setting turned back on, then reopened | 15 | Broken, not resumed | `167588` ms, `restricted` |
| **Reboot**, power off for about 3 min | 15 | Broken on boot, Chrome free | `267770` ms, `reboot` |
| **Force-stop with the process already dead**, reopened after 2 min | 15 | Broken, not resumed | `147263` ms, `killed` |
| Reboot, about 1 min | 15 | **Restarted from the receiver**, Chrome covered, app not opened | None |
| Reboot, normal limit | 16 | Boot too slow, broken on boot (ran twice) | `134361` and `125094` ms, `reboot` |
| Reboot, temporary 10-min limit | 16 | **Restarted from the receiver**, overlay shown, app not opened | None |
| Restricted plus quick reboot | 15 | Notification shown; tapping it reopens the app and restarts the service | None |
| Process frozen with `kill -STOP` for 135 s | 15 | The poller notices when it thaws and breaks the session | `141282` ms, `restricted` |
| Force-stop of a live process (part 1 path) | 15 | Still broken | `15223` ms, `killed` |
| `kill -9` during a DEV session | 15 | Restarted and completed, no false alarm | None |
| Force-stop with the process dead, reopened inside 2 min | 15 | **Resumed, no record** (see below) | None |

```
W LOCKIN: session BROKEN on app start: 1793696487310|167588|restricted|heartbeat 1793696319722
W LOCKIN: session BROKEN on boot: 1793696998574|267770|reboot|heartbeat 1793696730804
W LOCKIN: session BROKEN on boot: 1793697641051|147263|killed|heartbeat 1793697493788
I ActivityManager: Background started FGS: Allowed [callingPackage: com.lockin.android; callingUid: 10209; uidState: RCVR; ...
I LOCKIN: boot start started=true
W ActivityManager: Service.startForeground() not allowed due to bg restriction: service com.lockin.android/.BlockerService
```

### Decisions I made that you may want to change

- **Broken disarms the session.** Blocking stops once it's recorded, matching what part 1 did for a force-stop. The brief said to record it and to restart only a session "still armed", so I read this as ending it.
- **The gap only counts up to the deadline.** If the service dies 5 s before the end and the app is opened an hour later, that is a 5 s gap, so not broken. The session is just cleared.
- **A running poller is trusted.** If this process has a live poller, a stale heartbeat isn't treated as broken by the app start or service start check. Otherwise a phone waking from sleep could break a healthy session. The poller does its own check instead: no tick for over 2 minutes of *uptime* means a freeze, because uptime stops during sleep but not during a freeze.

### What's still open

**1. The 2-minute limit may be too short for a reboot on a real phone.** Answered by part 1c: reboots no longer use this limit. The heartbeat can already be up to 30 s old when the phone restarts, which leaves about 90 s to boot. Android 16 on this emulator missed that twice, at 125 s and 134 s, while Android 15 took about 1 min. Android's docs say `BOOT_COMPLETED` only arrives after the first unlock on an encrypted phone, so time spent at the PIN screen would count too. This emulator has no PIN, so that part isn't tested. If it holds, most real reboots will be recorded as broken and the receiver's restart will rarely run. Measure it on the Redmi (step 9 below) before picking a number.

**2. A force-stop with a dead process is still invisible for the first 2 minutes.** Reopening inside that window resumes the session with no record, which is what the 2-minute rule says. The gap is short but real.

**3. Restricted stays unenforced once the app is left.** The tap restarts the service, but Android will stop it again. The session then breaks on the next check if the gap passes 2 minutes.

**4. Nothing warns while enforcement is down.** Every check runs afterwards, so the record appears only when the app, service or boot next runs. A session waiting on "Tap to resume" keeps ageing, and tapping after the limit records it as broken.

**5. Not proven:**
- **Sleep without false alarms.** This emulator never reaches real CPU sleep (see below), so the protection above is by design only. `kill -STOP` only exercises the freeze side.
- **A freeze mostly during screen-off** can stay under 2 minutes of uptime. If the poller thaws first, it could overwrite the heartbeat and leave no record. That's arguably fine, since nothing could be opened, but it is untested.
- **`restricted` is a best guess.** It also covers any service stop where the process survives. It also isn't always immediate: in one part 1c run the service kept running for 65 s after the setting changed and the process didn't freeze, so a 150 s wait left the gap under 2 minutes and no record, which is what the rule says.
- **Restricted plus reboot on Android 16.** That drill hung the emulator before it ran.

**Other things seen in the drills:**
- **The receiver also fires on first launch after a force-stop,** with no reboot. It's harmless because the check doesn't depend on what triggered it. Don't treat this receiver running as proof of a reboot; part 1c uses the boot counter for that.
- **`adb reboot` hung the emulator four times.** Part 1b's two followed setting Restricted, but one in part 1c happened without it, so Restricted isn't the cause. Powering off with `adb shell reboot -p` never hung. I force-restarted it each time. The API 35 hang in part 1b was still recorded correctly (`695778` ms, `reboot`). I didn't see the app involved, but a real device should confirm that.
- **Don't test straight after `sys.boot_completed`.** The broadcast arrives noticeably later, which caused one false failure in my script.

## Findings (part 1)

Findings 1 to 3 are now recorded by the heartbeat, but the behaviour itself remains: Android still stops the service, and a heartbeat can only report it afterwards.

**1. Battery "Restricted" silently ends enforcement, with nothing recorded. This is the most important one.**
- Android strips the foreground service immediately and freezes the process about 10 s later. `onDestroy` doesn't even run until the process next wakes.
- Setting the restriction back to `allow` does not bring the service back. Nothing enforces until the app is opened.
- There is no exit record, because the process didn't exit. So the "broken" check can't see it, and the session then resumes as if it had held.
- The adb command stands in for the user's per-app "Restricted" battery setting. That equivalence comes from the memo's sources and wasn't checked in the Settings UI.
- This also produced a false failure and a false pass in my first run. The first screen-off drill failed because this drill had just run, and this drill itself looked like a pass for the first few seconds. The clean screen-off run above is the real result.

```
07:15:55.322 V AppStateTracker: Package com.lockin.android/10209 toggled into fg service restriction
07:15:55.327 W ForegroundServiceTypeLoggerModule: FGS stop call for: 10209 has no types!
07:16:05.358 D ActivityManager: freezing 6861 com.lockin.android
07:16:55.343 W ActivityManager: Stopping service due to app idle: u0a209 -15m7s989ms com.lockin.android/.BlockerService
07:17:24.195 I LOCKIN: service onDestroy
```

Fixed already: the UI used to show "Session running" with nothing enforcing, because the session check only ran in `onCreate`. It now runs in `onResume` and restarts the service. The gap itself is still unrecorded.

**2. A reboot ends enforcement until the app is opened.** There is no BOOT_COMPLETED receiver (not in the brief), and no exit record was logged for it. Opening the app resumes the session with no mention of the gap.

**3. A force-stop while the process is already dead leaves no record.** I saw this twice: after finding 1 killed the service, and after an `adb install`. The session resumes on next launch instead of breaking. An install is correctly reported as reason 16, which isn't treated as broken.

**Findings 1 to 3 share a cause:** nothing noticed time that passed unenforced. Part 1b's heartbeat is the fix, and is the memo's own server-side idea applied locally.

**Smaller items:**
- **Second resume event:** Chrome can resume twice in a row, so "overlay shown" logs more than once. Harmless.
- **Status bar:** it shows as a black band above the overlay rather than the notebook background. Cosmetic.
- **Revoking usage access or the overlay mid-session:** not tested, and not handled. The overlay catches the add failure and logs it. Revoked usage access would probably just make polling return nothing, with no warning.

## Accepted gap: the bail-out day across a reboot (v0.1 Phase 4)

One bail-out per local day. With automatic time on, the local date decides. With it off, moving the clock to tomorrow doesn't help: in the same boot, real time (elapsedRealtime) since the last bail-out has to reach that day's local midnight. After a reboot elapsedRealtime restarts, so there is nothing real to measure against and the wall date decides again. Someone with automatic time off can therefore reboot, set the clock to tomorrow and get a second bail-out early. Accepted: it costs a reboot, the bail-out still doesn't count the session, and the server-time check (Phase 6) is the place to close it if it matters.

## What the emulator could not prove

- **OEM killers:** Xiaomi Autostart and battery rules, Samsung sleeping apps, and similar. The image is stock Google.
- **Real CPU sleep.** In the screen-off run, heartbeats kept arriving and uptime matched wall time, so this emulator showed no deep sleep. `deviceidle` stayed `INACTIVE` for the natural 10 minutes, so natural Doze wasn't reached either; only forced and stepped Doze were. The service holds no wakelock, so on a real phone polling may pause while asleep. That's probably fine for blocking, since nothing is in front, but the session-end time could fire late.
- **Real tap-to-visible latency,** real GPU timing, battery drain and heat.
- **OEM overlay restrictions,** such as Xiaomi's extra pop-up permission.
- **Other Android versions.** API 36 ran only the boot drills. Tablet/landscape layout and API 26–29 were not run. Below API 30 there is no `ApplicationExitInfo`, so a force-stop can only show up through the heartbeat.
- **Play declaration and review outcomes.**

## Real-device steps left for the Redmi

HyperOS menu names are unverified (memo §4), so match these by meaning.

**Set up**
1. Enable Developer options, then turn on USB debugging, Install via USB, and USB debugging (Security settings). Xiaomi may ask for a signed-in account and SIM for these. Without the last one, `pm grant` and `input` fail.
2. Build and install from `C:\dev\lock-in-android`. Run `pnpm android:build`, then:
   ```bash
   adb install -r apps/android/app/build/outputs/apk/debug/app-debug.apk
   ```
3. Grant permissions **through the app's buttons, not adb**. Note every extra screen or warning, and whether an extra "pop-up while in background" permission is needed.
4. Enlarge the log so a long run survives:
   ```bash
   adb logcat -G 16M
   ```

**Measure, first with HyperOS defaults (no Autostart, default battery setting)**

5. Pick two blocked apps and tap between them and Home by hand, 20 times. Capture the log and take median and 95th of `latencyMs`:
   ```bash
   adb logcat -d -s LOCKIN
   ```
   Then, 10 times: stop the app outside a session, start a session and open Chrome. Log `latencyMs` each time and flag any cover that takes more than 2 s. This is the part 1e uncovered-Chrome item.
6. **Screen-off:** start the 25-minute session, **unplug USB** (charging prevents Doze), lock the phone, and leave it for the whole 25 minutes. Then reconnect and capture the log.
   - Service dead: heartbeats stop and no `session complete` appears.
   - Deep sleep: `poll gap` lines where `wallMs` is much larger than `uptimeMs`.
   - Late end: `session complete` long after the deadline.
7. Open a blocked app right after unlocking mid-session, and confirm the overlay appears.

**Then repeat with the settings on, and try to break it**

8. Turn on Autostart, set battery to "No restrictions", lock the app in Recents. Repeat steps 6 and 7.
9. In separate sessions, one at a time, then reopen the app and read the `exit <reason> at <timestamp>` and `session BROKEN` lines:
   - Swipe it from Recents.
   - Clear all from Recents.
   - Force-stop from Settings.
   - Set battery to the most restrictive option, then reboot. Expect `reboot-no-restart` and the "Your session ended" notification.
   - Reboot with a PIN set and unlock straight away. Note how many seconds pass between unlocking and `session RESUMED`, and try opening a blocked app in that window. This is how long a reboot lets someone out of blocking, and it's what the FAQ line calls "up to about 20 seconds".
   - Reboot again, leaving the phone at the PIN screen for 3 minutes. Expect `reboot-resumed`, not broken.
   - Reboot with Autostart off and don't open the app. If nothing happens until the app is opened and it then breaks after 3 minutes, Xiaomi is blocking the receiver.
   - Check the boot counter goes up on each reboot:
     ```bash
     adb shell settings get global boot_count
     ```
   - Leave the phone locked for 10 minutes with a session running, then open the app. A `session BROKEN` line here would be a false alarm from sleep.
   - Force stop, then power off within 10 s. After boot, reopen the app and record which you got: `session BROKEN` `killed` (the exit record survived) or `reboot-resumed` (it was lost). This is the part 1e exit-record item.
   - Clock jump, then reboot: turn automatic time off, set the clock 10 h ahead mid-session, and reboot at once. Expect a `clock jump` line before the reboot, then `session RESUMED` with the real off-time or `session BROKEN` `reboot-clock-suspect`. Never `reboot-ended`.
   - Reboot, then clock jump: reboot, unlock, turn automatic time off and set the clock 10 h ahead before `session RESUMED` appears. Expect `session BROKEN` `reboot-clock-suspect`.

   Xiaomi may report a reason other than 10, which the exit-record check would miss. The heartbeat should still catch those after 2 minutes.
10. Copy results into a new section here: latency, survival with and without settings, the exit reason for each action, the unlock-to-resume time, and any extra permission screens.

## Commands

```bash
pnpm android:build
```
```bash
"%LOCALAPPDATA%\Android\Sdk\emulator\emulator.exe" -avd Pixel_API_35
```
