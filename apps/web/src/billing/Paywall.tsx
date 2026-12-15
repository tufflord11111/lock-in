import { useEffect, useRef, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { httpsCallable } from "firebase/functions";
import { functions } from "@lock-in/firebase";
import { readCheckoutAnswer, trialUsedFor, type Entitlement, type Read, type StartGate } from "./entitlement";

import { PRICE_MONTHLY, PRICE_YEARLY } from "./entitlement";
import { LegalLinks } from "./LegalLinks";
export { PRICE_MONTHLY, PRICE_YEARLY };

type Plan = "yearly" | "monthly";
type Phase =
  | { kind: "idle" }
  | { kind: "opening"; plan: Plan }
  | { kind: "waiting"; plan: Plan; url: string }
  | { kind: "unlocked" }
  | { kind: "error"; message: string };

/**
 * createCheckoutSession (billing-server, asia-southeast1) by name. Returns the
 * Stripe URL, or "alreadyActive" when the account is already entitled.
 */
export async function startCheckout(plan: Plan): Promise<{ kind: "url"; url: string } | { kind: "alreadyActive" }> {
  const call = httpsCallable(functions, "createCheckoutSession");
  const res = readCheckoutAnswer((await call({ plan })).data);
  if (res.kind === "bad") throw new Error("bad-answer");
  return res.kind === "url" ? res : { kind: "alreadyActive" };
}

/** Stripe's pages open in the default browser (Rust allows only Stripe's two hosts). */
export function openInBrowser(url: string): Promise<void> {
  return invoke("open_billing_url", { url });
}

function checkoutError(err: unknown): string {
  const code = (err as { code?: string })?.code ?? "";
  if (code === "functions/unauthenticated") return "Your sign-in has expired. Sign out and back in, then try again.";
  if (code === "functions/failed-precondition") return "Checkout isn't available right now. Please try again later.";
  return "Couldn't open checkout. Check your connection and try again.";
}

/**
 * Shown when Start is refused (startGate). It never touches a running session:
 * it only opens from gatedStartSession, and it unlocks by itself once
 * /entitlements/$uid turns active (the listener in useEntitlement).
 */
export function Paywall({
  gate,
  entitlement,
  cachedEntitlement,
  onRetry,
  onClose,
}: {
  gate: StartGate;
  entitlement: Read<Entitlement | null>;
  /** What the server last said, when the live read hasn't answered (useEntitlement). */
  cachedEntitlement?: Entitlement | null;
  onRetry: () => void;
  onClose: () => void;
}) {
  const [phase, setPhase] = useState<Phase>({ kind: "idle" });
  const phaseRef = useRef(phase);
  phaseRef.current = phase;

  // The entitlement turned active: after a purchase say so, otherwise just go.
  useEffect(() => {
    if (gate !== "open") return;
    const k = phaseRef.current.kind;
    if (k === "waiting" || k === "opening") setPhase({ kind: "unlocked" });
    else if (k !== "unlocked") onClose();
  }, [gate, onClose]);

  const trialUsed = trialUsedFor(entitlement, cachedEntitlement);

  const buy = async (plan: Plan) => {
    setPhase({ kind: "opening", plan });
    try {
      const res = await startCheckout(plan);
      if (res.kind === "alreadyActive") {
        // Paid already (the phone, another PC): read the entitlement again.
        onRetry();
        setPhase({ kind: "waiting", plan, url: "" });
        return;
      }
      await openInBrowser(res.url);
      setPhase({ kind: "waiting", plan, url: res.url });
    } catch (err) {
      console.warn("[Pro] checkout failed:", (err as { code?: string })?.code ?? err);
      setPhase({ kind: "error", message: checkoutError(err) });
    }
  };

  return (
    <div
      className="fixed inset-0 z-[130] bg-shadow-ink/40 backdrop-blur-sm flex items-center justify-center p-8"
      role="dialog"
      aria-modal="true"
      aria-label="Lock-In Pro"
    >
      <div className="relative bg-surface border-1 border-ink rounded-2xl shadow-[shadow:var(--shadow-4)] px-10 pt-8 pb-7 w-full max-w-[520px] flex flex-col items-center gap-5 text-center">
        <button
          onClick={onClose}
          aria-label="Close"
          className="absolute top-4 right-5 text-ink/40 hover:text-ink text-lg font-black leading-none"
        >
          ×
        </button>

        <Parrot />

        {gate === "checking" || gate === "retry" ? (
          <Checking gate={gate} onRetry={onRetry} onClose={onClose} />
        ) : phase.kind === "unlocked" ? (
          <>
            <h2 className="text-2xl font-bold text-ink tracking-tight">You're in</h2>
            <p className="text-sm font-bold text-ink/70">Lock-In Pro is on for this account, on your PC and your phone.</p>
            <button onClick={onClose} className="w-full bg-ink text-surface-inverse py-4 rounded-xl font-black text-sm border-1 border-ink">
              Start a session
            </button>
          </>
        ) : phase.kind === "waiting" ? (
          <>
            <h2 className="text-2xl font-bold text-ink tracking-tight">Finish in your browser</h2>
            <p className="text-sm font-bold text-ink/70 leading-relaxed">
              {phase.url
                ? "Stripe opened in your browser. Once you're done there, this unlocks by itself within a few seconds."
                : "This account already has Lock-In Pro. Checking it now…"}
            </p>
            <p className="text-xs font-bold text-ink/50 flex items-center gap-2" role="status">
              <span className="inline-block w-2 h-2 rounded-full bg-ink/40 animate-pulse" /> Waiting for your subscription
            </p>
            <div className="flex gap-4 text-xs font-bold text-ink/60">
              {phase.url && (
                <button className="underline" onClick={() => openInBrowser(phase.url).catch(() => {})}>
                  Open the page again
                </button>
              )}
              <button className="underline" onClick={() => setPhase({ kind: "idle" })}>
                Back
              </button>
            </div>
          </>
        ) : (
          <Offer
            trialUsed={trialUsed}
            busy={phase.kind === "opening" ? phase.plan : null}
            error={phase.kind === "error" ? phase.message : null}
            onBuy={buy}
          />
        )}
      </div>
    </div>
  );
}

function Offer({
  trialUsed,
  busy,
  error,
  onBuy,
}: {
  trialUsed: boolean;
  busy: Plan | null;
  error: string | null;
  onBuy: (plan: Plan) => void;
}) {
  // Stripe adds the free week only when this account has never had one
  // (trialUsed), so the screen never promises one it won't get.
  const steps = trialUsed
    ? [{ when: "Today", what: `${PRICE_YEARLY} for the year, full access on PC and phone` }]
    : [
        { when: "Today", what: "Full access on PC and phone" },
        // trialReminder.ts (and the billing server's email, same rule): due at
        // start + 2 days, moved a day earlier at a time until at least 3
        // Singapore working days are left, never before the start. So "by day
        // 2", and the 3 working days are the promise.
        { when: "By day 2", what: "We remind you, at least 3 working days before you're charged" },
        { when: "Day 7", what: `${PRICE_YEARLY} for the year` },
      ];
  return (
    <>
      <h2 className="text-2xl font-bold text-ink tracking-tight">
        {trialUsed ? "Keep locking in with Pro" : "Your free week is waiting"}
      </h2>

      <ol className="w-full flex flex-col text-left" aria-label="What happens">
        {steps.map((s, i) => (
          <li key={s.when} className="flex items-stretch gap-4">
            <div className="flex flex-col items-center w-3">
              <span className={`mt-1.5 w-3 h-3 rounded-full border-1 border-ink ${i === 0 ? "bg-ink" : "bg-surface"}`} />
              {i < steps.length - 1 && <span className="flex-1 w-px bg-ink/30" />}
            </div>
            <p className="pb-4 text-sm font-bold text-ink">
              <span className="font-black">{s.when}:</span> <span className="text-ink/75">{s.what}</span>
            </p>
          </li>
        ))}
      </ol>

      <button
        onClick={() => onBuy("yearly")}
        disabled={busy !== null}
        className="w-full bg-ink text-surface-inverse py-4 rounded-xl font-black text-sm border-1 border-ink shadow-[shadow:var(--shadow-2)] hover:translate-y-[2px] hover:shadow-[shadow:var(--shadow-1)] transition-all disabled:opacity-60"
      >
        {busy === "yearly" ? "Opening your browser…" : trialUsed ? "Continue in browser" : "Start free week in browser"}
      </button>
      <button
        onClick={() => onBuy("monthly")}
        disabled={busy !== null}
        className="text-sm font-bold text-ink/70 underline underline-offset-4 hover:text-ink disabled:opacity-60"
      >
        {busy === "monthly" ? "Opening your browser…" : `Monthly ${PRICE_MONTHLY}`}
      </button>

      {error && (
        <p className="text-xs font-bold text-danger-soft" role="alert">
          {error}
        </p>
      )}

      <p className="text-xs font-bold text-ink/60 leading-relaxed">
        Already paying on your phone? You're covered: sign in with the same account.
      </p>
      <p className="text-xs font-bold text-ink/60">Renews automatically. Cancel anytime in the billing portal.</p>
      <p className="text-[10px] font-bold text-ink/40 tracking-wide">
        Payments by Stripe · <LegalLinks />
      </p>
    </>
  );
}

function Checking({ gate, onRetry, onClose }: { gate: "checking" | "retry"; onRetry: () => void; onClose: () => void }) {
  return (
    <>
      <h2 className="text-xl font-bold text-ink tracking-tight">
        {gate === "checking" ? "Checking your subscription…" : "Couldn't check your subscription"}
      </h2>
      <p className="text-sm font-bold text-ink/70 leading-relaxed">
        A new session can start once Lock-In hears back. Anything already running keeps running.
      </p>
      <div className="flex gap-3 w-full">
        <button onClick={onRetry} className="flex-1 bg-ink text-surface-inverse py-3 rounded-xl font-black text-sm border-1 border-ink">
          Retry
        </button>
        <button onClick={onClose} className="px-5 py-3 rounded-xl font-black text-sm border-1 border-ink text-ink">
          Close
        </button>
      </div>
    </>
  );
}

/** The parrot, first frame of its happy sheet (8 frames of 336 × 304 at 2x). */
function Parrot() {
  return (
    <div
      aria-hidden="true"
      style={{
        width: 168,
        height: 152,
        backgroundImage: "url(/parrot/parrot-2x/happy.png)",
        backgroundSize: "1344px 152px",
        backgroundPosition: "0 0",
        backgroundRepeat: "no-repeat",
      }}
    />
  );
}
