# users/$uid write inventory (1.3.2 hardening input)

Purpose: list every key that any current Lock-In client writes under Firebase Realtime Database `users/$uid`, so a
`"$other": {".validate": false}` catch-all can be added to `database.rules.json` without refusing a real client's
write. Each entry gives the deepest path written, the operation, the client, the exact write site(s), the value shape
and whether the rules already name that path. Removals are listed because `.write` still runs on them (`.validate`
does not run on deletes). Keys that the current code only deletes or migrates, and keys older builds wrote, are
listed separately because old installs may still send them.

## Sources read

| Client | Code read | Branch | Commit |
|---|---|---|---|
| Desktop 1.3.1 (Tauri webview) | `C:\dev\lock-in-sec\apps\web\src` (+ `packages\firebase\src`), `*.test.*` excluded | `hardening-1.3.2` | `4a03a11` |
| Mobile web (lock-in-mobile.vercel.app) | `C:\dev\lock-in-sec\apps\mobile\src` | `hardening-1.3.2` | `4a03a11` |
| Web Guard extension | `C:\dev\lock-in-sec\apps\extension\background.js`, `popup.js` and their local imports (`dnrRules.js`, `mirrors.js`, `beat.js`, `lockState.js`, `sessionHold.js`, `sessionSites.js`); `dist/` and tests ignored | `hardening-1.3.2` | `4a03a11` |
| Android | `C:\dev\lock-in-android\apps\android\app\src\main` (Kotlin) | `android-v01` | `451a5f6` |
| Rules | `C:\dev\lock-in-sec\database.rules.json` | `hardening-1.3.2` | `4a03a11` |

Notes on scope:

- `git diff v1.3.1 HEAD` over `apps/web/src`, `apps/mobile/src`, `apps/extension/background.js`, `apps/extension/popup.js`
  and `packages/firebase/src` is empty, so HEAD's client code is the shipped 1.3.1 code.
- Rust (`apps/desktop/src-tauri/src`) does not talk to Firebase: the only database host strings are in a CSP unit
  test (`lib.rs:3728`), and the only sockets are the localhost heartbeat (`heartbeat.rs`) and its tests.
- `packages/firebase/src` only exports `app`, `auth`, `db` (`index.ts`); it has no write helpers.
- `apps/web/src/harness.tsx` (dev screen harness, not in the Vite build inputs `index.html`/`parrot.html`) is excluded.
  The parrot window (`parrot.html`, `src/parrot/*`) imports nothing from `firebase/database`.
- `popup.js` uses Firebase Auth only; it never touches the database.
- Path variables below: `$key` = name with `.` replaced by `_`; `$deviceId` = per-install `crypto.randomUUID()`
  (`apps/web/src/deviceId.ts:11`); `$day` = local date `YYYY-MM-DD`; `$fid` = another user's uid.

## Rule column legend

- **own** – the path has its own `.validate` (or `.write`) in `database.rules.json`.
- **parent** – no rule on the path itself, but a parent node has a `.validate` that applies to the write.
- **.write ref** – only referenced inside the `users/$uid` `.write` expression (session guard), no node rule.
- **none** – no rule names it; today it is allowed only by `users/$uid/.write`. These are the keys a catch-all would
  break if not listed.

## Main table (paths relative to `users/$uid`)

| Key path | Operation(s) | Client(s) | Write site(s) | Value shape | Rule |
|---|---|---|---|---|---|
| *(whole node)* `users/$uid` | remove (multi-path `null`) | Desktop, Android | Desktop `components/DeleteAccountButton.tsx:123,132`; Android `cloud/Cloud.kt:258,261` | `null` (with `usernames/$h: null`) | own (`.write` allows `!newData.exists()` outside a guarded session) |
| `config` *(whole node)* | multi-path set of the node (replaces it) | Desktop, Mobile, Android | Desktop `hooks/useAuth.ts:197-205` (profile recovery), `hooks/useAuth.ts:310-325` (register); Mobile `hooks/useAuth.ts:88,102`; Android `cloud/Cloud.kt:207` via `cloud/CloudRules.kt:127-135` | object, children below | none at node |
| `config/email` | set (in whole-node config write) | Desktop, Mobile, Android | as `config` row | string (auth email; omitted if null) | none |
| `config/createdAt` | set (in whole-node config write) | Desktop, Mobile, Android | as `config` row | ISO-8601 string, e.g. `"2026-01-01T00:00:00.000Z"` | none |
| `config/emailVerified` | set (whole node); update | Desktop, Mobile, Android | as `config` row; Desktop `hooks/useAuth.ts:385` | boolean | none |
| `config/onboardingComplete` | set (whole node); update | Desktop, Mobile, Android | as `config` row; Desktop `components/WelcomeSequence.tsx:295` | boolean (`false` at create, `true` later) | none |
| `config/usernameSet` | set (whole node); multi-path update | Desktop, Mobile, Android | as `config` row; Desktop `hooks/useHandleProfile.ts:76` (via `:109`, `:197`) | boolean | none |
| `config/userName` | set (whole node, register only); multi-path update | Desktop, Mobile, Android | Desktop `hooks/useAuth.ts:311`, `hooks/useHandleProfile.ts:77` (via `:109`,`:197`), `:227`; Mobile `hooks/useAuth.ts:89`; Android `CloudRules.kt:128` | string, upper-cased handle, e.g. `"OPERATOR_1"` | none |
| `config/username` | set (whole node, register only); multi-path update | Desktop, Mobile, Android | Desktop `hooks/useAuth.ts:319`, `hooks/useHandleProfile.ts:75` (via `:109`,`:197`); Mobile `hooks/useAuth.ts:96`; Android `CloudRules.kt:134` | string `^[a-z0-9_]{1,20}$` | own |
| `config/nameRepairedAt` | multi-path update | Desktop | `hooks/useHandleProfile.ts:229` (call `:226`) | `serverTimestamp()` | none |
| `config/focusActive` | multi-path update; update | Desktop | `hooks/useFocusSession.ts:356` (call `:359`), `:460` (`:466`), `:586` (`:576`), `:762` (`:761`); `hooks/useDisarmRecovery.ts:74` | boolean | .write ref |
| `config/lastResetDate` | update | Desktop | `hooks/useOmniSync.ts:55` | string `YYYY-MM-DD` | none |
| `config/autostartEnabled` | update | Desktop | `hooks/useOmniSync.ts:204` | boolean | none |
| `config/theme` | update (relative key) | Desktop | `theme/ThemeProvider.tsx:132` (patch from `:148`) | string `operator\|notebook\|bento\|botanical` | own |
| `config/themeAccent` | update (relative key) | Desktop | `theme/ThemeProvider.tsx:132` (patch from `:156`) | string `orange\|sage\|lavender\|teal` | own |
| `config/baselineHoursLost` | update (relative key) | Desktop | `components/BaselineQuestion.tsx:44` | number 0-24 | own |
| `config/baselineAt` | update (relative key) | Desktop | `components/BaselineQuestion.tsx:44` | `serverTimestamp()` | own |
| `config/study/consented` | set (node) | Desktop | `components/Study.tsx:36` | boolean | own |
| `config/study/consentedAt` | set (node) | Desktop | `components/Study.tsx:36` | `serverTimestamp()` | own |
| `config/study/v` | set (node) | Desktop | `components/Study.tsx:36` | `1` | own |
| `config/followupHoursLost/value` | set (node) | Desktop | `components/Study.tsx:76` | number 0-24 | own |
| `config/followupHoursLost/askedAt` | set (node) | Desktop | `components/Study.tsx:76` | number (ms epoch, client clock) | own |
| `config/followupHoursLost/answeredAt` | set (node) | Desktop | `components/Study.tsx:76` | `serverTimestamp()` | own |
| `config/companion/enabled` | update (relative keys) | Desktop | `hooks/useCompanion.ts:36` (callers `:66`, `components/CompanionSettings.tsx:117`) | boolean | own |
| `config/companion/nudgeAfterMin` | update (relative keys) | Desktop | `hooks/useCompanion.ts:36` (caller `CompanionSettings.tsx:162`) | number 30-240 | own |
| `config/companion/quietStart` | update (relative keys) | Desktop | `hooks/useCompanion.ts:36` (caller `CompanionSettings.tsx:180`) | string `HH:MM` | own |
| `config/companion/quietEnd` | update (relative keys) | Desktop | `hooks/useCompanion.ts:36` (caller `CompanionSettings.tsx:190`) | string `HH:MM` | own |
| `config/companion/v` | update (relative keys, every call) | Desktop | `hooks/useCompanion.ts:36` | `1` | own |
| `public` *(whole node)* | multi-path set of the node | Desktop, Mobile, Android | Desktop `hooks/useAuth.ts:322`; Mobile `hooks/useAuth.ts:99`; Android `CloudRules.kt:136` | `{ userName }` | parent of `userName`, `$other: false` |
| `public/userName` | set (whole node); multi-path update | Desktop, Mobile, Android | Desktop `App.tsx:316`, `hooks/useAuth.ts:322`, `hooks/useHandleProfile.ts:78` (via `:109`,`:197`), `:228`; Mobile `hooks/useAuth.ts:99`; Android `CloudRules.kt:136` | string `^[A-Za-z0-9_]{1,20}$` | own |
| `sessionState` *(whole node)* | multi-path set of the node | Desktop | `hooks/useFocusSession.ts:355` (`:359`), `:459` (`:466`), `:577` (`:576`) | object, children below | .write ref |
| `sessionState/isActive` | multi-path set/update; update | Desktop | `hooks/useFocusSession.ts:355`, `:459`, `:578`, `:763`; `hooks/useDisarmRecovery.ts:77` | boolean | .write ref |
| `sessionState/originDeviceId` | multi-path set | Desktop | `hooks/useFocusSession.ts:355`, `:459`, `:584` | string (`$deviceId` UUID) | none |
| `sessionState/guard` | multi-path set | Desktop | `hooks/useFocusSession.ts:579` | `2` | own |
| `sessionState/startedAt` | multi-path set | Desktop | `hooks/useFocusSession.ts:580` | number (ms epoch) | none |
| `sessionState/endTime` | multi-path set | Desktop | `hooks/useFocusSession.ts:581` | number (ms epoch) | .write ref |
| `sessionState/objective` | multi-path set | Desktop | `hooks/useFocusSession.ts:582` | string (user label) | none |
| `sessionState/blockedUrls/$i` | multi-path set (array) | Desktop | `hooks/useFocusSession.ts:583` (list built `:556`) | array of strings (domains + exe names); stored as `0..n` | none |
| `sessionState/bailoutEnd` | set | Desktop | `components/BailOut.tsx:46`, `:49` (ref `:44`) | number (server-time ms) | own (+ .write ref) |
| `sessionHistory/$entry` | push (key = push id); multi-path set (key = `session-<endedAt>`) | Desktop | `hooks/useDisarmRecovery.ts:83`; `hooks/useFocusSession.ts:339` (`:359`) | object, children below | own |
| `sessionHistory/$entry/objective` | as above | Desktop | `useDisarmRecovery.ts:84`; `useFocusSession.ts:340` | string (`"EMERGENCY DISARM"` or user label) | none (parent `$entry` validate) |
| `sessionHistory/$entry/minutes` | as above | Desktop | `useDisarmRecovery.ts:85`; `useFocusSession.ts:341` | number >= 0 | own |
| `sessionHistory/$entry/timestamp` | as above | Desktop | `useDisarmRecovery.ts:86` (`serverTimestamp()`); `useFocusSession.ts:342` (ms) | number / server timestamp | none (parent `$entry` validate) |
| `sessionHistory/$entry/status` | as above | Desktop | `useDisarmRecovery.ts:87`; `useFocusSession.ts:343` | string (`completed`/`aborted`/`bailed-out`) | own |
| `sessionHistory/$entry/bailedOut` | as above (only when bailed out) | Desktop | `useFocusSession.ts:344` | `true` (with `minutes: 0`) | own |
| `androidSessionHistory/$entry/minutes` | setValue (node) | Android | `cloud/Cloud.kt:150` (path `CloudRules.kt:17`, record `:54`, `:62`) | Long >= 0 (0 if bailed out) | own |
| `androidSessionHistory/$entry/timestamp` | setValue (node) | Android | `Cloud.kt:150`, record `CloudRules.kt:55` | Long (ms epoch) | own |
| `androidSessionHistory/$entry/status` | setValue (node) | Android | `Cloud.kt:150`, record `CloudRules.kt:56` | string `completed`/`aborted`/`bailed-out` | own |
| `androidSessionHistory/$entry/reason` | setValue (node) | Android | `Cloud.kt:150`, record `CloudRules.kt:57` | string, e.g. `complete`, `killed`, `reboot-ended` | own |
| `androidSessionHistory/$entry/device` | setValue (node) | Android | `Cloud.kt:150`, record `CloudRules.kt:58` | `"android"` | own |
| `androidSessionHistory/$entry/bailedOut` | setValue (node, bailed out only) | Android | `Cloud.kt:150`, record `CloudRules.kt:61` | `true` | own |
| `history/$day` | multi-path `increment()` | Desktop | `hooks/useFocusSession.ts:349` (`:359`) | number (minutes, server increment) | none |
| `devices` *(whole node)* | set `null` | Desktop | `hooks/useOmniSync.ts:54` | `null` (daily reset) | none |
| `devices/$deviceId/name` | update (relative keys) | Desktop | `hooks/useOmniSync.ts:96` (call `:95`) | string (`"Windows Desktop"` / `"Web Browser"`) | none |
| `devices/$deviceId/minutesToday` | update with `increment()` | Desktop | `hooks/useOmniSync.ts:97` | number (server increment) | none |
| `devices/$deviceId/lastSync` | update | Desktop | `hooks/useOmniSync.ts:98` | number (ms epoch) | none |
| `balance/minutes` | update (relative key) | Desktop | `hooks/useOmniSync.ts` balance write effect (1.3.2: only a local change after one read per account, `balanceSync.ts`; 1.3.1 wrote on every `localMinutes` change, including mount, and looped) | number | none |
| `presence/state` | set; `onDisconnect().set` | Desktop | `hooks/usePresence.ts:10`, `:31`, `:36` | string `online`/`offline`/`locked-in` | parent (`presence` validate) |
| `presence/lastChanged` | set; `onDisconnect().set` | Desktop | `hooks/usePresence.ts:12`, `:33`, `:38` | `serverTimestamp()` | parent (`presence` validate) |
| `friends/$fid` | set; multi-path update | Desktop | `hooks/useFriends.ts:75`, `:89` (call `:88`) | `true` | own |
| `friends/$uid` on ANOTHER user's node (`users/$fid/friends/$uid`) | multi-path remove | Desktop | `components/DeleteAccountButton.tsx:112` via `hooks/b2.ts:83` | `null` | own (`friends/$fid/.write`) |
| `blockedApps/$key` | multi-path set/remove; update(relative) remove | Desktop | `App.tsx:420`, `:434`; `screens/BlockRegistry.tsx:426` (remove), `:441` (set); `components/PendingPermanentBanner.tsx:81` (remove, keys from a read) | string exe name, e.g. `"discord.exe"` | none |
| `blockedApps_meta/$key` | multi-path set/remove | Desktop | `App.tsx:421`, `:435`; `screens/BlockRegistry.tsx:427` (remove), `:443` (set) | string (`$deviceId`) | none |
| `permanentExe/$key` | multi-path set/remove; remove; update(relative) remove | Desktop | `screens/BlockRegistry.tsx:425` (set), `:440` (remove), `:453` (remove); `components/PendingPermanentBanner.tsx:81` (remove) | string exe name | none |
| `permanentBlocks/$key` | multi-path set/remove; remove | Desktop | `screens/BlockRegistry.tsx:465` (set), `:476` (remove), `:486` (remove) | string domain, e.g. `"youtube.com"` | none |
| `customBlocks/$key` | set; remove; multi-path set/remove | Desktop | `screens/BlockRegistry.tsx:372` (set), `:358` (remove), `:466` (remove), `:477` (set) | string domain | none |
| `removedDefaults/$i` | set (whole array) | Desktop | `screens/BlockRegistry.tsx:349` | array of domain strings, stored `0..n` | none |
| `settings/calendarUrl` | set; remove | Desktop | `screens/PerformanceLog.tsx:97` (set), `:109` (remove) | string (calendar URL/id) | none |
| `proInterest` *(whole node)* | set / setValue (node) | Desktop, Android | Desktop `components/ProWaitlist.tsx:32` (record `proWaitlist.ts:29-35`); Android `cloud/Cloud.kt:171` (path `CloudRules.kt:30`, record `domain/ProInterest.kt:27-33`) | object, children below | own |
| `proInterest/at` | as above | Desktop, Android | as above | number (ms epoch) | own |
| `proInterest/source` | as above | Desktop, Android | as above | `"desktop"` / `"android"` | own |
| `proInterest/notify` | as above | Desktop only | `proWaitlist.ts:30` | boolean | own |
| `proInterest/price` | as above | Desktop (optional), Android (always) | `proWaitlist.ts:31`; `ProInterest.kt:31` | string `S$2\|S$3\|S$5\|I wouldn't pay` | own |
| `proInterest/features/$i` | as above | Desktop (optional), Android | `proWaitlist.ts:34`; `ProInterest.kt:30` | array of feature strings (Android may send `"day plan"`); empty list is stored as absent | own |
| `proInterest/version` | as above | Desktop, Android | `proWaitlist.ts:30`; `ProInterest.kt:32` | `1` | own |
| `extension_state/last_seen` | update (relative keys); set | Extension | `background.js:355` (call `:354`); `background.js:632` | number (ms epoch) | parent (`extension_state/$k`) |
| `extension_state/version` | update (relative keys) | Extension | `background.js:356` | string (manifest version) | parent (`extension_state/$k`) |
| `extension_state/status` | update (relative keys) | Extension | `background.js:357` | `"online"` | parent (`extension_state/$k`) |
| `username` (top-level, legacy) | multi-path remove only | Desktop | `hooks/useHandleProfile.ts:80` (via `:109`, `:197`) | `null` | none |
| `usernameSet` (top-level, legacy) | multi-path remove only | Desktop | `hooks/useHandleProfile.ts:81` (via `:109`, `:197`) | `null` | none |

Top-level children of `users/$uid` that current clients write (the set a users-level catch-all must allow):
`config`, `public`, `sessionState`, `sessionHistory`, `androidSessionHistory`, `history`, `devices`, `balance`,
`presence`, `friends`, `blockedApps`, `blockedApps_meta`, `permanentExe`, `permanentBlocks`, `customBlocks`,
`removedDefaults`, `settings`, `proInterest`, `extension_state`, plus the removal-only `username`, `usernameSet`.

Writes outside `users/$uid` seen along the way (not in scope, listed so they are not mistaken for misses):
`usernames/$handle` (register, handle reserve, delete), `friendRequests/$to/$from` (`hooks/useFriends.ts:29`, `:90`,
`:100`; `DeleteAccountButton.tsx:112` via `b2.ts:84-85`).

## Write sites per client

### Desktop 1.3.1 (`apps/web/src`)

| file:line | Operation | Path(s) under users/$uid |
|---|---|---|
| `App.tsx:316` | `update(ref(db), {...})` | `public/userName` (only a handle-shaped name, `hooks/b2.ts:92`) |
| `App.tsx:419-422` | `update(ref(db), {...})` | `blockedApps/$key` = exe, `blockedApps_meta/$key` = deviceId |
| `App.tsx:433-436` | `update(ref(db), {...})` | `blockedApps/$key`, `blockedApps_meta/$key` = null |
| `components/BailOut.tsx:46` | `set` | `sessionState/bailoutEnd` |
| `components/BailOut.tsx:49` | `set` (retry) | `sessionState/bailoutEnd` |
| `components/BaselineQuestion.tsx:44` | `update(ref config)` | `config/baselineHoursLost`, `config/baselineAt` |
| `components/DeleteAccountButton.tsx:104` | `onDisconnect(presence).cancel()` | cancels queued `presence` write (no write) |
| `components/DeleteAccountButton.tsx:112` | `update(ref(db), deleteCleanupUpdates)` | other users' `friends/$uid` = null (+ friendRequests) |
| `components/DeleteAccountButton.tsx:132` | `update(ref(db), updates)` | whole `users/$uid` = null (+ `usernames/*`) |
| `components/PendingPermanentBanner.tsx:81` | `update(ref users/$uid/$node, {key: null})` | `blockedApps/$key`, `permanentExe/$key` = null (node from `:91-92`) |
| `components/ProWaitlist.tsx:32` | `set` | `proInterest` |
| `components/Study.tsx:36` | `set` | `config/study` |
| `components/Study.tsx:76` | `set` | `config/followupHoursLost` |
| `components/WelcomeSequence.tsx:295` | `update(ref config)` | `config/onboardingComplete` |
| `hooks/useAuth.ts:197` | `update(ref(db), {...})` | `config` whole node {email, createdAt, emailVerified, onboardingComplete, usernameSet} when config is missing |
| `hooks/useAuth.ts:325` | `update(ref(db), updates)` | `config` whole node {userName, email, createdAt, emailVerified, onboardingComplete, usernameSet, username}, `public` {userName} (+ `usernames/$h`) |
| `hooks/useAuth.ts:385` | `update(ref config)` | `config/emailVerified` |
| `hooks/useCompanion.ts:36` | `update(ref config/companion)` | `config/companion/{enabled,nudgeAfterMin,quietStart,quietEnd}` (one per call) + `v` |
| `hooks/useDisarmRecovery.ts:74` | `update(ref config)` | `config/focusActive` |
| `hooks/useDisarmRecovery.ts:77` | `update(ref sessionState)` | `sessionState/isActive` |
| `hooks/useDisarmRecovery.ts:83` | `push(ref sessionHistory)` | `sessionHistory/$push/{objective,minutes,timestamp,status}` |
| `hooks/useFocusSession.ts:359` | `update(ref(db), updates)` (built `:338-357`) | `sessionHistory/session-<t>/{objective,minutes,timestamp,status,bailedOut?}`, `history/$day` (increment), optionally `sessionState` whole node {isActive:false, originDeviceId} + `config/focusActive` |
| `hooks/useFocusSession.ts:466` | `update(ref(db), updates)` (built `:455-461`) | `sessionState` whole node {isActive:false, originDeviceId}, `config/focusActive` |
| `hooks/useFocusSession.ts:576` | `update(ref(db), {...})` | `sessionState` whole node {isActive, guard, startedAt, endTime, objective, blockedUrls, originDeviceId}, `config/focusActive` |
| `hooks/useFocusSession.ts:761` | `update(ref(db), {...})` | `config/focusActive`, `sessionState/isActive` |
| `hooks/useFriends.ts:75` | `set` | `friends/$fid` = true |
| `hooks/useFriends.ts:88` | `update(ref(db), {...})` | `friends/$fid` = true (+ friendRequests remove) |
| `hooks/useHandleProfile.ts:109` | `update(ref(db), reserveHandleUpdates)` (built `:72-83`) | `config/username`, `config/usernameSet`, `config/userName`, `public/userName`, `username`=null, `usernameSet`=null (+ `usernames/$h`) |
| `hooks/useHandleProfile.ts:197` | same helper (legacy handle migration) | same as `:109` |
| `hooks/useHandleProfile.ts:226` | `update(ref(db), {...})` | `config/userName`, `public/userName`, `config/nameRepairedAt` |
| `hooks/useOmniSync.ts:54` | `set(devices, null)` | `devices` removed |
| `hooks/useOmniSync.ts:55` | `update(ref config)` | `config/lastResetDate` |
| `hooks/useOmniSync.ts:95` | `update(ref devices/$deviceId)` | `devices/$deviceId/{name, minutesToday (increment), lastSync}` |
| `hooks/useOmniSync.ts:169` | `update(ref balance)` | `balance/minutes` |
| `hooks/useOmniSync.ts:204` | `update(ref config)` | `config/autostartEnabled` |
| `hooks/usePresence.ts:10` | `set` | `presence` {state, lastChanged} |
| `hooks/usePresence.ts:31` | `onDisconnect().set` | `presence` {state:"offline", lastChanged} |
| `hooks/usePresence.ts:36` | `set` | `presence` {state:"online", lastChanged} |
| `screens/BlockRegistry.tsx:349` | `set` | `removedDefaults` (array) |
| `screens/BlockRegistry.tsx:358` | `remove` | `customBlocks/$key` |
| `screens/BlockRegistry.tsx:372` | `set` | `customBlocks/$key` |
| `screens/BlockRegistry.tsx:424` | `update(ref(db), {...})` | `permanentExe/$key`=exe, `blockedApps/$key`=null, `blockedApps_meta/$key`=null |
| `screens/BlockRegistry.tsx:439` | `update(ref(db), {...})` | `permanentExe/$key`=null, `blockedApps/$key`=exe, `blockedApps_meta/$key`=deviceId |
| `screens/BlockRegistry.tsx:453` | `remove` | `permanentExe/$key` |
| `screens/BlockRegistry.tsx:464` | `update(ref(db), {...})` | `permanentBlocks/$key`=domain, `customBlocks/$key`=null |
| `screens/BlockRegistry.tsx:475` | `update(ref(db), {...})` | `permanentBlocks/$key`=null, `customBlocks/$key`=domain |
| `screens/BlockRegistry.tsx:486` | `remove` | `permanentBlocks/$key` |
| `screens/PerformanceLog.tsx:97` | `set` | `settings/calendarUrl` |
| `screens/PerformanceLog.tsx:109` | `remove` | `settings/calendarUrl` |
| `theme/ThemeProvider.tsx:132` | `update(ref config, patch)` | `config/theme` (`:148`) or `config/themeAccent` (`:156`) |

### Mobile web (`apps/mobile/src`)

| file:line | Operation | Path(s) under users/$uid |
|---|---|---|
| `hooks/useAuth.ts:102` (built `:88-100`) | `update(ref(db), updates)` | `config` whole node {userName, email, createdAt, emailVerified, onboardingComplete, usernameSet, username}, `public` {userName} (+ `usernames/$h`) |

Everything else in mobile is reads (`hooks/useSession.ts:36,41`, `screens/Pack.tsx:22`).

### Web Guard extension (`apps/extension`)

| file:line | Operation | Path(s) under users/$uid |
|---|---|---|
| `background.js:354` | `update(ref extension_state, {...})` | `extension_state/{last_seen, version, status}` |
| `background.js:632` | `set` | `extension_state/last_seen` |

`popup.js` and the local modules make no database calls. `background.js:442-444` notes the `openTabs` upload was
removed.

### Android (`android-v01`, `apps/android/app/src/main/java/com/lockin/android`)

| file:line | Operation | Path(s) under users/$uid |
|---|---|---|
| `cloud/Cloud.kt:150` | `setValue` (path `CloudRules.kt:17`, record `CloudRules.kt:52-64`) | `androidSessionHistory/$entry/{minutes,timestamp,status,reason,device,bailedOut?}`; `$entry` = `android-<endedAt>` |
| `cloud/Cloud.kt:171` | `setValue` (path `CloudRules.kt:30`, record `domain/ProInterest.kt:27-33`) | `proInterest/{at,source:"android",features,price,version}` (no `notify`) |
| `cloud/Cloud.kt:207` | `updateChildren` (built `CloudRules.kt:122-140`) | `config` whole node {userName, email, createdAt, emailVerified, onboardingComplete, usernameSet, username}, `public` {userName} (+ `usernames/$h`) |
| `cloud/Cloud.kt:261` | `updateChildren` (built `:258-259`) | whole `users/$uid` = null (+ `usernames/*`) |

**`CloudRules.kt` header is wrong.** Its comment (`CloudRules.kt:8`) says Android writes only
`androidSessionHistory`, but Android also writes `proInterest`, and at account creation `config` and `public`, and
deletes all of `users/$uid` on Delete Account. Lower comments in the same file (`:29-38`, `:95-100`) do mention
proInterest and registration; `Cloud.kt:248-263` (deleteAccount) is mentioned nowhere in that file. No
`runTransaction`, `onDisconnect`, `ServerValue` or REST/HTTP calls exist in Android main.

## Not sure

1. **Deployed builds vs. source.** The mobile app at lock-in-mobile.vercel.app, the published Web Guard
   (`dist/`, store zip) and installed Android builds were not inspected; this inventory assumes they match the
   commits above. In particular the extension `dist/` bundle was ignored as instructed.
2. **`components/PendingPermanentBanner.tsx:81`** builds keys from whatever is currently stored under
   `blockedApps` / `permanentExe` (read at `:70`), so it can remove any existing child key there, including
   non-`$key`-shaped ones written by older clients. Removal only, so `.validate` does not run, but a catch-all placed
   *inside* those nodes would not affect it either.
3. **`config/email`** is `u.email`; if Firebase Auth returns no email it is `null` and simply omitted. No other
   shape is possible from current code.
4. **`proInterest/features` from Android** is a `List<String>`; an empty list is not stored, so the node can be
   missing. Android always sends `price` (required by `ProInterest.of`).
5. **`sessionState/blockedUrls`** mixes domain strings and exe names (`useFocusSession.ts:556-558`); stored as an
   array (`0..n`), not keyed by `$key`.

Nothing was left with an unresolved path: every write site above resolves to a concrete key.

## Keys with explicit rules but no current writer

| Rule path | Note |
|---|---|
| `openTabs`, `openTabs/$k` | `.validate: false`. Written by Web Guard up to the 1.2.x line (`v1.2.1` `background.js:167`); removed since (`background.js:442-444`). Existing data may remain. |
| `emergencyUnlock/expiry` | Not a node rule, but referenced in the `users/$uid/.write` expression; read by Web Guard (`background.js:220`). No client writes it. |
| `isLocked` | Not a node rule, referenced in `.write` (`newData.child('isLocked')` must equal data); read by Web Guard (`background.js:221`). No client writes it. |
| `proInterest/notify` | Written by desktop only; Android never sends it (rule is fine with that). |
| `proInterest/features/$i` value `"day plan"` | Allowed by the rule; only Android sends it. |

All other node rules (`config/theme`, `themeAccent`, `baselineHoursLost`, `baselineAt`, `study/*`,
`followupHoursLost/*`, `companion/*`, `username`, `sessionState/guard`, `sessionState/bailoutEnd`, `proInterest/*`,
`sessionHistory/*`, `androidSessionHistory/*`, `public/userName`, `presence`, `friends/$fid`, `extension_state/*`)
have a current writer.

## Legacy and migration-only keys (1.3.0 and earlier)

Old installs may still send these; decide per key whether the catch-all should keep accepting them.

| Key | Current code | Older writers |
|---|---|---|
| `username` (top-level) | removed by `hooks/useHandleProfile.ts:80`, read at `:169` for migration | pre-1.3 desktop builds (handle stored at top level) |
| `usernameSet` (top-level) | removed by `hooks/useHandleProfile.ts:81`, read at `:170` | as above |
| `blockedApps_meta/$key` | still written, only for desktop 1.3.0 on other PCs (`App.tsx:322`, `:365`, `:413` comments) | 1.3.0 reads it |
| `config/lockMode` | read only (`hooks/useOmniSync.ts:122`) | written by `v1.2.1` `useOmniSync.ts:173` (`update(configRef, {lockMode})`); gone by `v1.2.7` |
| `signals/refreshTabs` | not referenced | written by `v1.2.1` desktop `screens/BlockRegistry.tsx:318-319` (`set(..., Date.now())`), read by v1.2.1 Web Guard; gone by `v1.2.7` |
| `openTabs/*` | not referenced; rules reject | written by v1.2.x Web Guard (see above) |
| `config/*` from 1.3.0 | `v1.3.0` writes no config key that 1.3.1 doesn't (tag grep of `users/${…}/…` paths and relative config updates) | — |

The tag comparison (`git grep` at `v1.2.1`, `v1.3.0`, `v1.3.1`) found every 1.3.0 users path also present at HEAD;
the only paths dropped since 1.2.1 are `signals/refreshTabs`, `openTabs` and the relative `config/lockMode` write.
Android tag `android-v0.2.0` was not compared.

## Keys only read (not written) by current clients

`config/lockMode` (`useOmniSync.ts:122`), `emergencyUnlock/expiry` and `isLocked` (Web Guard `background.js:220-221`),
`sessionState/endTime` etc. are also read by Web Guard and mobile (`apps/mobile/src/hooks/useSession.ts:36`);
`blockedApps` is read by mobile (`useSession.ts:41`). Outside `users/$uid`: `leaderboard/all_time` (desktop
`ThePack.tsx:181`, mobile `Pack.tsx:22`), `usernames/$h` lookups, other users' `public` and `presence`
(`ThePack.tsx:76,145,157`).
