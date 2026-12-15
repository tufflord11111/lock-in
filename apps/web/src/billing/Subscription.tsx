import { useState } from "react";
import { httpsCallable } from "firebase/functions";
import { functions } from "@lock-in/firebase";
import {
  manageVia, planLabel, renewalLine, sourceLabel, statusLabel,
} from "./entitlement";
import { reminderDue, reminderText } from "./trialReminder";
import type { EntitlementState } from "./useEntitlement";
import { Paywall, openInBrowser } from "./Paywall";

/** createPortalSession (billing-server) by name: Stripe's customer portal. */
export async function portalUrl(): Promise<string> {
  const call = httpsCallable(functions, "createPortalSession");
  const url = (await call()).data as { url?: unknown } | null;
  if (typeof url?.url !== "string" || !url.url.startsWith("https://")) throw new Error("bad-answer");
  return url.url;
}

export const PLAY_MANAGE_TEXT =
  "Managed in Google Play on your phone: open the Play Store, tap your profile, then Payments & subscriptions → Subscriptions.";

const fmtDate = (ms: number) =>
  new Date(ms).toLocaleDateString(undefined, { day: "numeric", month: "short", year: "numeric" });

/**
 * Settings → Subscription. Shown only while the paywall is on (1.3.3 had no
 * such section). Everything comes from /entitlements/$uid.
 */
export function SubscriptionSettings({ billing }: { billing: EntitlementState }) {
  const [portal, setPortal] = useState<"idle" | "opening" | "error">("idle");
  const [showPaywall, setShowPaywall] = useState(false);
  if (!billing.paywallOn) return null;

  const { entitlement } = billing;
  const e = entitlement.state === "ok" ? entitlement.value : null;
  const via = manageVia(e);

  const manage = async () => {
    setPortal("opening");
    try {
      await openInBrowser(await portalUrl());
      setPortal("idle");
    } catch (err) {
      console.warn("[Pro] portal failed:", (err as { code?: string })?.code ?? err);
      setPortal("error");
    }
  };

  const rows: [string, string][] = e
    ? [
        ["Plan", planLabel(e.plan)],
        ["Status", statusLabel(e.status)],
        ...(renewalLine(e, fmtDate) ? [["Renewal", renewalLine(e, fmtDate)!] as [string, string]] : []),
        ["Paid through", sourceLabel(e.source)],
      ]
    : [];

  return (
    <section
      className="bg-surface border-1 border-ink p-8 rounded-2xl shadow-[shadow:var(--shadow-2)] flex flex-col gap-5"
      aria-labelledby="subscription-heading"
    >
      <h2 id="subscription-heading" className="text-[10px] font-black label-plain tracking-[0.2em] text-ink/30">
        SUBSCRIPTION
      </h2>

      {entitlement.state === "loading" ? (
        <p className="text-sm font-bold text-ink/60">Checking your subscription…</p>
      ) : entitlement.state === "error" ? (
        <div className="flex items-center gap-4">
          <p className="text-sm font-bold text-ink/70">Couldn't load your subscription.</p>
          <button onClick={billing.retry} className="text-sm font-black underline">
            Retry
          </button>
        </div>
      ) : !e ? (
        <div className="flex flex-col gap-3">
          <p className="text-sm font-bold text-ink">No subscription on this account.</p>
          <button
            onClick={() => setShowPaywall(true)}
            className="self-start bg-ink text-surface-inverse px-5 py-3 rounded-xl font-black text-sm border-1 border-ink"
          >
            Get Lock-In Pro
          </button>
        </div>
      ) : (
        <>
          {reminderDue(e, Date.now()) && (
            // The free week's reminder (trialReminder.ts), here until it ends.
            <p role="status" className="text-sm font-bold text-ink border-1 border-ink rounded-xl px-4 py-3 leading-relaxed">
              {reminderText(e)}
            </p>
          )}
          <dl className="grid grid-cols-[max-content_1fr] gap-x-8 gap-y-2 text-sm">
            {rows.map(([k, v]) => (
              <div key={k} className="contents">
                <dt className="font-bold text-ink/50">{k}</dt>
                <dd className="font-black text-ink">{v}</dd>
              </div>
            ))}
          </dl>

          {via === "stripe" && (
            <div className="flex flex-col gap-2">
              <button
                onClick={manage}
                disabled={portal === "opening"}
                className="self-start px-5 py-3 rounded-xl font-black text-sm border-1 border-ink text-ink shadow-[shadow:var(--shadow-1)] disabled:opacity-60"
              >
                {portal === "opening" ? "Opening your browser…" : "Manage subscription"}
              </button>
              <p className="text-xs font-bold text-ink/50">Change card, switch plan or cancel on Stripe, in your browser.</p>
              {portal === "error" && (
                <p className="text-xs font-bold text-danger-soft" role="alert">
                  Couldn't open the Stripe page. Check your connection and try again.
                </p>
              )}
            </div>
          )}
          {via === "play" && (
            <div className="flex flex-col gap-1">
              <p className="text-sm font-black text-ink">Manage subscription</p>
              <p className="text-xs font-bold text-ink/60 leading-relaxed">{PLAY_MANAGE_TEXT}</p>
            </div>
          )}
          {!e.active && (
            <button
              onClick={() => setShowPaywall(true)}
              className="self-start bg-ink text-surface-inverse px-5 py-3 rounded-xl font-black text-sm border-1 border-ink"
            >
              Get Lock-In Pro
            </button>
          )}
        </>
      )}

      {showPaywall && (
        <Paywall
          gate={billing.gate}
          entitlement={billing.entitlement}
          cachedEntitlement={billing.cachedEntitlement}
          onRetry={billing.retry}
          onClose={() => setShowPaywall(false)}
        />
      )}
    </section>
  );
}
