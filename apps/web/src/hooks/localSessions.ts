import { localEntry, type LocalRecord, type LogEntry } from "./accountLog";

/**
 * What this PC itself knows of the account's sessions: its own that aren't up
 * yet, the ones it followed, what was settled for old records with no kind, and
 * the weekly goal last agreed on.
 * Kept in localStorage under the account's id, as keys, times and minutes only.
 * Sign-out leaves it (the account's numbers must come back the same); Delete
 * account removes it.
 */
const followedKey = (uid: string) => `lockin_followed.${uid}`;
export const goalKey = (uid: string) => `lockin_goal.${uid}`;
export const kindsKey = (uid: string) => `lockin_kinds.${uid}`;
/** More than this and the oldest go: each one's record is long up by then. */
const MAX_FOLLOWED = 300;

export function readJson<T>(key: string, empty: T): T {
  try {
    return (JSON.parse(localStorage.getItem(key) ?? "null") as T | null) ?? empty;
  } catch {
    return empty;
  }
}
export function writeJson(key: string, value: unknown): void {
  try {
    localStorage.setItem(key, JSON.stringify(value));
  } catch {
    /* storage unavailable: worked out again next time */
  }
}

const NONE: LogEntry[] = [];
let mine: { uid: string; list: LogEntry[] } | null = null;
let waiting: { uid: string | null; list: LogEntry[] } = { uid: null, list: [] };
const listeners = new Set<() => void>();
export const subscribeLocal = (l: () => void) => {
  listeners.add(l);
  return () => void listeners.delete(l);
};

export function localSessions(uid: string | undefined): LogEntry[] {
  if (!uid) return NONE;
  if (mine?.uid !== uid) mine = { uid, list: [...(waiting.uid === uid ? waiting.list : []), ...readJson<LogEntry[]>(followedKey(uid), [])] };
  return mine.list;
}

/**
 * From the history flush: the sessions Rust holds for this account that aren't
 * up yet. A followed one is remembered here, because Rust lets go of it and its
 * starter may be offline for days.
 */
export function noteLocalSessions(uid: string, records: LocalRecord[], offsetMs: number): void {
  const entries = records.map((r) => localEntry(r, offsetMs));
  const followed = entries.filter((e) => e.follower);
  if (followed.length > 0) {
    const had = readJson<LogEntry[]>(followedKey(uid), []);
    const fresh = followed.filter((e) => !had.some((h) => h.id === e.id));
    if (fresh.length > 0) writeJson(followedKey(uid), [...had, ...fresh].slice(-MAX_FOLLOWED));
  }
  const own = entries.filter((e) => !e.follower);
  if (followed.length === 0 && own.length === 0 && waiting.list.length === 0) return;
  waiting = { uid, list: own };
  mine = null;
  listeners.forEach((l) => l());
}

/** Delete account: what this PC kept for it goes too. */
export function forgetAccountLog(uid: string): void {
  for (const key of [followedKey(uid), kindsKey(uid), goalKey(uid)]) {
    try {
      localStorage.removeItem(key);
    } catch {
      /* nothing was kept there */
    }
  }
  waiting = { uid: null, list: [] };
  mine = null;
}

