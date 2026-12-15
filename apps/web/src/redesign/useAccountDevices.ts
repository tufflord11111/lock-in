import { useEffect, useMemo, useState } from "react";
import { onValue, ref } from "firebase/database";
import { db } from "@lock-in/firebase";
import { serverNow } from "../serverTime";
import { phoneState, phones, type Phone, type PhoneState } from "./devices";

/** How often online/offline is re-judged with no new data: a phone that stops beating goes offline by itself. */
const RECHECK_MS = 15_000;

/**
 * The account's phones, live from users/$uid/devices (1.4 redesign). Read
 * only: the PC's own heartbeat is written elsewhere (deviceHeartbeat.ts).
 */
export function useAccountDevices(uid: string): { phones: Phone[]; state: PhoneState } {
  const [node, setNode] = useState<unknown>(null);
  const [now, setNow] = useState(serverNow);
  useEffect(
    () =>
      onValue(
        ref(db, `users/${uid}/devices`),
        (s) => {
          setNode(s.val());
          setNow(serverNow());
        },
        (err) => console.warn("[LOCK-IN] devices listener error:", err)
      ),
    [uid]
  );
  useEffect(() => {
    const id = window.setInterval(() => setNow(serverNow()), RECHECK_MS);
    return () => window.clearInterval(id);
  }, []);
  return useMemo(() => {
    const list = phones(node, now);
    return { phones: list, state: phoneState(list) };
  }, [node, now]);
}
