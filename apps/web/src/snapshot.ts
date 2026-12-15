/**
 * The last known good state of the signed-in operator, kept on disk by Rust.
 *
 * The RTDB web SDK has no disk cache: offline, onValue simply never fires, so
 * a cold boot has no handle, no streak, no history and no blocklist until the
 * network comes back. In a country where Google is unreachable that is the
 * whole app. This module keeps a copy of everything the dashboard needs in
 * %APPDATA%\com.lockin.app\snapshot.json, written whenever the live listeners
 * fire and read before anything remote is awaited.
 *
 * It holds no tokens. Firebase owns the session; this is only the data the
 * session would have fetched.
 */
import { invoke } from "@tauri-apps/api/core";
import { forgetAccountLog } from "./hooks/localSessions";

const isTauri =
  typeof window !== "undefined" && !!(window as unknown as { __TAURI_INTERNALS__?: unknown }).__TAURI_INTERNALS__;

/** Bumped when the shape changes; an older snapshot is ignored rather than guessed at. */
export const SNAPSHOT_VERSION = 2;

export type Snapshot = {
  version: number;
  uid: string;
  savedAt: number;
  handle: string | null;
  config: Record<string, unknown>;
  /** Display list. */
  blockedApps: string[];
  /**
   * The raw key -> exe and key -> deviceId maps. The enforcer push is computed
   * from these, not from the display list: seeding only the list made the push
   * send an empty blocklist and clear the enforcer on an offline boot.
   */
  blockedAppsRaw: Record<string, string>;
  blockedAppsMeta: Record<string, string>;
  permanentExe: string[];
  customBlocks: Record<string, string>;
  permanentBlocks: Record<string, string>;
  removedDefaults: string[];
  friends: { uid: string; name: string }[];
  /** Always empty now: what was read from it comes from sessionHistory (SYNC_SPEC 1). Older builds expect the field. */
  history: Record<string, number>;
  /** The 400 most recent entries, newest last, each with its `key`. */
  sessionHistory: Record<string, unknown>[];
};

export function emptySnapshot(uid: string): Snapshot {
  return {
    version: SNAPSHOT_VERSION,
    uid,
    savedAt: 0,
    handle: null,
    config: {},
    blockedApps: [],
    blockedAppsRaw: {},
    blockedAppsMeta: {},
    permanentExe: [],
    customBlocks: {},
    permanentBlocks: {},
    removedDefaults: [],
    friends: [],
    history: {},
    sessionHistory: [],
  };
}

const SNAPSHOT_SESSIONS = 400;

/**
 * The newest sessions by when they ended, each with its key. By time, not by
 * key: every "android-" key sorts before every "session-" one. The objective
 * stays out: nothing offline shows it.
 */
export function trimSessions(sessions: Record<string, unknown> | null): Record<string, unknown>[] {
  return Object.entries(sessions ?? {})
    .flatMap(([key, v]) => {
      if (!v || typeof v !== "object") return [];
      const { objective: _, ...rest } = v as Record<string, unknown>;
      return [{ ...rest, key } as Record<string, unknown>];
    })
    .sort((a, b) => (Number(a.timestamp) || 0) - (Number(b.timestamp) || 0))
    .slice(-SNAPSHOT_SESSIONS);
}

function isSnapshot(v: unknown): v is Snapshot {
  const s = v as Snapshot | null;
  return !!s && typeof s === "object" && s.version === SNAPSHOT_VERSION && typeof s.uid === "string" && !!s.uid;
}

/**
 * The snapshot on disk, or null. Never throws: a missing, unreadable or
 * stale-shaped file is simply "no snapshot", and the app boots as it did before.
 */
export async function readSnapshot(): Promise<Snapshot | null> {
  if (!isTauri) return null;
  try {
    const raw = await invoke<string | null>("read_snapshot");
    if (!raw) return null;
    const parsed = JSON.parse(raw);
    return isSnapshot(parsed) ? parsed : null;
  } catch (err) {
    console.warn("[LOCK-IN] snapshot read failed:", err);
    return null;
  }
}

/** Fire-and-forget. A failed snapshot write must never affect the UI. */
// ── Whose snapshot may be written (1.3.1 B2, M6) ─────────────────────────────
// The writer's last write on unmount used to land after sign-out had cleared
// the file, recreating snapshot.json for an account nobody was signed in to.
let owner: string | null = null;

/** The signed-in account, from useAuth. null once signed out. */
export function setSnapshotOwner(uid: string | null): void {
  owner = uid;
}

/** Only the account signed in right now may have its snapshot written. */
export function mayWriteSnapshot(snapshotUid: string, signedIn: string | null): boolean {
  return signedIn !== null && snapshotUid === signedIn;
}

/** Other things this PC keeps for the signed-in account, cleared with the snapshot. */
export const ACCOUNT_LOCAL_KEYS = ["parrot.settings"];

/**
 * Sign-out and Delete account: no snapshot.json, nothing cached for the
 * account. With a uid (Delete account), Rust also forgets the account's lists,
 * approvals and unsent records (forget_account; refused during a session).
 */
export async function forgetAccountLocally(deletedUid?: string): Promise<void> {
  owner = null;
  forgetBootSnapshot();
  for (const key of ACCOUNT_LOCAL_KEYS) {
    try {
      localStorage.removeItem(key);
    } catch {
      /* storage unavailable: nothing was kept there */
    }
  }
  await clearSnapshot();
  if (deletedUid) forgetAccountLog(deletedUid);
  if (deletedUid && isTauri) {
    await invoke("forget_account", { uid: deletedUid }).catch((err) =>
      console.warn("[LOCK-IN] forget_account failed:", err)
    );
  }
}

export function writeSnapshot(snapshot: Snapshot): void {
  if (!isTauri) return;
  if (!mayWriteSnapshot(snapshot.uid, owner)) return;
  invoke("write_snapshot", { json: JSON.stringify({ ...snapshot, savedAt: Date.now() }) }).catch((err) =>
    console.warn("[LOCK-IN] snapshot write failed:", err)
  );
}

/**
 * Sign-out and account deletion drop it. The snapshot is what tells the next
 * boot "there was a signed-in operator here", so leaving it behind would open
 * someone else's dashboard.
 */
export async function clearSnapshot(): Promise<void> {
  owner = null;
  if (!isTauri) return;
  try {
    await invoke("clear_snapshot");
  } catch (err) {
    console.warn("[LOCK-IN] snapshot clear failed:", err);
  }
}

// ── Boot cache ──────────────────────────────────────────────────────────────
// main.tsx loads this once before the first render, so every component can ask
// for it synchronously in a useState initialiser. That is what makes the
// dashboard paint with real data on frame one rather than after a round trip.
let boot: Snapshot | null = null;

export async function loadBootSnapshot(): Promise<Snapshot | null> {
  boot = await readSnapshot();
  return boot;
}

/** The snapshot this launch started from, or null. Synchronous. */
export function bootSnapshot(): Snapshot | null {
  return boot;
}

/** Forget it in-process too, so a sign-out does not leave it seeding state. */
export function forgetBootSnapshot(): void {
  boot = null;
}
