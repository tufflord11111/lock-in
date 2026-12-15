import { useEffect, useState } from "react";
import { reportWriteFailure } from "../writeFailures";
import type { EntitlementState } from "./useEntitlement";
import { SHOWN_KEY, reminderAt, reminderText, toastDue } from "./trialReminder";

const HOUR = 3_600_000;

function readShown(uid: string): number | null {
  try {
    const v = Number(localStorage.getItem(SHOWN_KEY(uid)));
    return Number.isFinite(v) && v > 0 ? v : null;
  } catch {
    return null;
  }
}

function markShown(uid: string, trialEndsAt: number) {
  try {
    localStorage.setItem(SHOWN_KEY(uid), String(trialEndsAt));
  } catch {
    /* storage blocked: the toast may show again on the next open, which is harmless */
  }
}

/**
 * The free week's in-app reminder (trialReminder.ts): a sticky toast when it is
 * due, or on the next open of the app if the PC was off or the app closed then.
 * Once per free week on this PC. Reads only the server's live entitlement, never
 * the offline cache, so the date and price are the server's.
 */
export function useTrialReminder(uid: string | undefined, billing: EntitlementState): void {
  const e = billing.entitlement.state === "ok" ? billing.entitlement.value : null;
  const [tick, setTick] = useState(0);

  useEffect(() => {
    if (!uid || !e || e.trialEndsAt === null) return;
    const now = Date.now();
    if (toastDue(e, now, readShown(uid))) {
      const text = reminderText(e);
      if (text) {
        reportWriteFailure(text, undefined, "info", { sticky: true });
        markShown(uid, e.trialEndsAt);
      }
      return;
    }
    // Not yet: look again at the reminder's time (at most an hour away, so a
    // sleeping PC or a moved clock is caught up within the hour).
    const at = reminderAt(e);
    if (at === null || at <= now) return;
    const t = setTimeout(() => setTick((n) => n + 1), Math.min(at - now, HOUR));
    return () => clearTimeout(t);
  }, [uid, e, tick]);
}
