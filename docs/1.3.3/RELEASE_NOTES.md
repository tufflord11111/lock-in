# Lock-In 1.3.3

What's changed since 1.3.2, for the GitHub release and the updater's notes.
The updater's text is the CHANGELOG's `[1.3.3]` section; this is the longer version.

## Start a session on your phone and your PC locks too, when it's online

With the Lock-In Android app 0.5 or later on the same account, a session you start on your phone now
locks your PC as well, as long as Lock-In is running on the PC and it's online.

- Your PC blocks the apps you've approved on it, and Web Guard blocks your phone's sites plus your
  PC's own list.
- The countdown on the PC shows the session: "started on your other device. it ends here at the
  same time."
- Browsers without Web Guard close too. Nobody chose that on the PC, so Lock-In first shows
  "closing browsers in 30s" with the browsers it would close, and a "close now" button. Then the
  usual 10-second warning per browser follows. If the PC has no sites on its list, or Lock-In can't
  check its browsers, the session blocks apps only.
- Starting a session on the PC while one from your phone is running joins it: same end time, and
  the PC's blocked sites are added to it. Nothing is taken out.
- The PC still locks for at most 240 minutes. For a longer session the dashboard says when the
  laptop lock ends and when the session does, and that session won't lock the PC again.

It works the other way too: a session started on the PC shows on the phone. Until the phone is woken
by the server, the phone picks it up when the app opens or its own checks next run.

## One Bail out a day, across your devices

- You get one Bail out per day on your account, not per device.
- A Bail out on your phone shows on the PC with its countdown ("Bailing out from your phone · 4:12 left")
  and the session ends on both at the same time, after the usual five minutes. Until then the PC
  stays locked, and its own Bail out says today's is used. With five minutes or less left in the
  session, the Bail out stays on the phone and the session ends at its time.

## Times that agree everywhere

Session start and end times now come from the server's clock. A PC whose clock is set wrong no longer
ends a session early or keeps it going late, in the app or in Web Guard.

## Emergency disarm stays on this PC

- An emergency disarm still stops blocking on this PC only. It doesn't end a session running on
  your phone.
- While it holds, sessions from your other devices don't lock this PC. The dashboard says so, and
  starting a session on the PC joins the one that's running.
- When the disarm switches off a session the PC started, the phone following it keeps blocking to
  its own end and says "Your PC stopped locking early."

## Web Guard 1.3.3

- **Google sign-in works while YouTube is blocked.** One step of Google's sign-in passes through
  accounts.youtube.com, and blocking YouTube used to stop it partway with the block page. That one
  step is let through now. YouTube itself, its other pages and its copies (youtube-nocookie,
  Invidious, Google Translate, the Wayback Machine) stay blocked. If you block accounts.youtube.com
  yourself, it stays blocked.
- Blocks sites for a session started on your phone, the same way as one started on the PC.
- Downloads less: it listens only to the parts of your account it blocks from, not the whole
  account.
- No new permission.

## Fixes

- Once a day Lock-In cleared the minutes-today count of every device on your account, which also
  removed your phone's entry. Each device now resets only its own.
- History says which kind of device a session came from. A session followed from another device
  is recorded once, by the device that started it.

## Good to know

- The PC has to be on, signed in and online to pick up a session from your phone. If it's offline,
  it locks when it comes back online, if the session is still running.
- End task or uninstalling still stops Lock-In on the PC.
- Update the PC before, or together with, the Android app 0.5.
