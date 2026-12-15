# Microsoft Store listing — 1.4.1

For Partner Center, Lock-In (Store ID 9NLTDHKLPJ97), English (United States). Replaces the live 1.3.3 text (Submission 5).

Nothing here mentions the Android app or working with a phone. Add that only once Lock-In for Android is public on Google Play.

## Short description

A focus timer for Windows. The apps on your list close every two seconds until your session ends.

## Description

Press Start. Discord closes.

Lock-In is a focus timer for Windows. Pick a session of 25, 45, 60 or 90 minutes, and every app on your list is closed every two seconds until the time is up. Closing and reopening Lock-In doesn't end the session.

L.White, a parrot companion, walks along the bottom of your screen, naps on its branch while you focus, and now and then suggests a session. It's on by default, and you can turn it off in its settings or from the tray.

HOW IT WORKS
1. Add the apps that pull you away: games, Discord, Steam, anything with an .exe. Block each one during sessions, or always.
2. Start a session. Sessions of 45 minutes or more need a two-second hold, so you never start a long one by accident.
3. Work. Anything on your list that opens is closed within seconds.

TAKING A BREAK
To end a session early, hold Take a break for two seconds. That starts a five-minute countdown, which can't be cancelled. Blocking keeps running until it runs out; then the session ends and is voided: no minutes and no streak for it, however far in you were. You get one break a day.

THE PACK
Add friends by their handle and see who's online and who's in a session right now. Turn on "Share my minutes" to join this week's board: friends who share see your username and your locked-in minutes for the week, never your apps. It stays off until you turn it on. No feed, no likes.

YOUR WEEK
• A weekly goal of 3, 5 or 7 sessions, or none. A higher goal counts straight away; a lower one starts next Monday.
• Honest minutes: each session counts to the nearest whole minute, and only while your PC was awake. Under a minute counts as 0.
• A weekly summary of minutes focused, sessions and active days.

ALSO
• App blocking keeps running without a connection
• Four looks: Operator, Notebook, Bento, Botanical
• Optional Lock-In Web Guard extension (Chrome Web Store) blocks websites in Chrome, Edge and Brave during the same session
• Sign in with email or with Google

BROWSERS DURING SESSIONS
During every session that blocks websites, Lock-In closes your browsers that aren't running Web Guard signed in to your account, after a 10 second warning. They are closed by force, so unsent typing in them is lost. Sessions that block only apps close no browsers.

WHAT IT IS NOT
Lock-In is an ordinary Windows app. Closing it with Task Manager (End task) or uninstalling it stops all blocking. It doesn't run as a service, need admin rights or change system settings. It only closes programs you added to your own list: during your sessions, or whenever Lock-In is running for the ones you set to Always.

A free Lock-In account is required to sync your lists and streak.

## Features

1. Closes the apps on your list every two seconds during a session
2. Sessions of 25, 45, 60 or 90 minutes; long ones need a hold to start
3. Take a break: a 5-minute countdown that ends the session and voids it
4. The Pack: see when friends are in a session, with an opt-in weekly board
5. Weekly goal of 3, 5 or 7 sessions: raise it now, lower it from Monday
6. Honest minutes: whole minutes, counted only while your PC is awake
7. App blocking keeps working without a connection
8. Web Guard extension blocks websites in Chrome, Edge and Brave
9. L.White, a parrot companion that naps on its branch while you focus

## What's new in this version

- Weekly goal: 3, 5 or 7 sessions, or none. A higher goal counts now; a lower one starts next Monday.
- The Pack has a weekly board of locked-in minutes, for friends who turn on "Share my minutes" (off unless you do).
- Every session counts to the nearest whole minute: 9:57 is 10, and under a minute is 0.
- Sign in with Google. Ending a session early is now called "Take a break"; it works the same.
- The parrot is called L.White.

---

## Where each claim comes from (sync-v1)

| Claim | Code |
|---|---|
| Closed every two seconds | `apps/desktop/src-tauri/src/lib.rs`, enforcer loop: `thread::sleep(Duration::from_secs(2))` |
| 25, 45, 60, 90; hold from 45 | `apps/web/src/screens/Dashboard.tsx` (`presets`, `requiresHold = selectedMinutes >= 45`); `components/HoldButton.tsx` (`holdMs = 2000`) |
| During sessions or always | `theme/copy.ts` `blocks.scope.*` ("Always: closed whenever Lock-In is running, even without a session.") |
| Take a break: 2 s hold, 5 min, can't be cancelled, voids, no minutes or streak, one a day | `theme/copy.ts` `SAFETY` (`bailout.*`); `lib.rs` `BAILOUT_FUSE_MS = 5 * 60 * 1000`; `hooks/sync.ts` (one per account per day). "Ride it out" in the last 5 minutes is redesign-only (`components/BailOut.tsx`, `quiet`), so it isn't claimed. |
| Session survives closing Lock-In | Rust ends a session that survived a restart itself (`lib.rs` enforcer loop, "Session expiry") |
| Pack: handle, online / in a session, Share my minutes off by default, username and minutes only | `screens/ThePack.tsx`; `hooks/pack.ts` `PACK_COPY.shareNote`; `hooks/usePackSync.ts` (sharing = `users/{uid}/pack` exists; nothing creates it until you switch it on). The Pack no longer shows streaks, so they aren't claimed. |
| Weekly goal: None/3/5/7, higher now, lower next Monday | `hooks/weeklyGoal.ts` (`goalStep`, `nextMonday`); `components/WeeklyGoalSettings.tsx` |
| Whole minutes, awake time, under a minute is 0, a break is 0 | `lib.rs` `whole_minutes`, and `minutes = if voided { 0 } else { whole_minutes(self.session_awake_ms) }`; `hooks/accountLog.ts` `wholeMinutes` |
| Weekly summary | `theme/copy.ts` `week.summary` |
| L.White on by default, off in settings or the tray | `hooks/useCompanion.ts` (missing `enabled` means on); `companion.rs` tray item "Show L.White" |
| Sign in with Google | `src-tauri/src/google_oauth.rs` |
| Not shown in release: the 1.4 redesign, Lock-In Pro | `redesign/flag.ts` (`REDESIGN_14` off in every release build); `billing/entitlement.ts` (paywall on only when `/config/paywall/enabled` is `true`) |

## Rules for this text

- **Keep** the "BROWSERS DURING SESSIONS" paragraph word for word (Store policy 10.1.1: the listing must say Lock-In force-closes other apps), and the "WHAT IT IS NOT" section.
- **Must not appear:** "no pause", "can't turn it off", "no override", "unbreakable", "doesn't negotiate", site blocking offline, antivirus, "reads your screen", iPhone, iPad, Mac. Also, from the app's tests and the website: "no off switch", "can't stop", "wasted", "proven", "research", "study results", "safe", "clean", "verified by antivirus", "impossible", "guaranteed".
- **Not yet:** the Android app, a phone, sessions or goals shared between devices, Lock-In Pro, a price or a free week.
- Scan: `docs/1.4.1/RELEASE_STEPS.md` step 2.2. Only this section and the notes at the top may match.
