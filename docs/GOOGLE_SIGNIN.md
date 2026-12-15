# Sign in with Google on the desktop (1.4.0): what to set up

Nothing in this file has been done. Everything below is for the founder, by hand. PowerShell lines are one per line,
with no `&&`.

## How it works (so the settings make sense)

1. Lock-In opens a listener on `127.0.0.1` on a random port Windows picks (Rust, `google_oauth.rs`).
2. It opens Google's consent page in the **default browser** (never inside the app's webview), with PKCE (S256),
   a random `state` and `redirect_uri=http://127.0.0.1:<port>`.
3. Google sends the browser back to that address with a code. Lock-In checks `state`, shows "You're signed in",
   and exchanges the code (plus the PKCE verifier) at `https://oauth2.googleapis.com/token` for an `id_token`.
4. Firebase signs in with `GoogleAuthProvider.credential(idToken)`. An account that already has a password for
   the same email is asked for that password once, and Google is linked to it.

Email and password sign-in is unchanged. Without a client id in the build, the Google button doesn't appear.

## 1. Google Cloud Console: the OAuth client

Use the **same Google Cloud project as Firebase: `synchrofocus-ac0f2`**. Firebase then accepts the id_token
without any extra allow-listing.

1. <https://console.cloud.google.com/> → pick project **synchrofocus-ac0f2**.
2. **Google Auth Platform → Branding** (older consoles: APIs & Services → OAuth consent screen). If Firebase's
   Google sign-in was ever turned on, this already exists; check it:
   - App name: **Lock-In**. User support email: yours. Logo optional (a logo means Google reviews the branding).
   - Authorized domains: `lockinme.com` (and `synchrofocus-ac0f2.firebaseapp.com`, which Firebase adds).
   - Developer contact email: yours.
3. **Google Auth Platform → Data access**: the scopes are only `openid`, `.../auth/userinfo.email` and
   `.../auth/userinfo.profile`. These are non-sensitive, so no verification is needed for them.
4. **Google Auth Platform → Audience**: User type **External**; publishing status **In production**. While it is
   "Testing", only the test users you list can sign in, and their sign-ins expire after 7 days.
5. **Google Auth Platform → Clients → Create client**:
   - Application type: **Desktop app**
   - Name: `Lock-In desktop`
   - There is no redirect URI to enter: Desktop clients accept `http://127.0.0.1` on any port.
6. Copy the **Client ID** (`…apps.googleusercontent.com`) and the **Client secret** (`GOCSPX-…`).

About the secret: Google's token endpoint asks Desktop clients for it, and Google's own documentation says a
Desktop app's secret can't be kept confidential (it ships inside the app). PKCE is what protects the exchange.
It is still kept out of the repo: it lives only in your local build config (next step).

## 2. Put the client into the build (never into git)

`apps/web/.env.local` is ignored by git (`.gitignore`: `.env.local`, `.env.*`). Vite reads it when building the
desktop app's web bundle. Use `ascii`: PowerShell 5.1's `utf8` writes a byte-order mark that would hide the first
variable from Vite.

```powershell
Set-Content -Encoding ascii C:\dev\lock-in-desktop-14\apps\web\.env.local "VITE_GOOGLE_DESKTOP_CLIENT_ID=PASTE_CLIENT_ID_HERE"
```
```powershell
Add-Content -Encoding ascii C:\dev\lock-in-desktop-14\apps\web\.env.local "VITE_GOOGLE_DESKTOP_CLIENT_SECRET=PASTE_CLIENT_SECRET_HERE"
```

Check git doesn't see it (this should print nothing):
```powershell
git -C C:\dev\lock-in-desktop-14 status --porcelain apps/web/.env.local
```

Every machine that builds a release needs the same file. Without it the build still works and simply has no
Google button.

## 3. Firebase console

1. <https://console.firebase.google.com/project/synchrofocus-ac0f2/authentication/providers> → **Google** →
   **Enable** (if it isn't), set the support email, Save.
2. Only if you created the Desktop client in a *different* Google Cloud project: in that same Google provider
   panel, under **Allowlist client IDs from external projects**, add the client ID. Not needed when it's in
   `synchrofocus-ac0f2`.
3. **Authentication → Settings → User account linking**: keep **Link accounts that use the same email** (the
   default). With it, a Google sign-in for an address that already has a Lock-In password either links on its own
   or returns `auth/account-exists-with-different-credential`, which the app handles by asking for the password
   once and linking.

## 4. Try it (dev build)

```powershell
cd C:\dev\lock-in-desktop-14\apps\desktop
```
```powershell
pnpm tauri dev
```

On the sign-in screen: **Continue with Google** → your browser opens Google → pick the account → the tab says
"You're signed in to Lock-In" → the app signs in. A brand-new Google account goes through the usual "pick a
handle" step. Closing the Google tab without choosing gives up after 5 minutes; pressing Cancel on Google's page
returns at once.

## What is in the repo and what isn't

| Item | Where |
|---|---|
| Loopback listener, opening the browser | `apps/desktop/src-tauri/src/google_oauth.rs` (only opens `accounts.google.com/o/oauth2/v2/auth` back to its own port) |
| PKCE, token exchange, Firebase credential, linking | `apps/web/src/auth/googleSignIn.ts` |
| Button and the one-time password step | `apps/web/src/auth/GoogleButton.tsx` |
| CSP | `connect-src` gains `https://oauth2.googleapis.com` only |
| Client id and secret | **not in the repo**: `apps/web/.env.local` on the build machine |
