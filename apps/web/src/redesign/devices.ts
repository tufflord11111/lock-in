/**
 * The connected system as the PC reads it (1.4 redesign, behind REDESIGN_14).
 * The PC's side of Android 0.6's DeviceLinks and HonestMinutes, with the same
 * rules so both show the same numbers:
 *   users/$uid/devices/{id}             { lastSeen (server ms), kind, name }
 *   users/$uid/sessionDevices/{sid}/{id} lockedMinutes, as a number or { lockedMinutes, from, to }
 * Online = seen within ONLINE_MS of the server's now. Pure: no Firebase here.
 */

/** Seen this recently: online. Android's window; the PC beats every 60 s. */
export const ONLINE_MS = 2 * 60_000;

export type PhoneState = "not-connected" | "online" | "offline";

export interface Phone {
  id: string;
  /** The name the phone gave itself, if any. */
  name: string | null;
  state: "online" | "offline";
  lastSeen: number;
}

const obj = (v: unknown): Record<string, unknown> | null =>
  v !== null && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, unknown>) : null;

/**
 * The account's Android devices from the whole `devices` node, latest seen
 * first. A row counts only with kind (or platform) "android" and a numeric
 * lastSeen above 0; a lastSeen in the future (clock skew) counts as now.
 */
export function phones(devices: unknown, serverNow: number): Phone[] {
  const rows = obj(devices);
  if (!rows) return [];
  const out: Phone[] = [];
  for (const [id, v] of Object.entries(rows)) {
    const row = obj(v);
    if (!row || (row.kind !== "android" && row.platform !== "android")) continue;
    const seen = row.lastSeen;
    if (typeof seen !== "number" || !Number.isFinite(seen) || seen <= 0) continue;
    const name = typeof row.name === "string" && row.name.trim() ? row.name.trim().slice(0, 40) : null;
    out.push({ id, name, lastSeen: seen, state: serverNow - seen <= ONLINE_MS ? "online" : "offline" });
  }
  return out.sort((a, b) => b.lastSeen - a.lastSeen);
}

/** One word for all of them: online if any is, offline if one ever reported in, else not connected. */
export function phoneState(list: Phone[]): PhoneState {
  if (list.length === 0) return "not-connected";
  return list.some((p) => p.state === "online") ? "online" : "offline";
}

/** A device's locked minutes in a sessionDevices value: a number, or { lockedMinutes }. null if neither. */
export function lockedMinutesOf(v: unknown): number | null {
  const n = typeof v === "number" ? v : obj(v)?.lockedMinutes;
  return typeof n === "number" && Number.isFinite(n) && n >= 0 ? Math.floor(n) : null;
}

/**
 * Whether a device is locked in the running session now, by its own row: the
 * row's `to` (the last moment it was seen enforcing) within ONLINE_MS. Seen
 * online is not locked; a bare number (no `to`) can't say it's live.
 */
export function lockedNow(sessionRows: unknown, deviceId: string, serverNow: number): boolean {
  const row = obj(obj(sessionRows)?.[deviceId]);
  return !!row && typeof row.to === "number" && serverNow - row.to <= ONLINE_MS;
}

export interface Split {
  honest: number;
  pcOnly: number;
}

/**
 * One session: `pcMinutes` this PC counted, `rows` the sessionDevices/{sid}
 * node. Honest = the smallest other device's total, capped at this PC's own;
 * the rest is "This PC only". No other device's row: all "This PC only".
 */
export function sessionSplit(pcMinutes: number, rows: unknown, thisDevice: string): Split {
  const pc = Math.max(0, Math.floor(pcMinutes));
  const mins = Object.entries(obj(rows) ?? {})
    .filter(([id]) => id !== thisDevice)
    .map(([, v]) => lockedMinutesOf(v))
    .filter((n): n is number => n !== null);
  if (mins.length === 0) return { honest: 0, pcOnly: pc };
  const honest = Math.min(pc, ...mins);
  return { honest, pcOnly: pc - honest };
}

/** Devices locked in one session: this PC plus each other with locked minutes above 0. */
export function devicesInSession(rows: unknown, thisDevice: string): number {
  return (
    1 +
    Object.entries(obj(rows) ?? {}).filter(([id, v]) => id !== thisDevice && (lockedMinutesOf(v) ?? 0) > 0).length
  );
}

/** A week: each session's split added up. `rows` by session id; a session without an id is this PC only. */
export function weekSplit(
  sessions: { minutes: number; sessionId: string | null }[],
  rows: Record<string, unknown>,
  thisDevice: string
): Split {
  return sessions.reduce<Split>(
    (acc, s) => {
      const one = sessionSplit(s.minutes, s.sessionId ? rows[s.sessionId] : null, thisDevice);
      return { honest: acc.honest + one.honest, pcOnly: acc.pcOnly + one.pcOnly };
    },
    { honest: 0, pcOnly: 0 }
  );
}
