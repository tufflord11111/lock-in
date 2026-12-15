import { DEVICE_PLATFORM, toServerTime, type SessionKind } from "./sync";
import { SCHEDULE_CODES, codeOfRow, occurrence, scheduleCode, scheduleName, type Schedule, type ScheduleCode } from "./schedules";

/**
 * The account's sessions, from every device (docs/sync/SYNC_SPEC.md, sections 1
 * to 3): the one list the week, the goal, the streak, the history and the Pack
 * all count from. The phone does the same in domain/AccountLog.kt; the shared
 * cases are in accountLog.test.ts. Pure; useAccountLog.ts does the reading.
 *
 * Times are server time; a day is this PC's own calendar day.
 */
export type Status = "completed" | "aborted" | "bailed-out";

export interface LogEntry {
  /** The record's key. */
  id: string;
  sharedId: string | null;
  endedAt: number;
  /** Whole counted minutes; 0 for a break. */
  minutes: number;
  status: Status;
  /** null: from before the kind was kept, and not worked out. */
  kind: SessionKind | null;
  /** Which schedule, for a scheduled one. */
  schedule: ScheduleCode | null;
  device: string;
  /** Another device's session, followed here: only in this PC's own list. */
  follower: boolean;
}

/** How far back the account's sessions are read. */
export const BACK_MS = 400 * 86_400_000;
const MIN = 60_000;

/**
 * A session's length in minutes, to the nearest one: a schedule fires a few
 * seconds late, so a 10-minute one runs 9:57 and is still 10. Under a full
 * minute is 0. One rule for every count and screen, the phone's wholeMinutes
 * (SYNC_SPEC 1); Rust's whole_minutes records the same.
 */
export const wholeMinutes = (ms: number): number => (!(ms >= MIN) ? 0 : Math.floor((ms + MIN / 2) / MIN));
/** How far a session may be from a schedule's clock and still be that schedule's. */
const NEAR_MS = 3 * MIN;
/** Without a shared id (a 1.3.1 laptop), a followed session is the record that ended this close to it. */
const SAME_END_MS = 120_000;

const text = (v: unknown): string | null => (typeof v === "string" && v.trim() ? v : null);

function better(a: LogEntry, b: LogEntry): LogEntry {
  if (a.minutes !== b.minutes) return a.minutes > b.minutes ? a : b;
  if ((a.status === "completed") !== (b.status === "completed")) return a.status === "completed" ? a : b;
  return a.id > b.id ? a : b;
}

/** users/{uid}/sessionHistory as entries, anything unreadable left out. Two with one session id: the longer one. */
export function readLog(node: unknown): LogEntry[] {
  if (!node || typeof node !== "object") return [];
  const byId = new Map<string, LogEntry>();
  for (const [id, v] of Object.entries(node as Record<string, unknown>)) {
    if (!v || typeof v !== "object") continue;
    const r = v as Record<string, unknown>;
    if (typeof r.timestamp !== "number" || !(r.timestamp > 0)) continue;
    const kind = r.kind === "manual" || r.kind === "scheduled" ? r.kind : null;
    const entry: LogEntry = {
      id,
      sharedId: text(r.sessionId),
      endedAt: r.timestamp,
      minutes: typeof r.minutes === "number" ? Math.min(1440, Math.max(0, Math.floor(r.minutes))) : 0,
      status:
        r.bailedOut === true || r.status === "bailed-out" ? "bailed-out" : r.status === "completed" ? "completed" : "aborted",
      kind,
      schedule: kind === "scheduled" ? scheduleCode(r.schedule) : null,
      device: text(r.device) ?? "unknown",
      follower: false,
    };
    const key = entry.sharedId ?? id;
    const other = byId.get(key);
    byId.set(key, other ? better(entry, other) : entry);
  }
  return [...byId.values()];
}

/** A session Rust ended here, before its record is up (or, for a followed one, before its starter's is). */
export interface LocalRecord {
  ended_at: number;
  minutes: number;
  status: string;
  session_id?: string | null;
  follower?: boolean;
  scheduled?: boolean;
}

export function localEntry(r: LocalRecord, offsetMs: number): LogEntry {
  return {
    id: `session-${r.ended_at}`,
    sharedId: text(r.session_id),
    endedAt: toServerTime(r.ended_at, offsetMs),
    minutes: Math.max(0, Math.floor(r.minutes)),
    status: r.status === "bailed-out" ? "bailed-out" : r.status === "completed" ? "completed" : "aborted",
    kind: r.scheduled ? "scheduled" : "manual",
    schedule: null,
    device: DEVICE_PLATFORM,
    follower: r.follower === true,
  };
}

/**
 * This PC's finished sessions laid over the account's records, each session
 * once. The record wins as soon as it is there; a followed session gives way
 * to the starter's record.
 */
export function mergeLog(local: LogEntry[], account: LogEntry[]): LogEntry[] {
  const keys = new Set(account.map((e) => e.id));
  const shared = new Set(account.flatMap((e) => (e.sharedId ? [e.sharedId] : [])));
  const seen = new Set<string>();
  const mine = local.filter((e) => {
    if (seen.has(e.id)) return false;
    seen.add(e.id);
    if (e.sharedId && shared.has(e.sharedId)) return false;
    if (!e.follower) return !keys.has(e.id);
    return !account.some(
      (a) =>
        (!e.sharedId || !a.sharedId) && a.device !== DEVICE_PLATFORM && Math.abs(a.endedAt - e.endedAt) <= SAME_END_MS
    );
  });
  return [...account, ...mine];
}

// ── Records from before the kind was kept ────────────────────────────────────

/** Which of `schedules` the old record `e` ran as, or null: the matching rule of section 1. */
export function fit(e: LogEntry, schedules: Schedule[]): Schedule | null {
  // Only the phone has schedules; a break has no length, so nothing to go by.
  if (e.device !== "android" || e.minutes <= 0) return null;
  const end = e.endedAt;
  const start = end - e.minutes * MIN;
  const startDay = new Date(start);
  return (
    schedules.find((s) =>
      [-1, 0].some((back) => {
        const day = new Date(startDay.getFullYear(), startDay.getMonth(), startDay.getDate() + back);
        if (!s.days.includes(day.getDay() || 7)) return false;
        const occ = occurrence(s, day);
        if (start < occ.start - NEAR_MS || start >= occ.end) return false;
        // As long as the schedule: a sleeping phone records its end, and so its start, late.
        if (Math.abs(end - start - (occ.end - occ.start)) <= NEAR_MS) return true;
        // Else on time, or late (the phone was off) and run to its end.
        return (
          end <= occ.end + NEAR_MS &&
          (start <= occ.start + NEAR_MS || (end >= occ.end - NEAR_MS && end - start >= 4 * MIN))
        );
      })
    ) ?? null
  );
}

/** What was worked out for old records: the record's key to "manual" or its schedule's code. */
export type KeptKinds = Record<string, "manual" | ScheduleCode>;

/**
 * Each entry with its kind: the record's, else what was settled on before, else
 * worked out from `schedules` and kept, so changing a schedule later doesn't
 * change a week that's over. `schedules` null: not heard yet, so nothing is
 * settled. An empty list settles nothing either: the phone takes its rows down
 * on sign-out and without Pro.
 */
export function stampKinds(
  entries: LogEntry[],
  kept: KeptKinds,
  schedules: Schedule[] | null
): { entries: LogEntry[]; kept: KeptKinds } {
  const next: KeptKinds = {};
  const out = entries.map((e): LogEntry => {
    if (e.kind) return e;
    let code = kept[e.id];
    if (!code) {
      const s = fit(e, schedules ?? []);
      code = s ? codeOfRow(s.id) : "manual";
      if (!schedules?.length) return { ...e, kind: "manual" };
    }
    next[e.id] = code;
    return code === "manual" ? { ...e, kind: "manual" } : { ...e, kind: "scheduled", schedule: code };
  });
  return { entries: out, kept: next };
}

// ── What the screens count ──────────────────────────────────────────────────

const dayOf = (ms: number) => new Date(ms).toLocaleDateString("en-CA");
const dayAt = (now: number, back: number) => {
  const d = new Date(now);
  return new Date(d.getFullYear(), d.getMonth(), d.getDate() - back);
};

/** Sessions the user started: the only ones that count as focus time (section 2). */
export const focusSessions = (entries: LogEntry[]) => entries.filter((e) => e.kind !== "scheduled");

/** Monday 00:00 of the week `now` is in, this PC's calendar. */
export function weekStartMs(now: number): number {
  return dayAt(now, (new Date(now).getDay() + 6) % 7).getTime();
}

const inWeek = (e: LogEntry, now: number) => e.endedAt >= weekStartMs(now) && e.endedAt <= now;

export interface WeekNumbers {
  minutes: number;
  /** Sessions with counted minutes. */
  sessions: number;
  /** Completed ones: what the weekly goal counts. */
  completed: number;
  activeDays: number;
  /** Minutes for each day, Monday first; days to come are 0. */
  bars: number[];
}

/** This week, Monday 00:00 to now, every device together. */
export function weekNumbers(entries: LogEntry[], now: number): WeekNumbers {
  const week = focusSessions(entries).filter((e) => inWeek(e, now));
  const bars = [0, 0, 0, 0, 0, 0, 0];
  for (const e of week) bars[(new Date(e.endedAt).getDay() + 6) % 7] += e.minutes;
  return {
    minutes: bars.reduce((a, b) => a + b, 0),
    sessions: week.filter((e) => e.minutes > 0).length,
    completed: week.filter((e) => e.status === "completed").length,
    activeDays: bars.filter((m) => m > 0).length,
    bars,
  };
}

/** Counted minutes for each of the last `count` days, oldest first. */
export function dayMinutes(entries: LogEntry[], now: number, count: number): { date: string; minutes: number }[] {
  const by = new Map<string, number>();
  for (const e of focusSessions(entries)) by.set(dayOf(e.endedAt), (by.get(dayOf(e.endedAt)) ?? 0) + e.minutes);
  return Array.from({ length: count }, (_, i) => {
    const date = dayOf(dayAt(now, count - 1 - i).getTime());
    return { date, minutes: by.get(date) ?? 0 };
  });
}

/**
 * Days in a row with a completed session the user started, on any device
 * (section 3): ending today, or yesterday while today has none yet. `best` is
 * the longest run there is a record of.
 */
export function streakOf(entries: LogEntry[], now: number): { current: number; best: number } {
  const done = new Set(focusSessions(entries).filter((e) => e.status === "completed").map((e) => dayOf(e.endedAt)));
  const runFrom = (back: number) => {
    let n = 0;
    while (done.has(dayOf(dayAt(now, back + n).getTime()))) n++;
    return n;
  };
  const current = runFrom(done.has(dayOf(now)) ? 0 : 1);
  let best = current;
  for (let back = 0; back <= BACK_MS / 86_400_000; ) {
    const n = runFrom(back);
    best = Math.max(best, n);
    back += n + 1;
  }
  return { current, best };
}

/**
 * "Night lock kept: 6 of 7 nights", one line for each schedule that ran this
 * week. Kept: not ended with a break. Out of the ones that started, so a night
 * the phone was off isn't a broken one.
 */
export function keptLines(entries: LogEntry[], now: number): string[] {
  // One followed here has no name until the phone's record of it arrives.
  const ran = entries.filter((e) => e.kind === "scheduled" && e.schedule !== null && inWeek(e, now));
  return SCHEDULE_CODES.flatMap((code) => {
    const of = ran.filter((e) => e.schedule === code);
    if (of.length === 0) return [];
    const kept = of.filter((e) => e.status !== "bailed-out").length;
    const unit = code === "night" ? "night" : code === "own" ? "time" : "day";
    return [`${scheduleName(code)} kept: ${kept} of ${of.length} ${unit}${of.length === 1 ? "" : "s"}`];
  });
}
