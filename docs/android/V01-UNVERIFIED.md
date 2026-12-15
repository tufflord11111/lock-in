# Android v0.1: verified and not verified

Closed out in Phase 7 (10 Nov 2026) on the `Pixel_Phone_API_36` emulator (Pixel 8, API 36, google_apis x86_64).

- **[x]** verified by running it. How is noted after each one.
- **[ ] REAL PHONE:** needs the Redmi on 18 Dec.
- **[ ] DESKTOP:** needs the desktop app.
- **[ ] OPEN:** still not run, and the emulator could do it.

## Every screen
- [x] **Largest text and display size on every screen.** Run at `font_scale 2.0` with display density 540 (largest).
  - It found 6 breaks, all fixed and re-shot:
    - Home: the parrot squeezed "focused today".
    - Bottom tabs: "history" wrapped.
    - History: a card's time wrapped beside a long badge.
    - Step-number badges were clipped.
    - The block screen pushed its buttons off-screen and couldn't scroll.
    - Permissions: the card title was squeezed by "allowed".
  - Shots: `screens-v07/a11y-*.png` and `a11y-sheet-*.png`.
- [x] **Accessibility tree on every screen.** Every tappable item has a label, and the parrot is never in the tree.
  - Audited from uiautomator dumps: first run 1–8, Home, History, Blocks, Settings, licences, phone settings, sign in, create, forgot, session, block screen, fuse, done.
  - The one flag (deal screen) was a row cut off by the screen edge; it's labelled once scrolled.
- [ ] **REAL PHONE: a TalkBack walk by hand** (focus order, what's read aloud, the ring reading minutes).
  - TalkBack on the emulator ignores injected input; neither adb key shortcuts nor swipes move its focus. So this needs a person.
  - The tree it reads is audited above.
- [x] **API 36 phone:** every screen shot on API 36 (`screens-v07/p7-*.png`).

## Phase 1
- [x] **Welcome to Deal at API 36:** `p7-01` to `p7-05`.

## Phase 2
- [ ] **OPEN: splash screen with the new icon.** The cold start is too quick to capture with screencap.
- [ ] **OPEN: themed (monochrome) launcher icon.** Not checked with themed icons switched on.
- [ ] **REAL PHONE: screen 7 on a real Xiaomi / Redmi / POCO.** The OEM autostart intent. Previews shot: `p7-07a` (Xiaomi), `p7-07b` (Samsung).
- [ ] **OPEN: "fix phone settings" notification action.** Posted, not tapped.
- [ ] **REAL PHONE: restricted and reboot-no-restart alert wording.** Unit-tested. These need MIUI's battery killer to happen for real.
- [x] **Unconfirmed alert on a device:** R4 drill, `p7-32-notification-unconfirmed`.
- [x] **Ongoing notification at API 36:** LOW, ongoing, progress, `FOREGROUND_SERVICE_IMMEDIATE`. `p7-30-notification-ongoing`.

## Phase 3
- [x] **"bail out" accessibility action and its confirm dialog.** On-device Compose test `BailOutAccessibilityTest` (API 36):
  - role Button, one custom action "bail out";
  - the action opens "start the 5-minute bail-out?";
  - "cancel" lights nothing; "start it" lights the fuse once.
- [ ] **OPEN: a force stop during a lit fuse.** Unit-tested only: it breaks as killed.
- [ ] **OPEN: the session's own end arriving during a lit fuse.** Unit-tested only: it completes.
- [x] **The full 5-minute fuse running out:** R6 drill, real 5-minute fuse after a reboot mid-session. It ended bailed-out, 0 minutes, bail-outs left 0.
- [ ] **REAL PHONE: a system permission dialog over a blocked app at API 36.** On API 35 the block screen came back in 316 ms and 682 ms. API 36's apps didn't show one.

## Phase 4
- [ ] **REAL PHONE: the bail-out day rule with automatic time off.** Unit-tested only.
- [ ] **REAL PHONE: History across several days and weeks.** Only "today" was seen; day labels and the Monday boundary are unit-tested.
- [x] **Done screen "on next open":** after the emulator died mid-session, the next open showed the done screen. Recorded as "done", because the cold boot reset the clock (see Phase 7 bugs).
- [ ] **OPEN: migrated spike records other than bailed-out.** Unit-tested only. Migrated lengths are estimates.
- [x] **History with completed, aborted, bailed-out and unconfirmed:** `p7-15-history`.

## Phase 5
- [x] **1x and 1.5x sets:** no longer shipped (Phase 6), so nothing to verify.
- [ ] **DESKTOP: side-by-side with the desktop parrot.** Checked against the art's placement notes only.
- [ ] **REAL PHONE: parrot memory.** Emulator PSS (Phase 6): Home 88.2 MB on / 82.6 MB off; block screen 100.4 MB on / 98.8 MB off.
- [ ] **OPEN: petting and fidgets over a long stretch.**
- [x] **The fuse screen's parrot:** under the ring, fully visible at 390×844 dp (`p7-14-fuse-390x844`).

## Phase 6
- [ ] **REAL PHONE: the server-time check upgrading "unconfirmed" to "ended early".** Unit-tested. In the R4 drill the session stayed unconfirmed, as expected for that case: signed out, no offset.
- [ ] **REAL PHONE: reconnecting without an app restart after a network change.** The emulator's DNS went stale after the radios were toggled.
- [ ] **OPEN: signing in from the Welcome link and the done card.** Settings was the path drilled.
- [ ] **REAL PHONE: "forgot password".** The reset email wasn't sent or opened.
- [ ] **OPEN: wrong-password and no-network messages.**
- [ ] **DESKTOP: desktop showing androidSessionHistory.** Desktop doesn't read it yet.
- [x] **Registration (Phase 6 follow-up).** An account made on Android writes desktop's `config` / `public` / `usernames/{handle}` shape. Read back with the Firebase CLI. Delete then released the username and removed `users/{uid}`.

## Phase 7 regression drills (API 36, DEV sessions unless noted)
- [x] **R1, force stop:** broken (killed), 1 min credited, alert "Lock-In was force-stopped at 9:40 am…".
- [x] **R2, reboot mid-session (25 min):** resumed, 126.8 s off-time uncredited, 1342 s left.
- [x] **R3, clock +1 h:** session continued. "ends at" moved to 10:43 in the app, the notification and the block screen, and back after resync.
- [x] **R4, automatic time off and a 10 h clock gap across a reboot:** unconfirmed (reboot-clock-suspect), not ended.
  - The warm `adb reboot` hung the emulator (drill cap hit: emulator killed). The cold boot that followed ran the reconcile and gave the right answer.
- [x] **R5, bail out then keep going (30 s fuse):** the original end stood and the bail-out wasn't used.
- [x] **R6, bail out with the real 5-minute fuse:** ran out, bailed-out, 0 minutes, bail-outs left 0.
