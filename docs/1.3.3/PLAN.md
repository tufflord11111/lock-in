# Lock-In 1.3.3: plan

## Web Guard: let Google sign-in through accounts.youtube.com

**Status (8 Dec 2026): done on `release-1.3.3`.** One change from the proposal below: the allow rule's filter is `|https://accounts.youtube.com/accounts/`, case-sensitive (HTTPS, that host only, no subdomains), not `||accounts.youtube.com/accounts/`. `isSignInHop` matches the same, with no port. The manual check below is still to do.

### What happens

With YouTube blocked during a session, a Google sign-in can land on Web Guard's block page partway through. This was seen on a passkey challenge on accounts.google.com, continuing to passwords.google.com.

Google's sign-in passes through `accounts.youtube.com/accounts/…` to set the YouTube sign-in cookie: `SetSID`, `CheckConnection` and similar. It does this as a redirect step in the page and in hidden frames. Rule #1 blocks youtube.com and every subdomain for main frames and sub frames, so it catches that step. `guardNavigation` catches it too.

### What was checked

The check, done on 2026-12-05, used the real rule builder (`buildRules`, `archiveRules`, `withMirrors`, `mirrors.json`) for a session blocking tiktok.com and youtube.com:
- The **only** false match among the URLs tested is `accounts.youtube.com`, by rule #1 and by `guardNavigation`.
- These URLs aren't matched by any rule:
  - passwords.google.com, accounts.google.com, myaccount.google.com;
  - a google.com search for "youtube" and translate.google.com;
  - the Chrome Web Store, lockinme.com, github.com, github-com.translate.goog;
  - archived github.com pages with "youtube.com" in the path.
- **Web Guard 1.3.1 builds the same rules**, so this isn't new in 1.3.2.

### Proposal

1. **An allow rule.** When youtube.com, or a parent of it, is in the enforced session or permanent list, and `accounts.youtube.com` isn't listed itself, add one rule:

   ```js
   {
     id: 2000,            // outside the session 1-999 and permanent 1000-1999 ranges
     priority: 2,         // above the redirect rules (priority 1)
     action: { type: "allow" },
     condition: {
       urlFilter: "||accounts.youtube.com/accounts/",
       isUrlFilterCaseSensitive: false,
       resourceTypes: ["main_frame", "sub_frame"],
     },
   }
   ```

   Use `allow`, not `allowAllRequests`, so only that request is let through and nothing that frame loads afterwards.
2. **The same exception in `guardNavigation`.** A shared `isSignInHop(url)` returns true for `https://accounts.youtube.com/accounts/…` only, and is checked before `isBlockedWithMirrors`. Without it, the page check would still send the tab to the block page.
3. **`sameRules`** needs no change. It compares ids and filters, and the allow rule's urlFilter is part of that.

### Why it's safe

- That path on `accounts.youtube.com` only sets cookies and redirects. It serves no videos or other YouTube content.
- Its `continue=` address is a new request, which the block rules check again, so a hop on to `www.youtube.com` is still blocked.
- The allowance is one host and one path. `www.youtube.com`, `m.youtube.com`, any other subdomain and `accounts.youtube.com` outside `/accounts/` stay blocked.
- If the user blocks `accounts.youtube.com` themselves, the rule isn't added.

### Tests

In `dnrRules.test.mjs` and `mirrors.test.mjs`, with the real `mirrors.json`:
- **Allowed** (the allow rule outranks rule #1, and `guardNavigation` doesn't redirect):
  - `https://accounts.youtube.com/accounts/SetSID?…&continue=https%3A%2F%2Fpasswords.google.com%2F`
  - `https://accounts.youtube.com/accounts/CheckConnection?…`
- **Still blocked:**
  - `https://www.youtube.com/watch?v=x`, `https://m.youtube.com/`
  - `https://accounts.youtube.com/watch?v=x` and `https://accounts.youtube.com/`
  - the youtube-nocookie, Invidious, translate.goog and Wayback controls
- **No allow rule** when YouTube isn't blocked, or when the list contains `accounts.youtube.com`.
- **The ids** stay clear of the archive ranges (`ARCHIVE_RULES_MAX`).

### Manual check

- In a test profile with Web Guard on the test account, start a session blocking tiktok.com and youtube.com.
- Sign in to Google (a passkey, then passwords.google.com): there's no block page.
- Then open youtube.com: it's blocked.
