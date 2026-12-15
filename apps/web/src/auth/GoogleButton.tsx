import { useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { auth } from "@lock-in/firebase";
import {
  GoogleAuthProvider,
  linkWithCredential,
  signInWithCredential,
  signInWithEmailAndPassword,
  type AuthCredential,
} from "firebase/auth";
import { parseAuthError } from "../hooks/useAuth";
import { googleClientConfig, googleErrorMessage, linkGoogle, signInWithGoogle } from "./googleSignIn";
import { GoogleG } from "../theme/brandMarks";

const isTauri = typeof window !== "undefined" && !!(window as { __TAURI_INTERNALS__?: unknown }).__TAURI_INTERNALS__;

/**
 * "Continue with Google" under the email form. Shown only in the desktop app
 * (the loopback listener is Rust) and only when a client id is configured.
 * Email and password sign-in is untouched.
 */
export function GoogleSignIn({ disabled }: { disabled?: boolean }) {
  const client = googleClientConfig();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [link, setLink] = useState<{ email: string; pending: AuthCredential } | null>(null);
  const [password, setPassword] = useState("");

  if (!client || !isTauri) return null;

  const start = async () => {
    setError(null);
    setBusy(true);
    try {
      const r = await signInWithGoogle(client, {
        invoke: (cmd, args) => invoke(cmd, args),
        fetch: (...a) => fetch(...a),
        auth,
        credentialFor: (idToken) => GoogleAuthProvider.credential(idToken),
        signInWithCredential,
        credentialFromError: (err) => GoogleAuthProvider.credentialFromError(err as never),
      });
      if (r.kind === "needsPassword") setLink({ email: r.email, pending: r.pending });
      // signedIn: the auth listener takes it from here. cancelled: nothing to say.
    } catch (err) {
      console.warn("[Login] Google sign-in failed:", (err as { code?: string })?.code ?? err);
      setError(googleErrorMessage(err));
      void invoke("google_oauth_cancel").catch(() => {});
    } finally {
      setBusy(false);
    }
  };

  const finishLink = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!link || !password) return;
    setError(null);
    setBusy(true);
    try {
      await linkGoogle(link.email, password, link.pending, { auth, signInWithEmailAndPassword, linkWithCredential });
    } catch (err) {
      setPassword("");
      setError(parseAuthError(err));
    } finally {
      setBusy(false);
    }
  };

  if (link) {
    return (
      <form onSubmit={finishLink} className="flex flex-col gap-3 border-1 border-ink/30 rounded-auth-field p-4" aria-label="Add Google sign-in">
        <p className="text-xs font-bold text-ink leading-relaxed">
          {link.email} already has a Lock-In password. Enter it once to add Google sign-in to that account.
        </p>
        <input
          type="password"
          autoFocus
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          placeholder="Your Lock-In password"
          className="w-full bg-surface border-auth border-ink rounded-auth-field p-3 font-bold text-ink outline-none"
        />
        {error && <p className="text-[10px] font-black text-danger-600">⚠ {error}</p>}
        <div className="flex gap-3">
          <button type="submit" disabled={busy || !password} className="flex-1 bg-ink text-surface-inverse py-3 rounded-auth-field font-black text-sm disabled:opacity-50">
            {busy ? "Linking…" : "Link Google and sign in"}
          </button>
          <button type="button" onClick={() => { setLink(null); setPassword(""); setError(null); }} className="px-4 text-xs font-black text-ink/60 underline">
            Cancel
          </button>
        </div>
      </form>
    );
  }

  return (
    <div className="flex flex-col gap-2">
      <div className="flex items-center gap-3 text-[10px] font-black text-ink/30">
        <span className="flex-1 h-px bg-ink/10" />
        OR
        <span className="flex-1 h-px bg-ink/10" />
      </div>
      <button
        type="button"
        onClick={start}
        disabled={busy || disabled}
        className="w-full bg-surface border-2 border-ink rounded-auth-field p-4 font-black text-ink shadow-[shadow:var(--shadow-2)] hover:translate-y-[2px] hover:shadow-[shadow:var(--shadow-1)] transition-all disabled:opacity-50 flex items-center justify-center gap-3"
      >
        <GoogleG />
        {busy ? "Finish in your browser…" : "Continue with Google"}
      </button>
      {error && <p className="text-[10px] font-black text-danger-600">⚠ {error}</p>}
    </div>
  );
}
