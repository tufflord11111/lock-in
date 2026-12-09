/**
 * "Minutes today" per device (desktop-sync). Pure, tested in deviceDay.test.ts.
 *
 * Each device resets only its OWN users/$uid/devices/{id} counter when its day
 * changes. The old reset set the whole devices node to null once a day, which
 * also wiped the phone's entry and its FCM token. Every entry now says which
 * day its minutes are for (minutesDate), so a device that hasn't run today
 * counts nothing, without anyone resetting it.
 */

export interface DeviceEntry {
  minutesToday?: unknown;
  minutesDate?: unknown;
  lastSync?: unknown;
}

/** The update for this device's own entry when its day has changed, or null. */
export function ownDailyReset(entry: DeviceEntry | null | undefined, today: string): Record<string, unknown> | null {
  if (entry && entry.minutesDate === today) return null;
  return { minutesToday: 0, minutesDate: today };
}

/**
 * The minutes an entry counts for `today`. One with minutesDate counts only on
 * that day; one written by an older build (no minutesDate) counts if it synced
 * today, as the day-wide wipe used to make true.
 */
export function minutesTodayOf(entry: DeviceEntry | null | undefined, today: string, dayOf: (ms: number) => string): number {
  if (!entry || typeof entry.minutesToday !== "number" || entry.minutesToday < 0) return 0;
  if (typeof entry.minutesDate === "string") return entry.minutesDate === today ? entry.minutesToday : 0;
  return typeof entry.lastSync === "number" && dayOf(entry.lastSync) === today ? entry.minutesToday : 0;
}
