import type { AppTab } from "../components/BottomNav";
import { focusSessions, weekStartMs, type LogEntry } from "../hooks/accountLog";
import { DEVICE_PLATFORM } from "../hooks/sync";

/**
 * Progress and the nav, 1.4 redesign (behind REDESIGN_14). Pure: the screen
 * reads sessionHistory and sessionDevices and hands them here.
 */

export interface WeekSession {
  minutes: number;
  sessionId: string | null;
}

/**
 * This week's sessions this app recorded: what the honest and "This PC only"
 * split is about. The week's total and bars count every device
 * (accountLog.ts, weekNumbers).
 */
export function thisPcWeek(entries: LogEntry[], now: number): WeekSession[] {
  const from = weekStartMs(now);
  return focusSessions(entries)
    .filter((e) => e.device === DEVICE_PLATFORM && !e.follower && e.endedAt >= from && e.endedAt <= now && e.minutes > 0)
    .map((e) => ({ minutes: e.minutes, sessionId: e.sharedId }));
}

/** Sessions completed on the account, any device: what opens the nav. */
export function completedCount(history: unknown): number {
  if (!history || typeof history !== "object") return 0;
  return Object.values(history as Record<string, unknown>).filter(
    (v) => !!v && typeof v === "object" && (v as Record<string, unknown>).status === "completed"
  ).length;
}

/**
 * The tabs shown, by sessions completed: home and blocks always (blocks holds
 * the settings, sign-out among them); plan after the first; progress and
 * friends after the third. Not known yet: the first two only.
 */
export function navTabs(completed: number | null): AppTab[] {
  const n = completed ?? 0;
  return [
    "home",
    ...(n >= 1 ? (["analytics"] as AppTab[]) : []),
    ...(n >= 3 ? (["progress", "pack"] as AppTab[]) : []),
    "settings",
  ];
}
