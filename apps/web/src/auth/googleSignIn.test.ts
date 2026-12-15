import { readFileSync } from "node:fs";
import { createHash } from "node:crypto";
import { describe, expect, it, vi } from "vitest";
import type { Auth, AuthCredential, User, UserCredential } from "firebase/auth";
import {
  AUTH_ENDPOINT, TOKEN_ENDPOINT, buildAuthUrl, googleClientConfig, linkGoogle, pkceChallenge, reauthMethods, reauthWithGoogle, signInWithGoogle,
  tokenRequestBody, type GoogleSignInDeps,
} from "./googleSignIn";

const CLIENT = { clientId: "123-abc.apps.googleusercontent.com", clientSecret: "GOCSPX-test" };
const auth = {} as Auth;

function deps(over: Partial<GoogleSignInDeps> & { code?: string | Error; tokenOk?: boolean } = {}) {
  const calls: { cmd: string; args?: Record<string, unknown> }[] = [];
  const fetchMock = vi.fn(async (_url: unknown, _init?: unknown) =>
    new Response(JSON.stringify(over.tokenOk === false ? { error: "invalid_grant" } : { id_token: "the-id-token" }), {
      status: over.tokenOk === false ? 400 : 200,
    })
  );
  const d: GoogleSignInDeps = {
    invoke: (async (cmd: string, args?: Record<string, unknown>) => {
      calls.push({ cmd, args });
      if (cmd === "google_oauth_listen") return 51234;
      if (cmd === "google_oauth_wait") {
        if (over.code instanceof Error) throw over.code.message;
        return over.code ?? "the-code";
      }
      throw new Error(cmd);
    }) as GoogleSignInDeps["invoke"],
    fetch: fetchMock as unknown as typeof fetch,
    auth,
    credentialFor: (idToken) => ({ providerId: "google.com", idToken }) as unknown as AuthCredential,
    signInWithCredential: vi.fn(async () => ({}) as UserCredential),
    credentialFromError: () => ({ providerId: "google.com" }) as AuthCredential,
    ...over,
  };
  return { d, calls, fetchMock };
}

describe("config", () => {
  it("needs a Desktop client id; the secret is optional; nothing is read from the repo", () => {
    expect(googleClientConfig({})).toBeNull();
    expect(googleClientConfig({ VITE_GOOGLE_DESKTOP_CLIENT_ID: "not-a-client" })).toBeNull();
    expect(googleClientConfig({ VITE_GOOGLE_DESKTOP_CLIENT_ID: CLIENT.clientId })).toEqual({ clientId: CLIENT.clientId });
    expect(
      googleClientConfig({ VITE_GOOGLE_DESKTOP_CLIENT_ID: CLIENT.clientId, VITE_GOOGLE_DESKTOP_CLIENT_SECRET: "s" })
    ).toEqual({ clientId: CLIENT.clientId, clientSecret: "s" });
  });
  it("no client id or secret is committed", () => {
    for (const f of ["./googleSignIn.ts", "./GoogleButton.tsx", "../vite-env.d.ts"]) {
      const src = readFileSync(new URL(f, import.meta.url), "utf8");
      expect(src).not.toMatch(/\d+-[a-z0-9]{20,}\.apps\.googleusercontent\.com/);
      expect(src).not.toMatch(/GOCSPX-/);
    }
  });
});

describe("PKCE and the consent URL", () => {
  it("S256 challenge is base64url(sha256(verifier)), unpadded", async () => {
    for (const v of ["a-verifier-of-43-characters-xxxxxxxxxxxxxxx", "another_one~with.allowed-chars-0123456789AB"]) {
      const c = await pkceChallenge(v);
      expect(c).toBe(createHash("sha256").update(v).digest("base64url"));
      expect(c).not.toMatch(/[=+/]/);
    }
  });
  it("asks Google for a code back to the loopback port, with PKCE and state", () => {
    const url = new URL(buildAuthUrl({ clientId: CLIENT.clientId, redirectUri: "http://127.0.0.1:51234", challenge: "c", state: "s" }));
    expect(`${url.origin}${url.pathname}`).toBe(AUTH_ENDPOINT);
    expect(Object.fromEntries(url.searchParams)).toMatchObject({
      client_id: CLIENT.clientId, redirect_uri: "http://127.0.0.1:51234", response_type: "code",
      scope: "openid email profile", code_challenge: "c", code_challenge_method: "S256", state: "s",
    });
  });
  it("the token request carries the verifier and, when configured, the secret", () => {
    const b = tokenRequestBody({ code: "x", verifier: "v", redirectUri: "http://127.0.0.1:1", client: { clientId: "id" } });
    expect(b.get("code_verifier")).toBe("v");
    expect(b.get("grant_type")).toBe("authorization_code");
    expect(b.has("client_secret")).toBe(false);
    expect(tokenRequestBody({ code: "x", verifier: "v", redirectUri: "r", client: CLIENT }).get("client_secret")).toBe("GOCSPX-test");
  });
});

describe("the flow", () => {
  it("listen → system browser → code → id_token → Firebase credential", async () => {
    const { d, calls, fetchMock } = deps();
    await expect(signInWithGoogle(CLIENT, d)).resolves.toEqual({ kind: "signedIn" });
    expect(calls.map((c) => c.cmd)).toEqual(["google_oauth_listen", "google_oauth_wait"]);
    const wait = calls[1].args!;
    const authUrl = new URL(wait.authUrl as string);
    expect(authUrl.searchParams.get("redirect_uri")).toBe("http://127.0.0.1:51234");
    expect(authUrl.searchParams.get("state")).toBe(wait.expectedState);
    expect((wait.expectedState as string).length).toBeGreaterThanOrEqual(16);

    const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect(url).toBe(TOKEN_ENDPOINT);
    const body = init.body as URLSearchParams;
    expect(body.get("code")).toBe("the-code");
    expect(body.get("redirect_uri")).toBe("http://127.0.0.1:51234");
    // The verifier sent is the one the challenge in the URL was made from.
    expect(await pkceChallenge(body.get("code_verifier")!)).toBe(authUrl.searchParams.get("code_challenge"));
    expect(d.signInWithCredential).toHaveBeenCalledWith(auth, { providerId: "google.com", idToken: "the-id-token" });
  });

  it("closing Google's page is a quiet cancel", async () => {
    const { d } = deps({ code: new Error("cancelled") });
    await expect(signInWithGoogle(CLIENT, d)).resolves.toEqual({ kind: "cancelled" });
  });

  it("a timeout or a failed exchange is an error, and nothing signs in", async () => {
    const t = deps({ code: new Error("timeout") });
    await expect(signInWithGoogle(CLIENT, t.d)).rejects.toMatchObject({ code: "google/timeout" });
    const x = deps({ tokenOk: false });
    await expect(signInWithGoogle(CLIENT, x.d)).rejects.toMatchObject({ code: "google/token-exchange" });
    expect(x.d.signInWithCredential).not.toHaveBeenCalled();
  });

  it("account-exists-with-different-credential asks for the password once", async () => {
    const err = Object.assign(new Error("exists"), {
      code: "auth/account-exists-with-different-credential",
      customData: { email: "kim@example.com" },
    });
    const { d } = deps({ signInWithCredential: vi.fn(async () => { throw err; }) });
    const r = await signInWithGoogle(CLIENT, d);
    expect(r).toMatchObject({ kind: "needsPassword", email: "kim@example.com" });
  });

  it("other Firebase errors are passed on", async () => {
    const err = Object.assign(new Error("x"), { code: "auth/network-request-failed" });
    const { d } = deps({ signInWithCredential: vi.fn(async () => { throw err; }) });
    await expect(signInWithGoogle(CLIENT, d)).rejects.toBe(err);
  });

  it("linking: sign in with the password, then add the Google credential to that user", async () => {
    const user = { uid: "kim" };
    const signIn = vi.fn(async () => ({ user }) as unknown as UserCredential);
    const link = vi.fn(async () => ({}) as UserCredential);
    const pending = { providerId: "google.com" } as AuthCredential;
    await linkGoogle("kim@example.com", "pw", pending, { auth, signInWithEmailAndPassword: signIn, linkWithCredential: link });
    expect(signIn).toHaveBeenCalledWith(auth, "kim@example.com", "pw");
    expect(link).toHaveBeenCalledWith(user, pending);
  });

  it("a wrong password links nothing", async () => {
    const link = vi.fn();
    await expect(
      linkGoogle("kim@example.com", "bad", {} as AuthCredential, {
        auth,
        signInWithEmailAndPassword: vi.fn(async () => { throw Object.assign(new Error("x"), { code: "auth/invalid-credential" }); }),
        linkWithCredential: link,
      })
    ).rejects.toMatchObject({ code: "auth/invalid-credential" });
    expect(link).not.toHaveBeenCalled();
  });
});

describe("the Login screen", () => {
  it("keeps email and password, and adds Google below them", () => {
    const login = readFileSync(new URL("../screens/Login.tsx", import.meta.url), "utf8");
    expect(login).toContain("onLogin(email.trim(), password)");
    expect(login.indexOf("<GoogleSignIn")).toBeGreaterThan(login.indexOf('id="auth-submit"'));
  });
});

describe("confirming a Google-only account before it is deleted", () => {
  const user = { uid: "kim" } as User;

  it("runs the same browser flow, then re-authenticates the signed-in user with Google's id_token", async () => {
    const { d, calls } = deps();
    const reauth = vi.fn(async () => ({}) as UserCredential);
    await expect(reauthWithGoogle(CLIENT, user, { ...d, reauthenticateWithCredential: reauth })).resolves.toBe("done");
    expect(calls.map((c) => c.cmd)).toEqual(["google_oauth_listen", "google_oauth_wait"]);
    expect(reauth).toHaveBeenCalledWith(user, { providerId: "google.com", idToken: "the-id-token" });
    expect(d.signInWithCredential).not.toHaveBeenCalled();
  });

  it("closing Google's page re-authenticates nothing", async () => {
    const { d } = deps({ code: new Error("cancelled") });
    const reauth = vi.fn();
    await expect(reauthWithGoogle(CLIENT, user, { ...d, reauthenticateWithCredential: reauth })).resolves.toBe("cancelled");
    expect(reauth).not.toHaveBeenCalled();
  });

  it("a different Google account is refused by Firebase and passed on", async () => {
    const { d } = deps();
    const reauth = vi.fn(async () => { throw Object.assign(new Error("x"), { code: "auth/user-mismatch" }); });
    await expect(reauthWithGoogle(CLIENT, user, { ...d, reauthenticateWithCredential: reauth })).rejects.toMatchObject({
      code: "auth/user-mismatch",
    });
  });

  it("offers a password only to accounts that have one, and Google only to accounts with Google", () => {
    expect(reauthMethods(["password"])).toEqual({ password: true, google: false });
    expect(reauthMethods(["google.com"])).toEqual({ password: false, google: true });
    expect(reauthMethods(["password", "google.com"])).toEqual({ password: true, google: true });
  });
});
