import { useEffect, useRef } from "react";
import { db } from "@lock-in/firebase";
import { ref, onValue, onDisconnect, serverTimestamp, update } from "firebase/database";
import { getDeviceId } from "../deviceId";
import { isConnected, serverNow } from "../serverTime";
import { isClosing, onClosingChange, setClosing } from "./accountClosing";
import { ownRow, rowNeedsWriting, type RunningHere } from "./pack";

const offlineRow = () => ({ state: "offline", lastChanged: serverTimestamp() });

/**
 * This PC's own row in presence/{deviceId} (docs/sync/SYNC_SPEC.md 5), and only
 * that: what is true now, on every connection and every change. After a
 * reconnect in the middle of a session that is "locked-in" again, with the
 * session's own start. A schedule's session is "online".
 */
export function usePresence(userId: string | undefined, running: RunningHere | null): void {
  const latest = useRef(running);
  latest.current = running;
  const say = useRef<(() => void) | null>(null);

  useEffect(() => {
    if (!userId) return;
    setClosing(null); // signed in: whatever was closing is over
    const deviceId = getDeviceId();
    const all = ref(db, `users/${userId}/presence`);
    const own = ref(db, `users/${userId}/presence/${deviceId}`);
    let presence: unknown = undefined;
    // The server takes this PC offline when the connection drops: registered first.
    let ready = false;
    // Refused by the rules: tried again at the next connection or session, never in a loop.
    let refused = false;
    let stopped = false;

    const write = () => {
      if (stopped || !ready || refused || isClosing(userId)) return;
      const want = ownRow(latest.current, serverNow());
      if (presence !== undefined && !rowNeedsWriting(presence, deviceId, want)) return;
      update(all, {
        // What desktop 1.3.x wrote for the whole account.
        state: null,
        lastChanged: null,
        [deviceId]: { state: want.state, lastChanged: want.lastChanged === "now" ? serverTimestamp() : want.lastChanged },
      }).catch((err) => {
        refused = true;
        console.error("[Presence] not written:", err);
      });
    };
    say.current = () => {
      refused = false;
      write();
    };
    const connect = () => {
      if (isClosing(userId)) return;
      onDisconnect(own)
        .set(offlineRow())
        .then(() => {
          ready = true;
          refused = false;
          write();
        })
        .catch((err) => console.error("[Presence] onDisconnect setup failed:", err));
    };

    const subs = [
      onValue(ref(db, ".info/connected"), (s) => {
        ready = false;
        if (s.val() === true) connect();
      }),
      onValue(
        all,
        (s) => {
          presence = s.val();
          write(); // only if another device's older build wiped it
        },
        () => {}
      ),
      // A delete that was refused: say what's true again.
      onClosingChange(() => {
        if (!isClosing(userId) && isConnected()) connect();
      }),
    ];
    return () => {
      stopped = true;
      say.current = null;
      subs.forEach((off) => off());
    };
  }, [userId]);

  useEffect(() => {
    say.current?.();
  }, [running?.startedAt, running?.scheduled]);
}

/**
 * Before the account is deleted: nothing here writes presence again, and the
 * server forgets to do it when this PC disconnects (L4). setClosing(null) undoes it.
 */
export async function stopPresence(userId: string): Promise<void> {
  setClosing(userId);
  await onDisconnect(ref(db, `users/${userId}/presence/${getDeviceId()}`))
    .cancel()
    .catch((err) => console.warn("[LOCK-IN] presence onDisconnect cancel failed:", err));
}

/** Signing out: this PC can't take its row down afterwards, so it goes offline now. Best effort, 1.5 s at most. */
export async function leavePresence(userId: string): Promise<void> {
  setClosing(userId);
  if (!isConnected()) return;
  await Promise.race([
    update(ref(db, `users/${userId}/presence/${getDeviceId()}`), offlineRow()).catch(() => {}),
    new Promise((r) => setTimeout(r, 1500)),
  ]);
}
