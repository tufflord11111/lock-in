import { useEffect, useState } from "react";
import { get, onValue, ref, remove, set } from "firebase/database";
import { db } from "@lock-in/firebase";
import type { AccountLog } from "./useAccountLog";
import { isClosing } from "./accountClosing";
import { packMinutes, weekKey } from "./pack";

/** Whether the account shares its week: users/{uid}/pack exists. null until the server has said. */
export function useSharing(uid: string | undefined): boolean | null {
  const [sharing, setSharing] = useState<boolean | null>(null);
  useEffect(() => {
    setSharing(null);
    if (!uid) return;
    return onValue(
      ref(db, `users/${uid}/pack`),
      (s) => setSharing(s.exists()),
      (err) => console.warn("[LOCK-IN] pack listener error:", err)
    );
  }, [uid]);
  return sharing;
}

/**
 * Keeps the shared week right (docs/sync/SYNC_SPEC.md 6), from the server's
 * records only, so the phone works out the same number. Written when this PC's
 * own total or the week changes, never because the node did: two devices would
 * correct each other for ever. Never written while sharing is off.
 */
export function usePackSync(uid: string | undefined, log: AccountLog): void {
  const sharing = useSharing(uid);
  const [connected, setConnected] = useState(false);
  useEffect(() => onValue(ref(db, ".info/connected"), (s) => setConnected(s.val() === true)), []);

  const week = weekKey(log.now);
  const minutes = packMinutes(log.account, log.now);
  const ready = sharing === true && log.heard && connected;
  useEffect(() => {
    if (!uid || !ready) return;
    let alive = true;
    const at = ref(db, `users/${uid}/pack`);
    get(at)
      .then((s) => {
        const now = s.val() as { week?: unknown; minutes?: unknown } | null;
        // Gone: switched off meanwhile, here or on the phone.
        if (!alive || now === null || isClosing(uid)) return;
        if (now.week !== week || now.minutes !== minutes) return set(at, { week, minutes });
      })
      .catch((err) => console.warn("[LOCK-IN] pack not updated:", err));
    return () => {
      alive = false;
    };
  }, [uid, ready, week, minutes]);
}

/** The Pack's switch. On writes this week; off takes it away from the server. */
export function shareWeek(uid: string, log: AccountLog, on: boolean): Promise<void> {
  const at = ref(db, `users/${uid}/pack`);
  return on ? set(at, { week: weekKey(log.now), minutes: packMinutes(log.account, log.now) }) : remove(at);
}
