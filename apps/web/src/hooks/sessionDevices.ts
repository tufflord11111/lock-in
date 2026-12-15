import { db } from "@lock-in/firebase";
import { ref, runTransaction } from "firebase/database";
import { wholeMinutes } from "./accountLog";
import { toServerTime } from "./sync";

/**
 * Honest minutes (Android 0.6): how long THIS PC really locked a session, at
 *   users/$uid/sessionDevices/{sessionId}/{deviceId} = { lockedMinutes, from, to }
 * for any session it enforces, its own or one followed from another device.
 * from: when it started enforcing; to: the last moment it was seen enforcing;
 * lockedMinutes: whole minutes enforced with the PC awake (Rust's
 * session_awake_ms), so sleep, a closed app or a killed enforcer never count.
 * All in server time.
 *
 * Written on the 60 s flush while the session runs, and once more from Rust's
 * end record. Always a transaction: the row is created once (from never moves
 * after) and then only grows. A transaction needs the server, so a PC that is
 * offline writes nothing, and the phone shows "phone only", which is true. The
 * rules create a row only for the account's running session.
 */

export interface SessionDeviceRow {
  lockedMinutes: number;
  from: number;
  to: number;
}

/** What the row should say now, from Rust's live state; null when nothing is enforced. */
export function liveRow(
  s: { focus_active: boolean; session_id?: string | null; session_started_at?: number | null; session_locked_ms?: number },
  nowLocal: number,
  offsetMs: number
): { sessionId: string; row: SessionDeviceRow } | null {
  if (!s.focus_active || !s.session_id || typeof s.session_started_at !== "number") return null;
  return {
    sessionId: s.session_id,
    row: {
      from: toServerTime(s.session_started_at, offsetMs),
      to: toServerTime(Math.max(nowLocal, s.session_started_at), offsetMs),
      lockedMinutes: wholeMinutes(s.session_locked_ms ?? 0),
    },
  };
}

/** The row's last word, from a session's end record; null for one without an id or a start (older builds). */
export function finalRow(
  r: { session_id?: string | null; started_at?: number | null; ended_at: number; locked_ms?: number },
  offsetMs: number
): { sessionId: string; row: SessionDeviceRow } | null {
  if (!r.session_id || typeof r.started_at !== "number") return null;
  return {
    sessionId: r.session_id,
    row: {
      from: toServerTime(r.started_at, offsetMs),
      to: toServerTime(Math.max(r.ended_at, r.started_at), offsetMs),
      lockedMinutes: wholeMinutes(r.locked_ms ?? 0),
    },
  };
}

/**
 * The transaction's step. A new row is written whole; an existing one keeps
 * its from, and to and lockedMinutes only move forward (a later write never
 * shrinks it, whatever order the writes land in). lockedMinutes never claims
 * more than from..to holds.
 */
export function mergeRow(cur: unknown, next: SessionDeviceRow): SessionDeviceRow {
  const c = cur as Partial<SessionDeviceRow> | null;
  if (!c || typeof c.from !== "number") {
    const span = Math.floor((next.to - next.from) / 60_000) + 1;
    return { ...next, lockedMinutes: Math.min(next.lockedMinutes, span) };
  }
  const to = Math.max(typeof c.to === "number" ? c.to : c.from, next.to, c.from);
  const span = Math.floor((to - c.from) / 60_000) + 1;
  const locked = Math.max(typeof c.lockedMinutes === "number" ? c.lockedMinutes : 0, Math.min(next.lockedMinutes, span));
  return { from: c.from, to, lockedMinutes: locked };
}

/** Longest a write is waited for: a connection lost mid-write must not hold up the caller. */
const WRITE_WAIT_MS = 10_000;

/**
 * Write it, online only (offline: nothing, not even queued). Never throws, and
 * gives up waiting after WRITE_WAIT_MS: refused or unanswered, the row stays as
 * it was, or absent. True when the server took it.
 */
export async function writeSessionDevice(
  uid: string,
  deviceId: string,
  w: { sessionId: string; row: SessionDeviceRow } | null,
  online: boolean
): Promise<boolean> {
  if (!w || !online) return false;
  try {
    const tx = runTransaction(ref(db, `users/${uid}/sessionDevices/${w.sessionId}/${deviceId}`), (cur) => mergeRow(cur, w.row), {
      applyLocally: false,
    });
    const res = await Promise.race([tx, new Promise<null>((r) => setTimeout(() => r(null), WRITE_WAIT_MS))]);
    return res !== null && res.committed;
  } catch (err) {
    console.warn("[LOCK-IN] sessionDevices row not written:", (err as { code?: string })?.code ?? err);
    return false;
  }
}
