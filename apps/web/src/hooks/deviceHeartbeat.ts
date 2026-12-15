import { db } from "@lock-in/firebase";
import { ref, serverTimestamp, update } from "firebase/database";

/**
 * "Is this device alive?" for the other devices of the account (Android 0.6's
 * honest minutes): users/$uid/devices/{deviceId}/lastSeen, the server's time,
 * written every 60 s while the app runs signed in (useOmniSync's tick) and on
 * a session's start and end (useFocusSession). With kind, what the device is.
 *
 * lastSeen is always serverTimestamp(): the rules accept only the server's
 * now, so a PC clock that is off can't make a device look alive.
 */

export type HeartbeatKind = "windows" | "web";

/** The Tauri app is "windows"; the same UI in a plain browser is "web". */
export function heartbeatKind(win: unknown = typeof window === "undefined" ? undefined : window): HeartbeatKind {
  return win !== null && typeof win === "object" && "__TAURI_INTERNALS__" in win ? "windows" : "web";
}

/**
 * The name other devices list this one under. Tauri v2's marker
 * (__TAURI_INTERNALS__), as heartbeatKind: the old check, Tauri v1's
 * __TAURI_IPC__, is never set in v2, so the PC was listed as "Web Browser".
 */
export function deviceDisplayName(win: unknown = typeof window === "undefined" ? undefined : window): string {
  return heartbeatKind(win) === "windows" ? "Windows Desktop" : "Web Browser";
}

/** The fields one heartbeat writes on this device's own entry. */
export function heartbeatFields(kind: HeartbeatKind = heartbeatKind()): { lastSeen: object; kind: HeartbeatKind } {
  return { lastSeen: serverTimestamp(), kind };
}

/**
 * One heartbeat now (a session started or ended). Never throws: offline, the
 * SDK sends it on reconnect, and the server stamps that moment, which is when
 * the device was in fact seen.
 */
export function touchDevice(uid: string | undefined, deviceId: string): void {
  if (!uid) return;
  update(ref(db, `users/${uid}/devices/${deviceId}`), heartbeatFields()).catch((err) =>
    console.warn("[LOCK-IN] device heartbeat not written:", err?.code ?? err)
  );
}
