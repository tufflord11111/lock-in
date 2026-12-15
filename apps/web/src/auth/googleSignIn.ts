/**
 * Sign in with Google on the desktop (1.4.0). OAuth 2.0 for installed apps:
 * a "Desktop app" client, PKCE (S256), and a loopback redirect to 127.0.0.1 on
 * a port Windows picks. Google's page opens in the SYSTEM browser (Rust,
 * google_oauth.rs), never in this webview. The code comes back to Rust, the
 * webview exchanges it for an id_token, and Firebase signs in with
 * GoogleAuthProvider.credential(idToken).
 *
 * The client id (and the secret Google insists on for Desktop clients) come
 * from build config, never the repo: VITE_GOOGLE_DESKTOP_CLIENT_ID and
 * VITE_GOOGLE_DESKTOP_CLIENT_SECRET in apps/web/.env.local (gitignored).
 * docs/GOOGLE_SIGNIN.md says what to create in Google Cloud Console.
 */
import type { Auth, AuthCredential, User, UserCredential } from "firebase/auth";

export const TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token";
export const AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth";

export interface GoogleClientConfig {
  clientId: string;
  clientSecret?: string;
}

/** The client from build config, or null (then the Google button isn't shown). */
export function googleClientConfig(env: Record<string, string | undefined> = import.meta.env): GoogleClientConfig | null {
  const clientId = env.VITE_GOOGLE_DESKTOP_CLIENT_ID?.trim();
  if (!clientId || !clientId.endsWith(".apps.googleusercontent.com")) return null;
  const clientSecret = env.VITE_GOOGLE_DESKTOP_CLIENT_SECRET?.trim() || undefined;
  return { clientId, clientSecret };
}

function base64url(bytes: Uint8Array): string {
  let s = "";
  for (const b of bytes) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

export function randomToken(bytes = 32): string {
  return base64url(crypto.getRandomValues(new Uint8Array(bytes)));
}

/** RFC 7636: the S256 challenge for a verifier. */
export async function pkceChallenge(verifier: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(verifier));
  return base64url(new Uint8Array(digest));
}

export function buildAuthUrl(p: { clientId: string; redirectUri: string; challenge: string; state: string }): string {
  const q = new URLSearchParams({
    client_id: p.clientId,
    redirect_uri: p.redirectUri,
    response_type: "code",
    scope: "openid email profile",
    code_challenge: p.challenge,
    code_challenge_method: "S256",
    state: p.state,
    prompt: "select_account",
  });
  return `${AUTH_ENDPOINT}?${q.toString()}`;
}

export function tokenRequestBody(p: {
  code: string;
  verifier: string;
  redirectUri: string;
  client: GoogleClientConfig;
}): URLSearchParams {
  const body = new URLSearchParams({
    code: p.code,
    client_id: p.client.clientId,
    redirect_uri: p.redirectUri,
    grant_type: "authorization_code",
    code_verifier: p.verifier,
  });
  if (p.client.clientSecret) body.set("client_secret", p.client.clientSecret);
  return body;
}

/** What the flow needs from outside, so tests can stand in for Rust, Google and Firebase. */
export interface GoogleSignInDeps {
  invoke: <T>(cmd: string, args?: Record<string, unknown>) => Promise<T>;
  fetch: typeof fetch;
  auth: Auth;
  credentialFor: (idToken: string) => AuthCredential;
  signInWithCredential: (auth: Auth, cred: AuthCredential) => Promise<UserCredential>;
  credentialFromError: (err: unknown) => AuthCredential | null;
}

export type GoogleSignInResult =
  | { kind: "signedIn" }
  | { kind: "cancelled" }
  /** The address already has a password account: ask for it once, then link (linkGoogle). */
  | { kind: "needsPassword"; email: string; pending: AuthCredential };

export class GoogleSignInError extends Error {
  constructor(public code: string) {
    super(code);
  }
}

/**
 * The browser half of the flow: Google's page in the system browser, the code
 * back through Rust's loopback, exchanged for an id_token. Null when the person
 * closed the page.
 */
export async function googleIdToken(
  client: GoogleClientConfig,
  deps: Pick<GoogleSignInDeps, "invoke" | "fetch">
): Promise<string | null> {
  const verifier = randomToken(48);
  const state = randomToken(24);
  const challenge = await pkceChallenge(verifier);
  const port = await deps.invoke<number>("google_oauth_listen");
  const redirectUri = `http://127.0.0.1:${port}`;
  const authUrl = buildAuthUrl({ clientId: client.clientId, redirectUri, challenge, state });

  let code: string;
  try {
    code = await deps.invoke<string>("google_oauth_wait", { authUrl, expectedState: state });
  } catch (err) {
    const why = String(err);
    if (why === "cancelled") return null;
    throw new GoogleSignInError(why === "timeout" ? "google/timeout" : "google/browser");
  }

  const res = await deps.fetch(TOKEN_ENDPOINT, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: tokenRequestBody({ code, verifier, redirectUri, client }),
  });
  const json = (await res.json().catch(() => null)) as { id_token?: unknown } | null;
  if (!res.ok || typeof json?.id_token !== "string") throw new GoogleSignInError("google/token-exchange");
  return json.id_token;
}

export async function signInWithGoogle(client: GoogleClientConfig, deps: GoogleSignInDeps): Promise<GoogleSignInResult> {
  const idToken = await googleIdToken(client, deps);
  if (idToken === null) return { kind: "cancelled" };

  try {
    await deps.signInWithCredential(deps.auth, deps.credentialFor(idToken));
    return { kind: "signedIn" };
  } catch (err) {
    const e = err as { code?: string; customData?: { email?: string } };
    if (e.code === "auth/account-exists-with-different-credential") {
      const pending = deps.credentialFromError(err);
      const email = e.customData?.email;
      if (pending && email) return { kind: "needsPassword", email, pending };
    }
    throw err;
  }
}

/**
 * Account deletion needs a recent sign-in. An account with only Google on it
 * has no password to type, so it confirms with Google again: same browser flow,
 * then reauthenticateWithCredential. "cancelled" when the page was closed.
 */
export async function reauthWithGoogle(
  client: GoogleClientConfig,
  user: User,
  deps: Pick<GoogleSignInDeps, "invoke" | "fetch" | "credentialFor"> & {
    reauthenticateWithCredential: (user: User, cred: AuthCredential) => Promise<UserCredential>;
  }
): Promise<"done" | "cancelled"> {
  const idToken = await googleIdToken(client, deps);
  if (idToken === null) return "cancelled";
  await deps.reauthenticateWithCredential(user, deps.credentialFor(idToken));
  return "done";
}

/** How a signed-in account can confirm itself again: by password, by Google, or both. */
export function reauthMethods(providerIds: readonly string[]): { password: boolean; google: boolean } {
  return { password: providerIds.includes("password"), google: providerIds.includes("google.com") };
}

/** The password step: sign in to the existing account, then add Google to it. */
export async function linkGoogle(
  email: string,
  password: string,
  pending: AuthCredential,
  deps: {
    auth: Auth;
    signInWithEmailAndPassword: (auth: Auth, email: string, password: string) => Promise<UserCredential>;
    linkWithCredential: (user: UserCredential["user"], cred: AuthCredential) => Promise<UserCredential>;
  }
): Promise<void> {
  const { user } = await deps.signInWithEmailAndPassword(deps.auth, email, password);
  await deps.linkWithCredential(user, pending);
}

export function googleErrorMessage(err: unknown): string {
  const code = (err as { code?: string })?.code ?? "";
  if (code === "google/timeout") return "Google sign-in timed out. Try again.";
  if (code === "google/browser") return "Couldn't open your browser for Google sign-in.";
  if (code === "google/token-exchange") return "Google sign-in didn't complete. Try again.";
  if (code === "auth/network-request-failed") return "Network error. Check your connection and retry.";
  if (code === "auth/operation-not-allowed") return "Google sign-in isn't turned on for Lock-In yet.";
  if (code === "auth/invalid-credential") return "Google sign-in didn't complete. Try again.";
  if (code === "auth/user-mismatch") return "That Google account isn't the one signed in here. Pick the same account and try again.";
  return "Google sign-in failed. Try again, or use your email and password.";
}
