import { useState } from "react";
import { Trash2 } from "lucide-react";
import { auth, db } from "@lock-in/firebase";
import { ref, get, update, query, orderByValue, equalTo } from "firebase/database";
import type { DataSnapshot } from "firebase/database";
import {
  signOut,
  deleteUser,
  reauthenticateWithCredential,
  EmailAuthProvider,
  GoogleAuthProvider,
} from "firebase/auth";
import { googleClientConfig, googleErrorMessage, reauthMethods, reauthWithGoogle } from "../auth/googleSignIn";
import { GoogleG } from "../theme/brandMarks";
import { guardWrite, reportWriteFailure } from "../writeFailures";
import { DELETE_DURING_SESSION, deleteCleanupUpdates, guardedSessionLive } from "../hooks/b2";
import { serverNow } from "../serverTime";
import { setClosing } from "../hooks/accountClosing";
import { stopPresence } from "../hooks/usePresence";
import { forgetAccountLocally } from "../snapshot";
import { invoke } from "@tauri-apps/api/core";
import { deleteAccountFlow } from "./deleteAccountFlow";

const isTauri =
  typeof window !== "undefined" && !!(window as unknown as { __TAURI_INTERNALS__?: unknown }).__TAURI_INTERNALS__;

/**
 * What deletion removes, and how long payment records stay: up to 7 years
 * after the last payment, because Singapore tax law requires 5 years from the
 * related Year of Assessment. The billing server keeps them (onAccountDeleted).
 */
export const DELETE_ACCOUNT_TEXT =
  "Permanently removes your sessions, blocklists, history, presence and operator handle. Payment records are kept for up to 7 years after your last payment, because Singapore tax law requires 5 years from the related Year of Assessment. This cannot be undone.";

/**
 * Deleting the account leaves a Play or Stripe subscription running: say so
 * before, not after, in the privacy page's words ("Cancel any subscription first").
 */
export const DELETE_KEEPS_SUBSCRIPTION =
  "Deleting your account doesn't cancel a Google Play or Stripe subscription. Cancel it first: in Google Play (Payments & subscriptions → Subscriptions), or for a card subscription in the billing portal (Subscription → Manage subscription). Otherwise you'll keep being charged.";

/**
 * F6 — account deletion.
 *
 * Asks for the sign-in FIRST (password, or Google for an account without one),
 * then removes everything under users/{uid}, releases EVERY usernames/{key}
 * this account owns, and deletes the auth user, in that order
 * (deleteAccountFlow.ts). A cancelled or refused sign-in deletes nothing.
 *
 * The reservation keys are found by reverse-querying the index by value, never
 * by deriving them from config.username. Those two drifted in production —
 * different case, dots the index key never had, and accounts holding several
 * handles — and because this is one atomic multi-path write, a single wrong or
 * missing key made the ENTIRE delete fail, leaving the account fully intact.
 */
export function DeleteAccountButton({
  userId,
  reauthPreview,
}: {
  userId: string;
  /** Harness only: open on the confirm step for these sign-in methods. */
  reauthPreview?: string[];
}) {
  const [confirming, setConfirming] = useState(!!reauthPreview);
  const [busy, setBusy] = useState<null | "password" | "google">(null);
  const [error, setError] = useState<string | null>(null);
  const [password, setPassword] = useState("");
  const [reauthError, setReauthError] = useState<string | null>(null);

  const providers = reauthPreview ?? auth.currentUser?.providerData.map((p) => p.providerId) ?? [];
  const methods = reauthMethods(providers);
  // Google needs the desktop app's loopback and a configured client.
  const googleReady = methods.google && (!!reauthPreview || (isTauri && !!googleClientConfig()));

  /** Not during a session (1.3.1 B2): the rules refuse the delete while a guarded one runs. */
  const sessionBlocks = async () => {
    const [session, enforcer] = await Promise.all([
      get(ref(db, `users/${userId}/sessionState`)).then((s) => s.val()).catch(() => null),
      isTauri
        ? invoke<{ focus_active?: boolean; bailout_deadline?: number | null }>("get_enforcer_state").catch(() => null)
        : Promise.resolve(null),
    ]);
    const rustBusy =
      enforcer?.focus_active === true ||
      (typeof enforcer?.bailout_deadline === "number" && enforcer.bailout_deadline > Date.now());
    return guardedSessionLive(session, serverNow()) || rustBusy;
  };

  /** users/{uid} and every handle in one atomic write; then nothing of the account stays on this PC. */
  const deleteData = async () => {
    // Presence's onDisconnect would write users/{uid}/presence back after
    // the delete, the moment this app disconnects (L4).
    // And nothing here that writes by itself (presence, the Pack's minutes,
    // shared settings) may put the node back.
    await stopPresence(userId);

    // Out of the lists of everyone this account added, and its friend
    // requests both ways. Best effort and separate: the rules before 1.3.1
    // refuse these paths, and that must not stop the delete itself.
    const friends = await get(ref(db, `users/${userId}/friends`)).then((s) => s.val() ?? {}).catch(() => ({}));
    await update(ref(db), deleteCleanupUpdates(userId, Object.keys(friends as Record<string, unknown>))).catch((err) =>
      console.warn("[LOCK-IN] delete: friends clean-up refused:", err)
    );

    // Every handle this account owns, straight from the index. The rules
    // permit exactly this query shape (orderByValue + equalTo own uid).
    const owned = await get(query(ref(db, "usernames"), orderByValue(), equalTo(userId)));
    const updates: Record<string, null> = { [`users/${userId}`]: null };
    owned.forEach((entry: DataSnapshot) => {
      if (entry.key) updates[`usernames/${entry.key}`] = null;
    });

    // Must stay atomic: the subtree and the reservations go together or
    // nothing goes. `.then(() => true)` gives guardWrite a truthy success
    // value to report, since update() itself resolves undefined.
    const wrote = await guardWrite(
      update(ref(db), updates).then(() => true as const),
      "Couldn't delete your account. Nothing was removed — your data and handle are both still there. Check your connection and try again."
    );
    if (!wrote) {
      setClosing(null);
      return false;
    }

    // Nothing of the account left on this PC: snapshot.json, cached
    // settings, and Rust's lists and unsent records (M6).
    await forgetAccountLocally(userId);
    return true;
  };

  const run = async (method: "password" | "google") => {
    const current = auth.currentUser;
    if (!current) {
      setError("You're signed out. Sign in again to delete your account.");
      return;
    }
    const client = googleClientConfig();
    setBusy(method);
    setError(null);
    setReauthError(null);
    try {
      const outcome = await deleteAccountFlow({
        blocked: sessionBlocks,
        reauth: async () => {
          if (method === "password") {
            if (!current.email) throw Object.assign(new Error("no-email"), { code: "auth/missing-email" });
            await reauthenticateWithCredential(current, EmailAuthProvider.credential(current.email, password));
            return "done";
          }
          if (!client) throw Object.assign(new Error("no-client"), { code: "auth/operation-not-allowed" });
          return reauthWithGoogle(client, current, {
            invoke: (cmd, args) => invoke(cmd, args),
            fetch: (...a) => fetch(...a),
            credentialFor: (idToken) => GoogleAuthProvider.credential(idToken),
            reauthenticateWithCredential,
          });
        },
        deleteData,
        deleteAuth: () => deleteUser(current),
      });

      switch (outcome.kind) {
        case "deleted":
          // deleteUser signs out by itself; nothing left to clean up.
          return;
        case "blocked":
          setError(DELETE_DURING_SESSION);
          break;
        case "cancelled":
          break;
        case "reauthFailed": {
          const code = (outcome.error as { code?: string })?.code ?? "unknown";
          console.warn("[LOCK-IN] delete: sign-in not confirmed:", code);
          setPassword("");
          if (method === "google") {
            void invoke("google_oauth_cancel").catch(() => {});
            setReauthError(`${googleErrorMessage(outcome.error)} Nothing was deleted.`);
          } else {
            setReauthError(
              code === "auth/wrong-password" || code === "auth/invalid-credential"
                ? "That password didn't match. Nothing was deleted."
                : `Couldn't confirm your password (${code}). Nothing was deleted.`
            );
          }
          break;
        }
        case "dataFailed":
          // guardWrite has already said so, and nothing was removed.
          break;
        case "authFailed": {
          const code = (outcome.error as { code?: string })?.code ?? "unknown";
          reportWriteFailure(
            `Your data is deleted, but your account couldn't be removed (${code}). The sign-in email is still registered — contact support if you need it released.`,
            outcome.error
          );
          await signOut(auth);
          return;
        }
      }
    } catch (err) {
      setClosing(null);
      setError(String((err as { message?: string })?.message ?? err));
    }
    setBusy(null);
  };

  const cancel = () => {
    setConfirming(false);
    setPassword("");
    setReauthError(null);
  };

  return (
    <section className="bg-surface border-1 border-danger p-6 rounded-2xl shadow-[4px_4px_0px_var(--danger-shadow)]">
      <div className="flex items-center gap-3 mb-4">
        <Trash2 size={18} className="text-danger" />
        <h2 className="text-[10px] font-black label-plain tracking-[0.2em] text-danger/60">Danger Zone</h2>
      </div>
      <p className="text-sm font-black text-ink label-plain tracking-tight">Delete account</p>
      <p className="text-[9px] font-bold text-ink/40 mt-1 mb-2 leading-relaxed">{DELETE_ACCOUNT_TEXT}</p>
      <p className="text-[9px] font-black text-danger mb-4 leading-relaxed" role="note">
        {DELETE_KEEPS_SUBSCRIPTION}
      </p>

      {error && (
        <p className="mb-3 text-[9px] font-bold text-danger bg-danger/5 border border-danger/20 rounded-md p-2 break-words">
          {error}
        </p>
      )}

      {confirming ? (
        <div className="flex flex-col gap-3">
          <p className="text-[9px] font-bold text-ink/60 leading-relaxed">
            {methods.password && googleReady
              ? "Confirm it's you with your password or with Google. Nothing is deleted until you do."
              : methods.password
                ? "Confirm it's you with your password. Nothing is deleted until you do."
                : "Confirm it's you with Google. Nothing is deleted until you do."}
          </p>
          {methods.password && (
            <input
              type="password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === "Enter" && password && !busy) run("password");
              }}
              placeholder="Password"
              autoFocus
              className="w-full px-4 py-3 border-1 border-ink rounded-lg text-[11px] font-bold text-ink placeholder:text-ink/30 focus:outline-none"
            />
          )}
          {googleReady && (
            <button
              onClick={() => run("google")}
              disabled={busy !== null}
              className="w-full py-3 bg-surface border-1 border-ink text-ink font-black text-[10px] label-action-sm rounded-lg flex items-center justify-center gap-2 disabled:opacity-40"
            >
              <GoogleG />
              {busy === "google" ? "Finish in your browser…" : "Confirm with Google & delete everything"}
            </button>
          )}
          {!methods.password && !googleReady && (
            <p className="text-[9px] font-bold text-danger break-words">
              Google sign-in isn't available in this build, so this account can't be confirmed here. Contact support to delete it.
            </p>
          )}
          {reauthError && <p className="text-[9px] font-bold text-danger break-words">{reauthError}</p>}
          <div className="flex gap-3">
            <button
              onClick={cancel}
              disabled={busy !== null}
              className="flex-1 py-3 border-1 border-ink bg-surface text-ink font-black text-[10px] label-action-sm rounded-lg disabled:opacity-40"
            >
              Cancel
            </button>
            {methods.password && (
              <button
                onClick={() => run("password")}
                disabled={busy !== null || !password}
                className="flex-1 py-3 bg-danger border-1 border-danger-shadow text-surface-inverse font-black text-[10px] label-action-sm rounded-lg disabled:opacity-40"
              >
                {busy === "password" ? "Deleting…" : "Delete everything"}
              </button>
            )}
          </div>
        </div>
      ) : (
        <button
          onClick={() => setConfirming(true)}
          className="w-full py-3 bg-surface border-1 border-danger text-danger font-black text-[10px] label-action-sm rounded-lg hover:bg-danger hover:text-surface-inverse transition-colors"
        >
          Delete my account
        </button>
      )}
    </section>
  );
}
