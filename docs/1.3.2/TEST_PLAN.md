# Lock-In 1.3.2: manual test plan (DEV build, throwaway Chrome profiles)

Run this on a **DEV_MODE build**, signed in to the **test account** (lockintest10) only. Every Chrome window that's open while a session runs must belong to one of the two throwaway profiles below. Lock-In closes the whole browser, every profile in it, so close your real profiles' windows before each session.

The commands are PowerShell. A failed step is a stop, not a note: copy the lines from `ui-events.log` and stop.

## How to read the log

- **Where:** `%APPDATA%\com.lockin.app\ui-events.log`.
- **Format:** each line is `<UTC time> <event> - <fields>`.
- **Lockdown lines:**
  - **Events:** `lockdown-start`, `lockdown-warned`, `lockdown-soft-close`, `lockdown-closed` and `lockdown-cleared`. `lockdown-cleared` means a warned browser was covered before the close. Its `gap=` and `reason=` are what it was warned for, and its counts are the covered state.
  - **Fields:** `browser= gap= reason= session_age_ms= instances= windows= windows_seen= checkins_fresh= checkins_stale= checkins_other_account= checkins_old_web_guard= oldest_checkin_age_ms= profiles_open= profiles_with_web_guard= profiles_web_guard_incognito_off= profiles_old_web_guard=`
  - **Extra fields:** `toast=` on a warning, and `how=` and `exited_after_soft_close=` on a close.
- **Profile folders:** they're written with `_` for the space, for example `Profile_5`.
- **`session_age_ms`:** this runs on lockdown's own clock, which changing the Windows time doesn't move and which keeps counting through sleep. Time gaps are measured from it, not from the line's time stamp.
- **Placeholders:** below, `A` and `B` stand for the throwaway profiles' folders, for example `Profile_5` and `Profile_6`. `…` stands for fields whose value doesn't matter for the step.

Watch the log live in a spare PowerShell window:
```powershell
Get-Content "$env:APPDATA\com.lockin.app\ui-events.log" -Wait -Tail 0
```

## Setup

1. **Build the DEV exe** from `release-1.3.2`:
   ```powershell
   cd C:\dev\lock-in-sec
   pnpm --filter @lock-in/desktop build:dev
   pnpm --filter @lock-in/extension build
   ```
   The exe is `apps\desktop\src-tauri\target\release\app.exe`, and Web Guard 1.3.2 is in `apps\extension\dist`.
2. **Turn on DEV_MODE and set the log aside**, so the test log starts empty:
   ```powershell
   $d = "$env:APPDATA\com.lockin.app"
   New-Item -ItemType Directory -Force $d | Out-Null
   Set-Content -Path "$d\DEV_MODE" -Value "1" -Encoding utf8
   if (Test-Path "$d\ui-events.log") { Rename-Item "$d\ui-events.log" "ui-events.before-1.3.2-test.log" }
   ```
3. **Create two throwaway profiles in Chrome.** Use the profile icon → **Add** → **Continue without an account**. Name them `LT-A` and `LT-B`. Don't sign either one in to a Google account. In each, open `chrome://version` and note the folder at the end of **Profile Path** (for example `Profile 5`); those are `A` and `B` below.
4. **Load Web Guard 1.3.2 unpacked in `LT-A` only.**
   - In `chrome://extensions`, turn on **Developer mode**, click **Load unpacked** and choose `apps\extension\dist`.
   - Copy its 32-letter id, then run:
     ```powershell
     [IO.File]::WriteAllText("$env:APPDATA\com.lockin.app\DEV_EXTENSION_ID", "<the id>")
     ```
     (`WriteAllText` writes UTF-8 without a byte-order mark. PowerShell 5.1's `Set-Content -Encoding utf8` adds one, which desktop builds before 1.3.2 refuse.)
   - In its details, turn on **Allow in Incognito**, then sign Web Guard in to the test account.
   - `LT-B` gets nothing yet.
5. **Close every Chrome window**, then open `LT-A` on its own:
   ```powershell
   & "C:\Program Files\Google\Chrome\Application\chrome.exe" --profile-directory="Profile 5"   # A's folder
   ```
6. **Start `app.exe` and sign in to the test account.** Each session below is a 25-minute session that blocks sites. Unless a step says so, Chrome must be on screen with only `LT-A` open when you start.
7. **Optional live counts:** from `apps\desktop\src-tauri`, run:
   ```powershell
   cargo test --lib -- --ignored window_counts_on_this_pc --nocapture
   ```
   It prints Lock-In's window count per Chrome copy and each window's class, styles and app ID, never titles.

## Tests

### T1. A profile without Web Guard is named in the Start dialog and the warning

1. With `LT-A` open, also open `LT-B`: profile icon → `LT-B`. Leave one window of each open.
2. Click Start. Expect the Start dialog to say:
   > Chrome profile 'Profile 6' doesn't have Web Guard. Add it there, or close that profile's windows.

   with B's folder in place of `Profile 6`.
3. Start anyway. Expect:
   ```
   … lockdown-start - browser=chrome gap=unseen-windows reason=profile-without-web-guard session_age_ms=0 instances=1 windows=2 windows_seen=1 checkins_fresh=1 … profiles_open=A,B profiles_with_web_guard=A …
   … lockdown-warned - browser=chrome gap=unseen-windows reason=profile-without-web-guard … windows=2 windows_seen=1 … profiles_with_web_guard=A … toast=shown
   ```
   The warning should come within about 5 s of the start. Its toast should say the same sentence as the Start dialog.
4. About 10 s after the warning, Chrome should be closed:
   ```
   … lockdown-soft-close - browser=chrome gap=unseen-windows reason=profile-without-web-guard …
   … lockdown-closed - browser=chrome … how=wm_close exited_after_soft_close=yes
   ```
   If Chrome ignores the close, expect `how=terminated exited_after_soft_close=no` about 2 s later instead. Either one passes.
   - **Timing check:** the soft close's `session_age_ms` should be the warning's plus 10 000 (± 2 000).
5. End the session: wait it out, or use Bail out.

### T2. Adding Web Guard there keeps Chrome open

1. Open `LT-B` and load the same `apps\extension\dist` unpacked. It gets the same id because it comes from the same folder. Turn on **Allow in Incognito** and sign it in to the test account. Keep `LT-A` and `LT-B` both open.
2. Start a session. Expect:
   ```
   … lockdown-start - browser=chrome gap=none reason=- … windows=2 windows_seen=2 checkins_fresh=2 … profiles_open=A,B profiles_with_web_guard=A,B …
   ```
3. Wait 60 s. There should be no `lockdown-warned` line, and Chrome should stay open. The Start dialog shouldn't name Chrome.
4. Keep this session running for T3 and T4.

### T3. Chrome's Task Manager doesn't close Chrome (fixed in 1.3.2)

1. In the running session, press **Shift+Esc** in a Chrome window and leave Task Manager open for 60 s.
2. There should be no `lockdown-warned` line, and Chrome should stay open.
3. Close Task Manager.

### T4. A Guest window or the profile picker closes Chrome

1. In the same session, use the profile icon → **Guest**.
2. Within about 5 s, expect:
   ```
   … lockdown-warned - browser=chrome gap=unseen-windows reason=unknown-window … windows=3 windows_seen=2 … toast=shown
   ```
   The toast should say "Chrome has a window Web Guard can't see, such as a Guest window or Chrome's profile picker. Close it to keep Chrome open."
3. About 10 s later, expect `lockdown-soft-close - browser=chrome gap=unseen-windows reason=unknown-window …`, then `lockdown-closed - browser=chrome …`. Chrome should be closed.
4. Reopen Chrome with `LT-A` only. Because the session still runs, expect Chrome to be warned and closed again. End the session.
5. **The profile picker closes Chrome too (deliberate in 1.3.2).** Open Chrome with `LT-A` only and start a new session. Open the profile icon → **Manage Chrome profiles** (the picker opens in its own window) and leave it open. Expect the same `lockdown-warned … reason=unknown-window … windows=2 windows_seen=1 … toast=shown` line within about 5 s, with the same toast, then `lockdown-soft-close` and `lockdown-closed` about 10 s later. End the session.

### T5. Firefox closes (skip if Firefox isn't installed)

Use a throwaway Firefox profile, never your own:
```powershell
New-Item -ItemType Directory -Force "$env:TEMP\lockin-ff" | Out-Null
& "C:\Program Files\Mozilla Firefox\firefox.exe" -no-remote -profile "$env:TEMP\lockin-ff"
```
1. With that Firefox window open, start a session.
2. Expect these lines, the warning within about 5 s and the soft close about 10 s after it:
   ```
   … lockdown-start - browser=firefox gap=no-beat reason=- … checkins_fresh=0 … profiles_open=unknown
   … lockdown-warned - browser=firefox gap=no-beat reason=- … toast=shown
   … lockdown-soft-close - browser=firefox gap=no-beat …
   … lockdown-closed - browser=firefox … how=wm_close exited_after_soft_close=yes   (or how=terminated)
   ```
   A `browser=chrome` start line with `gap=none` beside them is fine; Chrome itself must not be warned.
3. End the session.

### T6. Edge's startup boost is left alone

1. In Edge, go to `edge://settings/system` → turn on **Startup boost**. Close every Edge window, then sign out of Windows and back in (or restart) so the boost starts Edge in the background.
2. Check that Edge is running with no window:
   ```powershell
   Get-Process msedge | Where-Object MainWindowHandle -ne 0   # prints nothing
   Get-Process msedge                                         # lists processes
   ```
3. Start a session. Expect:
   ```
   … lockdown-start - browser=edge gap=none reason=- … instances=1 windows=0 windows_seen=0 checkins_fresh=0 …
   ```
4. Wait 60 s. There should be no `lockdown-warned - browser=edge` line, and `Get-Process msedge` should still list Edge.
   - Don't open an Edge window during the session: that's your real Edge profile, and it would be warned and closed.
5. End the session.

### T7. A clock change mid-session doesn't restart the countdown (fixed in 1.3.2)

Prepare an **administrator** PowerShell window with this command typed but not run:
```powershell
Set-Date (Get-Date).AddHours(-1)
```
Then:
1. Turn off **Settings → Time & language → Date & time → Set time automatically**.
2. Start a session with `LT-A` open, then open a Guest window.
3. As soon as the warning toast appears, run the prepared command. You have under 10 s.
4. Expect exactly one `lockdown-warned - browser=chrome … reason=unknown-window` line, and `lockdown-soft-close` about 10 s after the warning by `session_age_ms` (the warning's plus 10 000, ± 2 000).
   - The soft close's time stamp will read about an hour *earlier* than the warning's. That's expected: the time stamp is the wall clock.
   - There should be no second `lockdown-start` line.
5. Repeat with `.AddHours(2)` (moving the clock forward). The result should be the same: one warning, and the soft close 10 s later by `session_age_ms`.
6. Put the clock back: turn **Set time automatically** on again and click **Sync now**. End the session.

### T8. Sleep and wake mid-session

1. **A covered Chrome stays open across sleep.**
   - Start a session with `LT-A` open; Chrome should stay open. Put the PC to sleep (Start → Power → Sleep) for about 2 minutes, then wake it.
   - In the 60 s after waking there should be no `lockdown-warned` line and no new `lockdown-start` line, and Chrome should stay open. Web Guard checks in again on wake, and Lock-In waits up to 35 s for it.
2. **A warning running when the PC sleeps gets its full 10 s after waking.**
   - In the same session, open a Guest window. When the warning toast appears, put the PC to sleep at once; have the Power menu open beforehand.
   - Wake it after about 1 minute.
   - Expect `lockdown-soft-close` about 10 s *after waking*, not at once. Measured by `session_age_ms`, the gap from the warning is roughly the sleep time plus 10 s.
   - Then expect `lockdown-closed`. End the session.

### T9. Web Guard 1.3.2 checks in one at a time

1. In `LT-A`, open `chrome://extensions` → Lock-In Web Guard → **service worker** (Inspect views) → **Network**, and filter on `beat`.
2. Start a session, then end it; do this 5 times.
3. In the Network waterfall, each `POST http://127.0.0.1:47823/beat` should start only after the previous one has finished; none overlap.
4. **Expected log:** a check-in writes no line of its own. Over the 5 starts there should be no `lockdown-warned - browser=chrome gap=not-locked` line, and each start should have a `lockdown-start - browser=chrome gap=none …` line.

### T10. Log lines contain no names or URLs

After T1 to T9, run:
```powershell
$log = "$env:APPDATA\com.lockin.app\ui-events.log"
Select-String -Path $log -SimpleMatch -Pattern "LT-A","LT-B","lockintest","@","http","chrome-extension","Example","Google Chrome","Guest Profile","System Profile"
Select-String -Path $log -Pattern "\b[a-p]{32}\b"   # an extension id
```
Both commands must print nothing.

Then read the file once by eye:
- Every lockdown line has only the fields listed in "How to read the log".
- Profile fields hold only `Default`, `Profile_<n>`, `other`, `-` or `unknown`.
- Any other line is one of the allowed event names followed by ` - ` and its fields. No line holds a display name, an account, a page, a window title or Web Guard's profile id.

## Clean up

1. End any running session, then quit Lock-In from the tray.
2. **Remove the throwaway Chrome profiles.**
   - Open the profile icon → **Manage Chrome profiles** (the picker).
   - On `LT-A`, click ⋮ → **Delete**, and confirm. Do the same for `LT-B`.
   - This removes their folders and the unpacked Web Guard in them.
   - Check that A's and B's folders are gone:
     ```powershell
     Get-ChildItem "$env:LOCALAPPDATA\Google\Chrome\User Data" -Directory | Select-Object Name
     ```
3. Remove the test files:
   ```powershell
   $d = "$env:APPDATA\com.lockin.app"
   Remove-Item "$d\DEV_MODE", "$d\DEV_EXTENSION_ID" -ErrorAction SilentlyContinue
   Remove-Item -Recurse -Force "$env:TEMP\lockin-ff" -ErrorAction SilentlyContinue
   ```
   Keep `ui-events.log` with the test results. If you want, rename `ui-events.before-1.3.2-test.log` back afterwards.
4. Put the clock back on automatic if T7 was stopped part-way. Turn Edge's startup boost back to how you had it.
