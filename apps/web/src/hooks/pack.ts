import { focusSessions, weekNumbers, weekStartMs, type LogEntry } from "./accountLog";

/**
 * The Pack (docs/sync/SYNC_SPEC.md, sections 5 and 6): who is locked in, and
 * this week's board. The phone does the same in domain/Pack.kt; the shared
 * cases are in pack.test.ts. Pure.
 */
export const PACK_COPY = {
  share: "Share my minutes",
  shareNote: "Friends see your username and your locked-in minutes this week. Never your apps or your screen time.",
  shareOff: "Turn it on to see friends who share theirs.",
  alone: "Friends who share their minutes show up here.",
  you: "You",
  remove: "Remove",
  removeTitle: (name: string) => `Remove ${name}?`,
  removeBody: "You'll leave each other's Pack.",
  cancel: "Cancel",
  offline: "You're offline. Try again when you're back online.",
  since: (time: string) => `since ${time}`,
} as const;

/** "45 min", "2 h", "1 h 40 min". */
export function packTime(minutes: number): string {
  if (minutes < 60) return `${minutes} min`;
  return minutes % 60 === 0 ? `${minutes / 60} h` : `${Math.floor(minutes / 60)} h ${minutes % 60} min`;
}

// ── Presence: a row for each device ─────────────────────────────────────────

/** The session running on this PC: when it started (server time), and whether a schedule started it. */
export interface RunningHere {
  startedAt: number;
  scheduled: boolean;
}

/**
 * This PC's own row. Locked in since the session's own start; a schedule's
 * session is only "online" (a night lock isn't focus). "now" is the server's
 * clock when it lands.
 */
export function ownRow(running: RunningHere | null, serverNow: number): { state: "locked-in" | "online"; lastChanged: number | "now" } {
  if (!running || running.scheduled) return { state: "online", lastChanged: "now" };
  return { state: "locked-in", lastChanged: Math.min(running.startedAt, serverNow) };
}

const node = (v: unknown): Record<string, unknown> | null =>
  v && typeof v === "object" ? (v as Record<string, unknown>) : null;

/**
 * Does the server's presence node still need this PC's row? Another device's
 * older build wipes the whole node; the two old fields are taken down.
 */
export function rowNeedsWriting(presence: unknown, deviceId: string, want: ReturnType<typeof ownRow>): boolean {
  const p = node(presence);
  if (p && ("state" in p || "lastChanged" in p)) return true;
  const row = node(p?.[deviceId]);
  if (row?.state !== want.state) return true;
  // Within a minute is the same start: the clocks' offset moves a little.
  return want.lastChanged !== "now" && !(Math.abs(Number(row.lastChanged) - want.lastChanged) <= 60_000);
}

/** A session runs at most this long: older, and the device went away in the middle of one. */
const STALE_MS = 24 * 3_600_000;
const SKEW_MS = 5 * 60_000;

/** Every device's row, and the one desktop 1.3.x keeps on the node itself. */
function rows(presence: unknown): { state: unknown; at: number }[] {
  const p = node(presence);
  if (!p) return [];
  return [p, ...Object.values(p)].flatMap((v) => {
    const r = node(v);
    return r && typeof r.lastChanged === "number" ? [{ state: r.state, at: r.lastChanged }] : [];
  });
}

/** When their session started, on whichever device started first; null when they aren't locked in on any. */
export function lockedSince(presence: unknown, serverNow: number): number | null {
  const at = rows(presence)
    .filter((r) => r.state === "locked-in" && serverNow - r.at >= -SKEW_MS && serverNow - r.at < STALE_MS)
    .map((r) => r.at);
  return at.length ? Math.min(...at) : null;
}

/** All their devices as one: locked in anywhere, else online anywhere, else offline. */
export function presenceStatus(presence: unknown, serverNow: number): "locked-in" | "online" | "offline" {
  if (lockedSince(presence, serverNow) !== null) return "locked-in";
  return rows(presence).some((r) => r.state === "online") ? "online" : "offline";
}

// ── This week's board ───────────────────────────────────────────────────────

const MAX_WEEK_MIN = 7 * 1440;
const clamp = (n: number) => Math.min(MAX_WEEK_MIN, Math.max(0, Math.floor(n)));

/** The Monday that starts this week, as the pack node names it: "2026-12-14". */
export const weekKey = (now: number): string => new Date(weekStartMs(now)).toLocaleDateString("en-CA");

/** This week's minutes, as the Pack says them: the one calculation every screen uses. */
export const packMinutes = (entries: LogEntry[], now: number): number => clamp(weekNumbers(focusSessions(entries), now).minutes);

/** A pack node's minutes for `week`: null when they don't share, 0 while it is still an earlier week's. */
export function sharedMinutes(pack: unknown, week: string): number | null {
  const p = node(pack);
  if (!p || typeof p.minutes !== "number") return null;
  return p.week === week ? clamp(p.minutes) : 0;
}

export interface Place {
  rank: number;
  id: string;
  name: string;
  minutes: number;
  me: boolean;
}

/** You and the friends who share, by minutes. Equal minutes share a place; you come first in it, then by name. */
export function packBoard(mine: number, friends: { id: string; name: string; minutes: number | null }[]): Place[] {
  const all = [
    { id: "me", name: PACK_COPY.you, minutes: mine, me: true },
    ...friends.flatMap((f) => (f.minutes === null ? [] : [{ id: f.id, name: f.name, minutes: f.minutes, me: false }])),
  ];
  return all
    .sort((a, b) => b.minutes - a.minutes || Number(b.me) - Number(a.me) || a.name.localeCompare(b.name))
    .map((p) => ({ ...p, rank: 1 + all.filter((o) => o.minutes > p.minutes).length }));
}

// ── Friends ─────────────────────────────────────────────────────────────────

/** users/{uid}/friends, uid to key: the uid is the key; an old entry has it as the value. */
export function friendKeys(friends: unknown): Record<string, string> {
  const out: Record<string, string> = {};
  for (const [key, v] of Object.entries(node(friends) ?? {})) out[typeof v === "string" && v ? v : key] = key;
  return out;
}

/** Out of each other's list, and any request between you. `key`: their entry's key in your list. */
export function removeFriendUpdates(me: string, them: string, key: string): Record<string, null> {
  return {
    [`users/${me}/friends/${key}`]: null,
    [`users/${them}/friends/${me}`]: null,
    [`friendRequests/${me}/${them}`]: null,
    [`friendRequests/${them}/${me}`]: null,
  };
}
