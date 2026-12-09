# Chrome Web Store submission — Lock-In Web Guard 1.3.3

Everything the developer dashboard asks for on this update, in one place.
Paste each block into the matching field.

## Package

| | |
|---|---|
| Item | Lock-In Web Guard (`pcmcaccnegefcjhdabjjfhaakjfeocea`) |
| Version | 1.3.3 |
| Zip | `apps/extension/lock-in-extension-v1.3.3.zip` (built from `dist/`, not committed — `*.zip` is git-ignored) |
| SHA256 | not built yet: fill in when the 1.3.3 zip is built (1.3.2's was `4bdff1ab…7198b`, 85,278 bytes, 16 entries) |
| Permissions | `storage`, `webNavigation`, `alarms`, `declarativeNetRequestWithHostAccess` |
| Host permissions | `<all_urls>` |

If you rebuild the zip, update the SHA256 above. Entry names must use `/`
separators (the old v1.2.0 zip used `\`, which Chrome can unpack wrongly).
PowerShell's `Compress-Archive` writes `\` on Windows, so this zip is built by
`scripts`-free Node instead; verify with any unzip tool that the entries read
`assets/index.js`, not `assets\index.js`, and that `manifest.json` sits at the
root rather than inside a `dist/` folder.

## Store listing text

Put this line in the description. Never write "no override": the fuse and End
task are real ways out, and the listing must not claim otherwise.

> No pause button. The session ends when the timer does, or early if you Bail out (which voids it).

## What changed since the published version (1.0.7)

For the reviewer's "what's new", and for your own record:

- **1.2.1** — open-tab upload removed. The extension no longer reads or
  transmits the user's open tabs; the database rules reject the field.
- **1.2.2** — session blocklist read from the user's own record rather than a
  shared node, so one user's session can no longer set another's blocklist.
- **1.2.3** — the guard state (blocklist, session flag, session end time) is
  mirrored into `chrome.storage.local` so a suspended service worker restores
  it on wake instead of falling back to defaults.

> **Known issue in 1.2.3, fixed in 1.2.7:** the restore in the bullet above
> does not reliably take effect before the first navigation after the worker
> wakes, so blocking can lapse until the next server snapshot arrives. It is a
> regression in a resilience path only — blocking with a live connection is
> unaffected — but do not describe 1.2.3 as fixing offline enforcement.

- **1.2.4** — sites are blocked by `declarativeNetRequest` rules, so a blocked
  page no longer paints first and blocked iframes are covered. Rules survive the
  worker being suspended and a browser restart. A momentary missing auth state no
  longer clears the blocks; only signing out does. The session's end is a timed
  alarm, so blocking stops on time offline. The popup paints from saved state. A
  dead unlock message handler is gone.

- **1.2.5** — every 30 s the extension tells the Lock-In desktop app on the same PC
  that it is running, which browser it is in, whether it is allowed in private
  windows, and which account it is signed in to. This goes to `127.0.0.1` only and
  never leaves the PC. No new permission.

- **1.2.5** also removes a hidden daily limit: once the Lock-In app had been open for 6
  hours in a day, the extension blocked sites with no session running. Nothing showed or
  explained it. Blocking now follows sessions only.

- **1.3.1** — a session started by Lock-In 1.3.1 keeps blocking until its end time,
  or until its Bail out countdown has run out, even if the account's session flags
  are switched off in the meantime; a new session can start at any time. While a
  session runs, its blocked sites only grow (removals wait for its end), and
  signing out of the extension or into another account mid-session keeps that
  session's blocks until it ends. No new permission.

- **1.3.1** also: blocking YouTube also blocks youtube-nocookie.com and known Invidious
  sites, and any blocked site is also blocked through Google Translate's proxy and in
  the Wayback Machine (web.archive.org); the list is a data file in the package. It also
  blocks for a session that the Lock-In desktop app on the same PC reports in its reply
  to the 127.0.0.1 check-in, even if Firebase can't be reached. No new permission.
  (1.2.6 was built but never uploaded; its changes ship in 1.3.1.)

- **1.3.2** — check-ins to the Lock-In desktop app on the same PC go one at a time,
  so each one reports whether blocking is on after the app's reply to the one before
  it has been acted on. A change in the account's session state sends a check-in at
  once. No new permission, nothing new sent.

- **1.3.2** also:
  - **Wayback Machine:** archived pages of a blocked site (web.archive.org) are blocked before they load, however many sites are blocked. 1.3.1's single archive rule was too large for Chrome once four or more sites were blocked, so it is split into as many rules as Chrome accepts.
  - **Check-ins:** a check-in goes out at most 300 ms after a change, and the 15-second check-in always goes out, so a stream of account changes can't hold check-ins back.
  - **Account changes:** an account change that doesn't affect blocking no longer redoes the blocking rules.
  - **Toolbar icon:** set only when it changes between locked and idle.
  - **Console:** the background console no longer prints the account id.

  No new permission, nothing new sent.

- **1.3.3** — the extension listens only to the parts of the account it blocks from
  (session state, the session flag, the block lists, manual lock and emergency
  unlock) instead of the whole account, so it downloads less. Session times are
  server time and are read with Firebase's estimate of this PC's clock offset, so a
  PC clock set wrong neither ends a session's blocking early nor holds it late. A
  session started on the Lock-In Android app blocks the same way as one started on
  the desktop. Signing in to Google works while YouTube is blocked: the one step
  of Google's sign-in on `accounts.youtube.com/accounts/` is let through, and
  YouTube itself stays blocked. No new permission, nothing new sent.

**Review:** a new permission plus `web_accessible_resources` means a full review.
Plan on days. `declarativeNetRequestWithHostAccess` adds no install warning of
its own, so existing users are not asked to re-approve on update. `block.html`
becoming web-accessible means a page could detect that the extension is
installed; low risk, and worth saying if asked.

## Store listing → Privacy practices

### Single purpose

> Lock-In Web Guard blocks websites on the user's own blocklist during a Lock-In focus session. The session is started from the Lock-In desktop app or the Lock-In web app, and the extension enforces it in Chrome by redirecting blocked sites to a local block page. The session's end time is read from the user's own record and compared against the device clock, so blocking stops by itself the moment the session expires even if the browser never hears from the server again — nothing keeps a user locked out after their session is over.

### Permission justifications

**storage**

> Stores the signed-in Lock-In user ID locally so the extension stays signed in across browser restarts. No browsing data is stored.

**webNavigation**

> Detects navigation to a blocked site before the page loads, so the tab goes straight to the local block page instead of briefly loading the distracting site. Navigation addresses are checked in memory against the user's blocklist and are never stored or transmitted.

**alarms**

> Manifest V3 service workers are suspended when idle. A periodic alarm keeps the extension's connection to the user's Lock-In account alive and updates the extension's check-in time, and a one-shot alarm at the session's end time removes the blocking rules on time, including offline.

**declarativeNetRequestWithHostAccess**

> Blocks the sites on the user's own blocklist during a focus session, and their permanent blocks, by redirecting them to the extension's local block page before the request is sent, so a blocked page never loads. Rules name only the domains the user chose. This is the API Chrome recommends for blocking under Manifest V3. It is used with the existing host access and adds no access of its own.

**Host permission `<all_urls>`**

> The blocklist is defined entirely by the user, so the extension cannot know in advance which sites it must check. The same access lets it tell the Lock-In desktop app on the user's own PC, at 127.0.0.1 only, that it is running; that local message names the browser and the signed-in account and carries no browsing data. It compares the hostname of pages the user opens against that personal list, and on a match during an active session redirects the tab to a local block page. The same host access lets it connect to the user's Lock-In account (Firebase) to read that blocklist and the session state. The extension has no content scripts and does not request the scripting permission, so it never reads page content, the DOM, cookies or form data. No browsing data is transmitted or stored off the device.

### Remote code

> No, I am not using remote code. All JavaScript, including the Firebase SDK, is bundled in the package.

### Data usage

Tick:

- [x] **Authentication information** — the email and password entered in the popup are sent to Firebase Authentication to sign in. This is the only category that applies.

Nothing else is collected. The extension has no content scripts, does not
request `scripting` or `tabs`, and never reads page content, the DOM, cookies
or form data.

Leave unticked:

- [ ] Health information
- [ ] Financial and payment information
- [ ] Personal communications
- [ ] Location
- [ ] Web history — page addresses are compared in memory and never transmitted. **Open-tab upload was removed in 1.2.1**: the extension no longer writes `openTabs` (domain, title, favicon) to the database, the field is rejected outright by the database rules, and no build since contains the code. Verified absent from this package.
- [ ] User activity
- [ ] Website content

Tick all three certifications:

- [x] I do not sell or transfer user data to third parties, outside of the approved use cases
- [x] I do not use or transfer user data for purposes that are unrelated to my item's single purpose
- [x] I do not use or transfer user data to determine creditworthiness or for lending purposes

> The listing for 1.0.7 was declared when that version uploaded open-tab domains. That upload was removed in 1.2.1. If **Web history**, **User activity** or **Personally identifiable information** are ticked on the current listing, untick them for this submission: the only remaining category is **Authentication information**.

### Privacy policy URL

```
https://lockinme.com/privacy
```

## Distribution → Test instructions

A test account is required: every feature sits behind sign-in, and signed
out the extension blocks nothing.

Before submitting:

1. Create the test account through the popup's **Create account** link or at
   https://lock-in-mobile.vercel.app/#register, so it gets a normal profile.
   Extension 1.2.3 sends no heartbeat for an account without one.
2. Do not remove `youtube.com` from its default blocklist, or step 6 below
   will not trigger.
3. Run the seven steps yourself once with the zipped build (1.2.3).
4. Replace the two placeholder credential lines.

Paste into the **Test instructions** field:

> Lock-In Web Guard is the browser companion to the Lock-In focus app. It blocks sites on the user's blocklist only while a focus session is running. Sessions are started from the Lock-In desktop app or the Lock-In web app; the extension enforces that state and does nothing on its own, by design. No desktop install is needed to test.
>
> **Test account**
> Email: `REPLACE_WITH_TEST_EMAIL`
> Password: `REPLACE_WITH_TEST_PASSWORD`
>
> **Steps**
> 1. Install the extension, click its icon, and sign in with the test account above. (Or click **Create account** in the popup to register your own.)
> 2. The popup shows **UNLOCKED** with the note "No active session. Start one from the Lock-In desktop app or at lock-in-mobile.vercel.app".
> 3. In a normal tab, open `https://lock-in-mobile.vercel.app` and sign in with the same account.
> 4. Leave the duration at 25 minutes and press **Start 25 min session**.
> 5. Return to the extension popup and click **Manual Sync**. The status shows **LOCKED**.
> 6. Open a new tab and go to `youtube.com`. The tab is redirected to the extension's local block page. YouTube is on the default blocklist, so no setup is needed.
> 7. Press **End session** in the web app. The popup returns to **UNLOCKED** and sites load normally.
>
> Note: sign-out is disabled in the popup while a session is active ("SESSION ACTIVE — LOGOUT DISABLED"). End the session first.
>
> **Data handling:** the extension sends the email and password to Firebase Authentication to sign in, and writes a heartbeat (timestamp, extension version, online status) to the user's own record. It reads that user's own blocklist and session state. Page addresses are evaluated locally in memory and never uploaded. It does not collect browsing history or open tabs.

## Install warnings users will see

For reference when answering reviewer questions:

- `<all_urls>` — "Read and change all your data on all websites"
- `webNavigation` — "Read your browsing history"

Removing `tabs` did not remove the browsing-history warning; `webNavigation`
shows the same text. Both are explained in the justifications above.
