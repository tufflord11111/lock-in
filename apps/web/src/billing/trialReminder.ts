import { PRICE_MONTHLY, PRICE_YEARLY, type Entitlement } from "./entitlement";

/**
 * The free week's reminder on the PC (1.4.0). Singapore's Consumer Protection
 * (Fair Trading) (Opt-Out Practices) Regulations, reg 5: before a free trial
 * turns into a paid plan, remind at least 3 working days (Mon-Fri, not a
 * Singapore public holiday) before it ends and not more than 14 working days
 * before. The reminder says the date it ends, the price that starts, and how
 * to cancel or keep it.
 *
 * The PC shows it in the app (a toast, and a banner in Settings → Subscription)
 * from trial start + 2 days, or sooner when that would leave fewer than 3
 * working days. The billing server's email is separate (not here).
 *
 * Pure: no Firebase, no React (trialReminder.test.ts).
 */

const DAY = 86_400_000;
export const TRIAL_MS = 7 * DAY;
/** The usual moment: trial start + 2 days (5 calendar days before the end). */
export const PREFERRED_AFTER_START_MS = 2 * DAY;
export const MIN_WORKING_DAYS = 3;
export const MAX_WORKING_DAYS = 14;

/** Singapore has no daylight saving: UTC+8 all year. */
const SGT_MS = 8 * 3_600_000;

/**
 * Singapore public holidays, as MOM publishes them
 * (mom.gov.sg/employment-practices/public-holidays, read 2026-12-10). A
 * Sunday holiday's Monday is listed too: counting it as a holiday only makes
 * the reminder earlier, never later. Add each year when MOM publishes it.
 */
export const SG_PUBLIC_HOLIDAYS: ReadonlySet<string> = new Set([
  // 2026
  "2026-01-01", "2026-02-17", "2026-02-18", "2026-03-21", "2026-04-03", "2026-05-01",
  "2026-05-27", "2026-05-31", "2026-06-01", "2026-08-09", "2026-08-10", "2026-11-08",
  "2026-11-09", "2026-12-25",
  // 2027
  "2027-01-01", "2027-02-06", "2027-02-07", "2027-02-08", "2027-03-10", "2027-03-26",
  "2027-05-01", "2027-05-17", "2027-05-20", "2027-08-09", "2027-10-28", "2027-12-25",
]);
/** The last day the list above covers. */
export const HOLIDAYS_KNOWN_THROUGH = "2027-12-31";

/** The Singapore calendar day of an instant, "YYYY-MM-DD". */
export function sgDay(ms: number): string {
  return new Date(ms + SGT_MS).toISOString().slice(0, 10);
}

const dayAfter = (day: string) => new Date(Date.parse(`${day}T00:00:00Z`) + DAY).toISOString().slice(0, 10);

export function isSgWorkingDay(day: string): boolean {
  const wd = new Date(`${day}T00:00:00Z`).getUTCDay();
  return wd !== 0 && wd !== 6 && !SG_PUBLIC_HOLIDAYS.has(day);
}

/**
 * Whole Singapore working days between a reminder and the trial's end, counting
 * neither the reminder's day nor the day it ends (the strict reading: a day
 * partly gone, or the day of the charge, is not a day the customer had).
 */
export function workingDaysBetween(reminderMs: number, endMs: number): number {
  let n = 0;
  const last = sgDay(endMs);
  for (let d = dayAfter(sgDay(reminderMs)); d < last; d = dayAfter(d)) if (isSgWorkingDay(d)) n++;
  return n;
}

/** The free week this entitlement is in, or null when it isn't in one. */
function trialEnd(e: Entitlement | null): number | null {
  if (!e || !e.active || e.status !== "trial" || e.trialEndsAt === null) return null;
  return e.trialEndsAt;
}

/**
 * When to remind: trial start + 2 days, moved a day earlier at a time (never
 * before the start) until at least 3 working days are left. A week with too
 * few working days to manage that is reminded at its start. Null when there is
 * no free week running.
 */
export function reminderAt(e: Entitlement | null): number | null {
  const end = trialEnd(e);
  if (end === null) return null;
  const start = end - TRIAL_MS;
  for (let at = start + PREFERRED_AFTER_START_MS; at > start; at -= DAY) {
    if (workingDaysBetween(at, end) >= MIN_WORKING_DAYS) return at;
  }
  return start;
}

/** From the reminder until the free week ends: the toast is due, the banner shows. */
export function reminderDue(e: Entitlement | null, now: number): boolean {
  const at = reminderAt(e);
  const end = trialEnd(e);
  return at !== null && end !== null && now >= at && now < end;
}

/** "S$44.98/year": the price that starts, or null when the plan isn't known. */
export function priceAfterTrial(e: Entitlement | null): string | null {
  if (e?.plan === "yearly") return `${PRICE_YEARLY}/year`;
  if (e?.plan === "monthly") return `${PRICE_MONTHLY}/month`;
  return null;
}

/** The long date the free week ends, in this PC's own locale and time zone. */
export const fmtTrialEnd = (ms: number) =>
  new Date(ms).toLocaleDateString(undefined, { weekday: "long", day: "numeric", month: "long", year: "numeric" });

/**
 * The reminder's words. With no known plan (not expected: Stripe and Play
 * trials carry one) it still names the date and how to cancel.
 */
export function reminderText(e: Entitlement | null, fmt: (ms: number) => string = fmtTrialEnd): string | null {
  const end = trialEnd(e);
  if (end === null) return null;
  const price = priceAfterTrial(e);
  const after = price ? `After that it's ${price} unless you cancel.` : "After that your plan is charged unless you cancel.";
  return `Your free week ends on ${fmt(end)}. ${after} Manage or cancel: Settings → Subscription.`;
}

/** localStorage: the trialEndsAt whose toast this account has already seen here. */
export const SHOWN_KEY = (uid: string) => `lockin.trialReminder.${uid}`;

/** Show the toast now? Due, and not already shown on this PC for this free week. */
export function toastDue(e: Entitlement | null, now: number, shownFor: number | null): boolean {
  return reminderDue(e, now) && shownFor !== trialEnd(e);
}
