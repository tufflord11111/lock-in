/**
 * Laptop → phone wake-up (docs/sync-paywall/DESIGN.md, "Transport recommendation").
 *
 * When `users/{uid}/sessionState` changes in a way a phone has to act on, send one high-priority FCM *data*
 * message to each of the user's Android devices. The message is only a tickle: `{t:"session", id}`. The phone
 * reads `sessionState` itself and reconciles, so a lost, late or duplicated message can't put it in a wrong state,
 * and the next app open or watcher tick catches up on anything missed.
 *
 * Everything here is pure except `wake`, which takes its database and messaging as arguments so the tests
 * can stub them.
 */

export type Json = Record<string, unknown>;

/** The fields of sessionState that change what a phone should be doing. Anything else (`v`, `objective`…) doesn't. */
const MEANINGFUL = ["isActive", "id", "endTime", "startedAt", "bailoutEnd", "bailoutBy", "guard"] as const;

/** FCM allows at most 500 messages per sendEach call. */
export const BATCH = 500;
/** A wake-up for a session that has ended is still worth delivering for a while, so the phone can stand down. */
export const ENDED_TTL_MS = 60 * 60 * 1000;
/** Never ask FCM to hold a message longer than a day. */
export const MAX_TTL_MS = 24 * 60 * 60 * 1000;

export interface Device { id: string; token: string }
export interface WakePlan {
  data: { t: "session"; id: string; active: "1" | "0" };
  ttlMs: number;
  devices: Device[];
}

function obj(v: unknown): Json | null {
  return v !== null && typeof v === "object" && !Array.isArray(v) ? (v as Json) : null;
}

function str(v: unknown): string | null {
  return typeof v === "string" && v.length > 0 ? v : null;
}

/** True when the write changed something a phone has to react to. */
export function meaningful(before: unknown, after: unknown): boolean {
  const b = obj(before), a = obj(after);
  if (!b && !a) return false;
  if (!b || !a) return true; // created or deleted
  return MEANINGFUL.some((k) => JSON.stringify(b[k] ?? null) !== JSON.stringify(a[k] ?? null));
}

/**
 * The device whose own write this was, so it isn't woken for its own change: the device that armed a new
 * bail-out fuse, else the device that started a new session. Anything else wakes every Android device
 * (waking the writer too is harmless: the phone reconciles to what it already shows).
 */
export function writer(before: unknown, after: unknown): string | null {
  const b = obj(before) ?? {}, a = obj(after);
  if (!a) return null;
  if (a.bailoutEnd !== undefined && a.bailoutEnd !== b.bailoutEnd) return str(a.bailoutBy);
  if (a.id !== undefined && a.id !== b.id) return str(a.originDeviceId);
  if (a.isActive === true && b.isActive !== true) return str(a.originDeviceId);
  return null;
}

/** Android devices with a token, minus the writer. Tokens are deduplicated (a reinstall can leave two entries). */
export function androidDevices(devices: unknown, skip: string | null): Device[] {
  const out: Device[] = [];
  const seen = new Set<string>();
  for (const [id, raw] of Object.entries(obj(devices) ?? {})) {
    const d = obj(raw);
    if (!d || d.platform !== "android" || id === skip) continue;
    const token = str(d.fcmToken);
    if (!token || token.length > 4096 || seen.has(token)) continue;
    seen.add(token);
    out.push({ id, token });
  }
  return out;
}

/** What to send for this write, or null when no phone needs waking. */
export function plan(before: unknown, after: unknown, devices: unknown, now: number): WakePlan | null {
  if (!meaningful(before, after)) return null;
  const targets = androidDevices(devices, writer(before, after));
  if (targets.length === 0) return null;
  const a = obj(after);
  const active = a?.isActive === true;
  const end = typeof a?.endTime === "number" ? a.endTime : 0;
  // A live session's wake-up is useful until it ends; an ended one only briefly.
  const ttlMs = active ? Math.min(MAX_TTL_MS, Math.max(ENDED_TTL_MS, end - now)) : ENDED_TTL_MS;
  return {
    data: { t: "session", id: str(a?.id) ?? str(obj(before)?.id) ?? "", active: active ? "1" : "0" },
    ttlMs,
    devices: targets,
  };
}

/** The FCM message for one device: data only (no notification), high priority, newest replaces older. */
export function message(p: WakePlan, d: Device) {
  return {
    token: d.token,
    data: p.data,
    android: { priority: "high" as const, ttl: p.ttlMs, collapseKey: "session" },
  };
}

/** FCM error codes that mean the token will never work again. */
const DEAD = new Set(["messaging/registration-token-not-registered", "messaging/invalid-registration-token"]);
export function deadToken(code: string | undefined): boolean {
  return code !== undefined && DEAD.has(code);
}

export interface WakeDeps {
  /** Reads users/{uid}/devices. */
  devices(uid: string): Promise<unknown>;
  /** Sends; one result per message, in order. */
  send(messages: ReturnType<typeof message>[]): Promise<{ ok: boolean; code?: string }[]>;
  /** Removes devices/{id}/fcmToken if it still equals `token` (a newer token is left alone). */
  forget(uid: string, id: string, token: string): Promise<void>;
  now(): number;
}

export interface WakeResult { sent: number; failed: number; pruned: string[] }

export async function wake(uid: string, before: unknown, after: unknown, deps: WakeDeps): Promise<WakeResult> {
  const result: WakeResult = { sent: 0, failed: 0, pruned: [] };
  if (!meaningful(before, after)) return result;
  const p = plan(before, after, await deps.devices(uid), deps.now());
  if (!p) return result;
  for (let i = 0; i < p.devices.length; i += BATCH) {
    const chunk = p.devices.slice(i, i + BATCH);
    const res = await deps.send(chunk.map((d) => message(p, d)));
    for (let j = 0; j < chunk.length; j++) {
      if (res[j]?.ok) { result.sent++; continue; }
      result.failed++;
      if (deadToken(res[j]?.code)) {
        await deps.forget(uid, chunk[j].id, chunk[j].token);
        result.pruned.push(chunk[j].id);
      }
    }
  }
  return result;
}
