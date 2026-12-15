/**
 * users/{uid}/schedules/{id}: the phone's schedules (docs/sync/SYNC_SPEC.md, section 4).
 * The phone writes them and runs them; this PC only reads. Pure.
 */
export interface Schedule {
  id: string;
  /** 1 (Monday) to 7 (Sunday). */
  days: number[];
  /** Minutes after local midnight. endMin ≤ startMin runs past midnight. */
  startMin: number;
  endMin: number;
  enabled: boolean;
  deviceId: string;
}

export const SCHEDULE_CODES = ["night", "morning", "focus", "me", "own"] as const;
export type ScheduleCode = (typeof SCHEDULE_CODES)[number];

const NAMES: Record<ScheduleCode, string> = {
  night: "Night lock",
  morning: "Morning lock",
  focus: "Focus time",
  me: "Me time",
  own: "Your schedule",
};

const isCode = (v: unknown): v is ScheduleCode => (SCHEDULE_CODES as readonly unknown[]).includes(v);

/** Which schedule a history record or a row names; anything unknown is "own". */
export const scheduleCode = (v: unknown): ScheduleCode => (isCode(v) ? v : "own");
export const scheduleName = (code: ScheduleCode): string => NAMES[code];

/** The phone's own names for the ones its setup makes; a row's id ends with one of them. */
const PREFIX = "first-run-";

/** A row's id is "{last 8 of deviceId}-{the phone's own id}". */
export function codeOfRow(id: string): ScheduleCode {
  const own = id.slice(9);
  return own.startsWith(PREFIX) ? scheduleCode(own.slice(PREFIX.length)) : "own";
}

const minute = (v: unknown): v is number => typeof v === "number" && Number.isInteger(v) && v >= 0 && v <= 1439;

/** The rows that can be read, by start time. */
export function readSchedules(node: unknown): Schedule[] {
  if (!node || typeof node !== "object") return [];
  return Object.entries(node as Record<string, unknown>)
    .flatMap(([id, v]): Schedule[] => {
      const r = v as Record<string, unknown> | null;
      if (!r || typeof r !== "object" || !minute(r.startMin) || !minute(r.endMin)) return [];
      const days = [...new Set(String(r.days ?? ""))].map(Number).filter((d) => d >= 1 && d <= 7).sort();
      if (days.length === 0) return [];
      return [
        { id, days, startMin: r.startMin, endMin: r.endMin, enabled: r.enabled === true, deviceId: String(r.deviceId ?? "") },
      ];
    })
    .sort((a, b) => a.startMin - b.startMin || a.id.localeCompare(b.id));
}

/** When `s` runs on the calendar day `day` (any time on it), this PC's clock. */
export function occurrence(s: Schedule, day: Date): { start: number; end: number } {
  const at = (d: number, min: number) => new Date(day.getFullYear(), day.getMonth(), day.getDate() + d, 0, min).getTime();
  return { start: at(0, s.startMin), end: at(s.endMin <= s.startMin ? 1 : 0, s.endMin) };
}

// ── The plan page ───────────────────────────────────────────────────────────

export const SCHEDULES_TEXT = {
  title: "Phone schedules",
  body: "Your phone starts these by itself, and locks your other devices when they're online.",
  edit: "Edit on your phone",
  empty: "No schedules yet. Make one on your phone and it shows up here.",
  failed: "Couldn't load your schedules. Check your connection.",
  off: "Off",
} as const;

const DAY_NAMES = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];

/** "Every day", "Mon–Fri", "Sat, Sun". */
export function daysText(days: number[]): string {
  const key = days.join("");
  if (key === "1234567") return "Every day";
  if (key === "12345") return "Mon–Fri";
  return days.map((d) => DAY_NAMES[d - 1]).join(", ");
}

/** "10:30 pm – 7:00 am", in this PC's own time format; a schedule past midnight says so. */
export function timesText(s: Schedule, locale?: string): string {
  const at = (min: number) =>
    new Date(2026, 0, 1, 0, min).toLocaleTimeString(locale ? [locale] : [], { hour: "numeric", minute: "2-digit" });
  return `${at(s.startMin)} – ${at(s.endMin)}${s.endMin <= s.startMin ? " the next day" : ""}`;
}
