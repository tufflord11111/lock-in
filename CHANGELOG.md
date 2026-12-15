# Changelog

## [1.4.1]

1.4.0 was never released: its package was replaced before publishing, so this is the first release with these changes.

Lock-In works with your phone: a session on one device locks your other devices when they're online, and your week, streak, weekly goal and Pack are the same on every device. Also Lock-In Pro (switched off for now) and Sign in with Google.

With your phone and your other devices:
- A session started on your phone or another PC locks this PC until its real end, even an all-night one (10:30 pm to 7 am), and across a restart. The 240-minute limit now applies only to sessions started on this PC. A countdown of 100 minutes or more shows hours.
- Your week, streak and history count sessions from every device. A schedule's session locks but doesn't add to the week, the goal or the streak; it gets its own line ("Night lock kept: 6 of 7 nights"). A streak day needs a completed session.
- Each session counts to the nearest minute, as on the phone: 9:57 is 10 minutes, and under a full minute is 0. Lock-In also records how long this PC was really locked in each session (awake time only), so your devices can show which of them locked.
- The plan page shows your phone's schedules (name, days and times), read-only, with "Edit on your phone".
- Weekly goal: None, 3, 5 or 7 sessions, shared with your phone, with "This week: 3 of 5 sessions" on the dashboard. A higher goal counts straight away; a lower one, or None, starts next Monday ("Goal 5 · drops to 3 from Mon").
- The Pack: a weekly board of you and the friends who share, behind a "Share my minutes" switch (off unless you turn it on). A friend's accept shows at once, and Remove friend takes you off each other's lists. Each device shows its own presence, so after a reconnect mid-session this PC shows locked in again.
- The parrot is called L.White, and its on/off switch is shared with your phone.
- This PC is listed as "Windows Desktop" among your devices, not "Web Browser".
- Every "Bail out" on screen now says "Take a break" ("Taking a break · 4:12 left", "You've used today's break."). How it works is unchanged: one a day, it takes five minutes, and it voids the session.

Lock-In Pro (only once the paywall is switched on):
- Starting a new session needs Pro, and so does this PC following another device's session, as on the phone. Pressing Start without it shows the Pro screen: a free week, then S$44.98 a year (or S$7.98 a month, no free week). "Start free week in browser" opens Stripe in your default browser, never inside Lock-In, and Lock-In unlocks by itself a few seconds after you finish there. An account that has already had its free week isn't offered another.
- The free week comes with a reminder in Lock-In at least 3 working days before you're charged.
- Already paying on your phone? Sign in with the same account and the PC is covered; nothing to buy twice.
- Without Pro, a session that's already running always finishes, and emergency disarm, taking a break, your history, sign-out and deleting your account always work. Only new sessions wait for Pro.
- If Lock-In can't check your subscription, it doesn't start a new session and offers Retry. It never stops one that's running. Offline, it goes by what the server last said for your account.
- Settings → Subscription shows your plan, its status (free week, active, payment problem, won't renew, expired), when it renews or the free week ends, and whether it's through Google Play or Stripe. "Manage subscription" opens Stripe's page in your browser; a Google Play subscription is managed in the Play Store on your phone.
- With the paywall switched off (the default): no Pro screen and no Subscription section, every session is free, sessions from your other devices lock this PC as above, and the Pro card says Lock-In Pro isn't available yet.

Accounts:
- Sign in with Google: "Continue with Google" opens Google in your default browser and comes back to Lock-In. If your email already has a Lock-In password, Lock-In asks for it once and adds Google to that account. Email and password sign-in is unchanged.
- Settings has a Legal row with the Terms of Service and the Privacy Policy.
- Delete account confirms your password, or your Google sign-in, first, then deletes your data and your account in one go, so a cancelled prompt deletes nothing. It says what is removed, that payment records are kept for up to 7 years after your last payment, and that deleting doesn't cancel a Google Play or Stripe subscription.

Web Guard is unchanged (1.3.3).

## [1.3.3] — 2026-12-09

Start a session on your phone and your PC locks too, when it's online. Needs the Lock-In Android app 0.5 or later.

- A session started on another device on your account (the Android app, another PC) now locks this PC too, while Lock-In is running here and online: the apps you've approved on this PC, and in Web Guard your phone's blocked sites plus this PC's own list. The countdown shows it ("started on your other device. it ends here at the same time."). 1.3.2 refused such a session and only Web Guard blocked its sites.
- Browsers without Web Guard close for a session from another device too. Since nobody chose that on this PC, Lock-In first shows "closing browsers in 30s", naming them, with "close now"; then the usual 10-second warning per browser follows. With no sites on this PC's list, or no browser check, the session blocks apps only.
- Starting a session here while one from another device is running joins it instead of replacing it: the same end time, and this PC's blocked sites are added to it (nothing is taken out).
- This PC locks for at most 240 minutes, as before. For a longer session from another device the dashboard says when the laptop lock ends and when the session itself does, and that session doesn't lock this PC again.
- One Bail out per account per day, counted on every device. A Bail out on another device shows here with its countdown ("Bailing out from your phone · 4:12 left"), says today's Bail out is used, and ends the session here at the same time; until then the session stays enforced. A Bail out only reaches the other devices when the session has more than five minutes left; otherwise it stays on the device that bailed and the session ends at its time.
- Session start and end times use the server's clock, so a PC clock set wrong doesn't end a session early or late, here or in Web Guard.
- An emergency disarm stays on this PC: it doesn't end another device's session, and while it holds, sessions from your other devices don't lock this PC (the dashboard says so; starting a session here joins the running one). When the disarm switches off a session this PC started, Lock-In marks it as disarmed, so the Android app following it keeps its own lock to its end and says "Your PC stopped locking early".
- Session history records which kind of device it came from, and a session followed from another device is recorded once, by the device that started it.
- Fixed: once a day Lock-In cleared every device's minutes-today count on the account, which also removed the phone's entry. Each device now resets only its own.
- Web Guard 1.3.3: Google sign-in works while YouTube is blocked. One step of Google's sign-in passes through accounts.youtube.com/accounts/, and the YouTube block caught it. That step is let through; YouTube itself, its other pages and its mirrors stay blocked. If you block accounts.youtube.com yourself, nothing is let through.
- Web Guard 1.3.3 downloads less: it listens only to the parts of your account it blocks from (the session, its block lists, manual lock and emergency unlock), not the whole account.
- Event log: a session from another device starting to close browsers is now recorded. The app's own console names another device by its kind (phone, desktop, web or unknown), never its id.

## [1.3.2] — 2026-12-05

- Web Guard 1.3.2: its background console no longer prints your account id with each keep-alive.
- Fixed (Web Guard 1.3.1 too): blocked sites' pages in the Wayback Machine (web.archive.org) weren't blocked before they loaded once four or more sites were blocked. Chrome refused the single rule as too large, and only a check after the page started loading caught them, which also missed archived pages shown inside another page. Web Guard now splits the archive check into as many rules as Chrome accepts. A site whose name is too long for any of them gets simpler rules instead. Those can also block another site's archived page whose address contains that site's name.
- Web Guard 1.3.2: the toolbar icon is set only when it changes between locked and idle. It was set again on every account change and every 30 seconds, and Chrome reloaded all four icon sizes each time.
- Web Guard 1.3.2: a check-in now goes 300 ms after the first of a burst of changes; later changes no longer push it back, so a stream of them can't hold it back until Lock-In closes the browser. Check-ins waiting behind a slow one merge into one, and the regular check-in every 15 seconds always goes out.
- Fixed: with the app open, Lock-In rewrote your account's minutes total about ten times a second, for as long as it ran, whenever the total it had and the one stored differed (from the first launch after any session). Each write woke Web Guard, which redid its blocking rules and toolbar icon every time, and since 1.3.2 could hold back its check-in until Lock-In closed the browser. Lock-In now reads the total once and writes it only when a session adds minutes, and Web Guard ignores account changes that don't affect blocking.
- Fixed: Chrome's Task Manager (Shift+Esc) counted as a browser window that Web Guard can't see, so opening it during a session got Chrome warned and closed. It's no longer counted. App windows and undocked DevTools still count, as Web Guard counts them.
- Fixed: changing the Windows clock during a session (or anything else that moved the session's end time) restarted the 10-second warning before a browser is closed, so doing it again and again kept that browser open. The warning now starts over only for a new session. Lock-In also times check-ins from Web Guard and its own countdowns on a clock that changing the Windows time doesn't move.
- Event log: "Lock-In isn't closing browsers" (the apps-only fallback) is now recorded; it was silently dropped. A session from another device that this desktop doesn't arm is recorded with the kind of device (phone, desktop, web, or unknown), never its id. Today only the Android app's ids say which kind it is.
- Web Guard 1.3.2: check-ins to Lock-In go one at a time, so a check-in can no longer say "not blocking" just after Lock-In told Web Guard a session had started. Lock-In also gives a "not blocking" check-in 5 seconds to clear before warning, so Web Guard 1.3.1 doesn't get that false warning either.
- Fixed: Web Guard older than 1.3.1 in any profile turned off the window check for the whole browser, so a second profile without Web Guard stayed open beside it. An older Web Guard now covers one window, its own. Beyond that the browser gets the usual warning, which says to update Web Guard in that profile.
- At the start of a session, a browser whose Web Guard checked in within the last two minutes gets up to 5 seconds for its next check-in before any warning. A browser that never checked in is still warned straight away. Web Guard checks in as soon as it hears a session has started.
- Fixed: a leftover browser helper process (a crash reporter or renderer whose browser had exited) could count as a second copy of the browser with no Web Guard and get the whole browser closed. Helper processes no longer count. A process counts as a helper only when its command line is exactly what the browser gives one and it has no window of its own, so a copy of the browser can't pass itself off as one.
- A copy of a browser that can run Web Guard, running in the background with nothing on screen (Edge's startup boost, Chrome's background apps), is left alone until it opens a window. Then Web Guard gets 5 seconds to check in before the usual warning. Firefox and other browsers that can't run Web Guard are closed as before, and so is any copy with a window on screen, including one kept always on top or on another virtual desktop.
- The warning and the Start dialog now say why a browser would be closed when Lock-In can tell: a profile without Web Guard ("Chrome profile 'Profile 2' doesn't have Web Guard. Add it there, or close that profile's windows."), Web Guard signed out or on another account in one profile, a window Web Guard can't see such as a Guest window or Chrome's profile picker, or a second copy of the browser running from its own folder. Incognito is named only when every open profile has Web Guard. Fixed: with Web Guard not allowed in Incognito in one profile, a second profile without Web Guard was described as an Incognito window.
- Fixed: the Start dialog didn't mention a browser that would be closed because one of its profiles has no Web Guard. It now runs the same check the session does, so it names that browser before you start.
- Lock-In now writes why it warned about or closed a browser to its event log (ui-events.log): which check failed, how many windows Windows and Web Guard each counted, how many Web Guard check-ins were live, and which profile folders were open ("Default", "Profile 2"; never a profile's name, an account, a page or a window title). It also notes when a session starts closing browsers, when it asks a browser to close, and whether the browser closed by itself or had to be ended. When a warned browser checks in in time and isn't closed, that's written too, with what it was warned for.

## [1.3.1] — 2026-11-25

How a session works, unchanged and now harder to get round:
- No pause button. Bail out ends a session early, and voids the whole session.
- Bail out takes five minutes, and your blocks stay on until then.
- One bail-out a day.
- Closing the window doesn't end a session. Lock-In stays in the tray and picks the session back up when reopened.
- Sessions of 45 minutes or more take a two-second hold to start.

Lock-In is still an ordinary Windows app: End task or uninstalling stops it.

Changes:
- Fixed: a program on this PC could pretend to be Web Guard and keep a browser open. Lock-In now checks with Windows that each Web Guard check-in really comes from that browser.
- Fixed: a Guest window, a second browser profile, or a browser started with its own profile folder stayed open without Web Guard. Lock-In now checks each one; a window Web Guard can't see gets the usual 10-second warning, and the browser closes.
- A browser with an Incognito window open gets the same warning and closes, unless Web Guard is allowed in Incognito there. Web Guard not being allowed in Incognito doesn't close a browser with no Incognito window open. A browser whose Web Guard has limited site access gets the warning and closes. The warning says which setting to change.
- If Web Guard stops answering during a session, the warning now comes after 35 seconds instead of 60.
- Web Guard 1.3.1: blocking YouTube also blocks youtube-nocookie.com and known Invidious sites; any blocked site is also blocked through Google Translate's proxy and in the Wayback Machine (web.archive.org). The list is a data file, updated with each release.
- Web Guard 1.3.1 also learns about a session from Lock-In on the same PC, not only from your account in Firebase.
- Fixed: moving the PC's clock forward ended a session and its Bail out early, and changing the time zone across midnight gave a second bail-out the same day. Sleep is unaffected.
- Fixed: a running session's block lists could be shortened mid-session; removals now wait for the session's end. Changing the account's data in Firebase no longer ends a session started by this version. It ends at its own end, when Bail out's five minutes are up, or if Lock-In is stopped with End task or uninstalled.
- The Pack: adding someone sends them a request; they see it and can add you back. Your online status is visible only to people you've added.
- Delete account waits until no session is running, and removes you from your friends' lists.
- Lock-In Pro isn't built. There's now a "Pro — not available yet" row in Settings, and once after your first completed session a card asks whether you'd like to hear when it is. Nothing is sold; blocking, sessions of any length, Bail out, history and the weekly goal stay free.
- Optional, off unless you turn it on in Settings: share your hours-lost answers, focus minutes, focus days and how often you bail out, counted only in totals and averages, to help find out whether Lock-In helps. If it's on, the hours-lost question comes back once, two weeks later.
- The app's file no longer contains the Windows user name of the PC it was built on.
- New [•] lock in icon, for the app, Web Guard and the phone app.
- The tray icon shows whether a session is running: a red dot while one is, a grey dot when not. It is drawn for a light or dark taskbar, as Windows is set when Lock-In starts and when a session starts or ends.
- Web Guard's toolbar icon shows the same, in place of the LOCK badge, and hovering it says "locked in" or "idle".
- A new loading screen shows while Lock-In starts.

## [1.3.0] — 2026-11-16

- A parrot companion on the desktop: it walks along the bottom of the screen, perches on a branch on the right edge, naps there during sessions, and now and then suggests one (at most every 30 minutes by default, never in quiet hours). Click it for its menu, drag it, or rub it with the right button to pet it. On by default; Show the parrot in parrot settings or Show parrot in the tray turns it off. Its settings are saved to the account (`config/companion`); the branch height slider is kept on this PC.
- Every session that blocks websites now closes browsers without Web Guard signed in to the session's account, after a 10 second warning. 1.2.10 did this only if picked at the start. Apps-only sessions close no browsers. If the browser check can't start, the session falls back to apps-only and says so.
- Web Guard from the Chrome Web Store keeps Edge and Brave open too. The warning and the start dialog say "Install Web Guard in this browser to keep using it during sessions", with a button that opens the store page in that browser, or that Web Guard is signed out or on another account.
- The web blocker takes "youtube", "YouTube.com" or a full link and shows what it will block. Labels are "During focus sessions" and "Always (even without a session)". The blocked-sites count includes always-blocked sites.
- Starting with Windows now shows the dashboard, without taking focus.
- Fixed: a session whose only blocked sites were always-blocked counted as blocking no sites.
- Fixed: Block Registry rows and buttons flickered at their bottom edge on hover; long links ran off the edge of notices.

## [1.2.10] — 2026-11-04

- Browser lockdown. If you start a session that blocks websites while Web Guard isn't answering, or another browser is open, Lock-In offers to close the browsers it can't block. They get a 10 second warning, by Windows notification if the window is hidden, then close, and close again if reopened. Anything typed and not sent in them is lost. Browsers with a working Web Guard stay open.
- It isn't airtight, and we'd rather say so. A browser Lock-In doesn't know about stays open, a second Chrome profile or a Guest window without Web Guard isn't blocked, and Incognito is only covered if you've allowed Web Guard there; Lock-In warns you when you haven't. End task still stops Lock-In, and lockdown with it.
- If Web Guard stops answering in a browser during a session that blocks sites, while online, Lock-In warns you and closes that browser until the session ends.
- "Install Web Guard" now opens Chrome rather than your default browser.
- Fixed: a blocklist term like "msedge" could also close Lock-In's own window, and apps using the same web component. It now closes Edge and nothing of Lock-In's.
- The line under Hold to Start no longer says you can't stop a session early. Bail out ends it early, and voids the whole session.
- Fixed: Web Guard blocked sites and showed LOCKED with no session running, once the app had been open for 6 hours that day. That was a leftover daily limit nothing showed or explained, and keeping Lock-In in the tray made it far easier to hit. Blocking now follows sessions only.
- Chrome extension 1.2.5 tells Lock-In on the same PC that it's running and which browser it's in. That stays on your PC.

## [1.2.9] — 2026-11-03

- Lock-In now lives in the tray, with Open and Quit. Closing the window keeps it running by default; you can turn that off in the Block Registry. During a session, closing always hides it, and Quit says "A session is running. Use Bail out." End task still stops the app.
- Starting Lock-In again shows the hidden window, and starting with Windows no longer opens a window.
- Another device can no longer stop or start a session on this PC. A session here runs until its own end or its fuse. This also ends desktop-to-desktop session mirroring.
- Fixed: a bail-out followed by Clear all blocks, or by a stop from another device, could void your next session on its first tick.
- Fixed: a bail-out fuse that burned down while the app was closed left no record. The bailed-out entry is now written the next time you open the app.
- Starting a session that blocks websites while Web Guard, the Chrome extension, is missing or has been quiet for a minute now asks first: install it, or start apps-only, where Lock-In closes your blocked apps but doesn't block sites. Offline sessions start as usual. The "Web Guard not detected" banner now appears when the extension goes quiet, not only after a restart.
- The launch-on-startup switch now shows what Windows says, and tells you when it can't find out.
- The offline pill rechecks as soon as you reconnect, and has a Retry button.
- The Clear All Blocks button now says plainly what it does.
- Calendar links are checked properly: only Google's Public URL is accepted, and a saved link that isn't one shows the connect screen instead of a broken frame.
- Lock-In itself now ends and credits a session, whether or not the window is open. A session that ends while the window is hidden or the app is closed is still recorded. It earns only the minutes the PC was awake with Lock-In running: time asleep or closed is no longer credited.
- Fixed: in the direct download, apps with "app" in their name, such as WhatsApp, were refused as protected and couldn't be blocked.
- To-dos wrap between words instead of mid-word.
- Demo accounts no longer appear on The Pack's leaderboard.
- Only the main window can drive the enforcer.
- If both the Microsoft Store and direct-download copies are installed, Lock-In now says so and names the one you're in. They don't share sessions or settings.
- The Windows download is now a single installer. If you installed an older MSI and see two Lock-In entries in Apps & Features, uninstall the one dated before 1.2.9. Your blocks and streak are safe either way.
- Chrome extension 1.2.4 blocks a site before it loads and covers blocked iframes. A session it already knows about keeps being blocked when Firebase or sign-in can't be reached, and stops at that session's end; site blocking needs a connection to learn of a session. No pause button. The session ends when the timer does, or early if you Bail out (which voids it).

## [1.2.7] — 2026-10-13

- Bail out replaces Emergency Abort. During a session you hold the control for two seconds and the session ends five minutes later, voided — no minutes, no streak, however far in you were. Blocking continues until the fuse burns down, the app gives no way to cancel or shorten it, and signing out doesn't end it. End task or uninstalling still stops Lock-In. One bail-out per day; a second press tells you how long is left. The instant clear survives only when the app cannot read the enforcer at all, so you can never be trapped by a state we cannot see.
- Sessions of 45 minutes or more now start with a two-second hold rather than a click. The line under the hold said they couldn't be stopped early, which was wrong: Bail out ends a session early, and voids it (corrected in 1.2.10). 25-minute and Micro sessions are unchanged.
- Notebook and Botanical gain a full sticker and line-art layer across all five screens — stickers straddle a card's border or sit faintly behind its content, and never cover text. Operator and Bento are unchanged.
- Fixed: the Block Registry ran off the right of the screen on smaller windows; its two columns now stack below 1100px.
- Fixed: the mission field cut off its own prompt in Botanical, whose wording is a full sentence.

## [1.2.1] — 2026-09-14

- Handles containing a dot no longer fail silently on sign-up — the app now accepts only letters, numbers and underscores, and says so when you type something else.
- Blocked apps are now closed by Lock-In itself instead of launching a PowerShell process every two seconds, so enforcement is faster and no console window flashes on screen.
- Signing up with a handle someone already has now tells you it's taken and cleans up, instead of leaving you signed in to a half-created account you can't fix.
- Background saves that fail now raise a visible notice naming exactly what didn't save — your session minutes, your history, your handle — instead of disappearing into the console.
- Delete Account now removes every handle an account owns and works even while an emergency unlock is active; previously it could silently delete nothing at all.
- Handles are stored in one canonical lowercase form, so the same name can no longer be claimed twice with different capitalisation.
- Handles are capped at 20 characters, checked before anything is saved rather than rejected afterwards.
- Sign-in and registration screens now scroll on small windows; the register button was unreachable at the default window size.
