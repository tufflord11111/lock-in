import { useCallback, useEffect, useState } from "react";
import { onValue, ref } from "firebase/database";
import { db } from "@lock-in/firebase";
import {
  parseEntitlement, parsePaywallEnabled, startGate,
  type Entitlement, type Read, type StartGate,
} from "./entitlement";

/**
 * Live reads of /config/paywall/enabled and /entitlements/$uid. Both are
 * listeners, so a purchase finished in the browser unlocks this PC within
 * seconds of the server writing the entitlement.
 *
 * The last answers the server gave are kept per account in localStorage, only
 * for while it hasn't answered yet (offline at boot). Any live answer replaces
 * them, and a read that fails never falls back to them (startGate).
 */
const CACHE_PREFIX = "lockin.billing.";

interface Cached {
  paywall: boolean | null;
  entitlement: Entitlement | null;
}

function readCache(uid: string): Cached {
  try {
    const raw = localStorage.getItem(CACHE_PREFIX + uid);
    if (!raw) return { paywall: null, entitlement: null };
    const o = JSON.parse(raw) as { paywall?: unknown; entitlement?: unknown };
    return {
      paywall: typeof o.paywall === "boolean" ? o.paywall : null,
      entitlement: parseEntitlement(o.entitlement),
    };
  } catch {
    return { paywall: null, entitlement: null };
  }
}

function writeCache(uid: string, patch: Partial<Cached>) {
  try {
    localStorage.setItem(CACHE_PREFIX + uid, JSON.stringify({ ...readCache(uid), ...patch }));
  } catch {
    /* storage full or blocked: the cache is only a convenience */
  }
}

export interface EntitlementState {
  paywallOn: boolean;
  entitlement: Read<Entitlement | null>;
  gate: StartGate;
  /** The last entitlement the server gave this PC for this account (for while it hasn't answered). */
  cachedEntitlement: Entitlement | null;
  /** Drop both listeners and read again (the retry button, and after alreadyActive). */
  retry: () => void;
}

export function useEntitlement(uid: string | undefined): EntitlementState {
  const [paywall, setPaywall] = useState<Read<boolean>>({ state: "loading" });
  const [entitlement, setEntitlement] = useState<Read<Entitlement | null>>({ state: "loading" });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    setPaywall({ state: "loading" });
    return onValue(
      ref(db, "config/paywall/enabled"),
      (snap) => {
        const on = parsePaywallEnabled(snap.val());
        setPaywall({ state: "ok", value: on });
        if (uid) writeCache(uid, { paywall: on });
      },
      () => setPaywall({ state: "error" })
    );
  }, [uid, attempt]);

  useEffect(() => {
    setEntitlement({ state: "loading" });
    if (!uid) return;
    return onValue(
      ref(db, `entitlements/${uid}`),
      (snap) => {
        const e = parseEntitlement(snap.val());
        setEntitlement({ state: "ok", value: e });
        writeCache(uid, { entitlement: e });
      },
      () => setEntitlement({ state: "error" })
    );
  }, [uid, attempt]);

  const cached = uid ? readCache(uid) : { paywall: null, entitlement: null };
  const gate = startGate({
    paywall,
    entitlement,
    cachedPaywall: cached.paywall,
    cachedEntitlement: cached.entitlement,
  });
  const paywallOn = paywall.state === "ok" ? paywall.value : cached.paywall === true;
  const retry = useCallback(() => setAttempt((n) => n + 1), []);
  return { paywallOn, entitlement, gate, cachedEntitlement: cached.entitlement, retry };
}
