import { onValue, ref } from "firebase/database";
import { db } from "@lock-in/firebase";

/**
 * The server's clock, from Firebase's estimate of this PC's offset. The rules
 * judge a guarded session's end and its Bail out fuse by server time (B2).
 */
let offset = 0;
let connected = false;
let listening = false;

function listen() {
  if (listening) return;
  listening = true;
  onValue(ref(db, ".info/serverTimeOffset"), (s) => {
    const v = s.val();
    if (typeof v === "number") offset = v;
  });
  onValue(ref(db, ".info/connected"), (s) => {
    connected = s.val() === true;
  });
}

/**
 * Whether the database connection is up, as far as the SDK knows. Only picks
 * how long a session start waits for its transaction (desktop-sync); a
 * half-open connection can read true, so nothing may depend on it for safety.
 */
export function isConnected(): boolean {
  listen();
  return connected;
}

export function serverOffset(): number {
  listen();
  return offset;
}

export function serverNow(): number {
  return Date.now() + serverOffset();
}
