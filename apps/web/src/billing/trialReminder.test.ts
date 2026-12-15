import { describe, expect, it } from "vitest";
import { parseEntitlement } from "./entitlement";
import {
  HOLIDAYS_KNOWN_THROUGH, MAX_WORKING_DAYS, MIN_WORKING_DAYS, PREFERRED_AFTER_START_MS, TRIAL_MS,
  isSgWorkingDay, reminderAt, reminderDue, reminderText, sgDay, toastDue, workingDaysBetween,
} from "./trialReminder";

const DAY = 86_400_000;
const HOUR = 3_600_000;
/** An instant given in Singapore time (UTC+8). */
const sgt = (iso: string) => Date.parse(`${iso}+08:00`);
const trial = (endsAt: number, plan: "yearly" | "monthly" | null = "yearly") =>
  parseEntitlement({ active: true, plan, source: "stripe", status: "trial", trialUsed: true, trialEndsAt: endsAt });
const fmt = (ms: number) => sgDay(ms);

describe("the free week's reminder: when (SG opt-out rules, reg 5)", () => {
  it("usually comes at trial start + 2 days", () => {
    // Ends Friday 22 Jan 2027: Mon-Thu are left after Sunday's reminder.
    const end = sgt("2027-01-22T10:00:00");
    expect(reminderAt(trial(end))).toBe(end - TRIAL_MS + PREFERRED_AFTER_START_MS);
    expect(workingDaysBetween(reminderAt(trial(end))!, end)).toBe(4);
  });

  it("a week ending on a Monday is reminded a day sooner (only Thu and Fri would be left)", () => {
    const end = sgt("2027-01-18T10:00:00"); // Monday
    expect(workingDaysBetween(end - TRIAL_MS + PREFERRED_AFTER_START_MS, end)).toBe(2);
    const at = reminderAt(trial(end))!;
    expect(sgDay(at)).toBe("2027-01-12"); // Tuesday, start + 1 day
    expect(at).toBe(end - TRIAL_MS + DAY);
    expect(workingDaysBetween(at, end)).toBe(MIN_WORKING_DAYS);
  });

  it("Chinese New Year 2027 in the window (Sat, Sun, and Monday in lieu): reminded at the start", () => {
    const end = sgt("2027-02-11T10:00:00"); // Thursday
    expect(isSgWorkingDay("2027-02-08")).toBe(false);
    const at = reminderAt(trial(end))!;
    expect(at).toBe(end - TRIAL_MS);
    expect(workingDaysBetween(at, end)).toBe(3); // Fri 5, Tue 9, Wed 10
  });

  it("a weekday holiday in the window (Deepavali, Thu 28 Oct 2027) moves it to the start", () => {
    const end = sgt("2027-11-01T09:00:00"); // Monday
    expect(isSgWorkingDay("2027-10-28")).toBe(false);
    const at = reminderAt(trial(end))!;
    expect(sgDay(at)).toBe("2027-10-25");
    expect(workingDaysBetween(at, end)).toBe(3); // Tue 26, Wed 27, Fri 29
  });

  it("counts Singapore's day, not the PC's: 11 pm UTC Sunday is Monday in Singapore", () => {
    expect(sgDay(Date.parse("2027-01-17T23:00:00Z"))).toBe("2027-01-18");
  });

  it("every trial ending in 2027, hour by hour: inside the week, 3 to 14 working days ahead when the week allows", () => {
    for (let end = sgt("2027-01-08T00:00:00"); end < sgt("2028-01-01T00:00:00"); end += HOUR) {
      const at = reminderAt(trial(end))!;
      const start = end - TRIAL_MS;
      expect(at).toBeGreaterThanOrEqual(start);
      expect(at).toBeLessThanOrEqual(start + PREFERRED_AFTER_START_MS);
      const left = workingDaysBetween(at, end);
      expect(left).toBeLessThanOrEqual(MAX_WORKING_DAYS);
      // Only a week with too few working days in it falls short, and then it is reminded at its very start.
      if (left < MIN_WORKING_DAYS) expect(at, new Date(end).toISOString()).toBe(start);
    }
  });

  it("no reminder without a running free week", () => {
    expect(reminderAt(null)).toBeNull();
    expect(reminderAt(parseEntitlement({ active: true, plan: "yearly", source: "stripe", status: "active" }))).toBeNull();
    expect(reminderAt(parseEntitlement({ active: true, plan: "yearly", source: "stripe", status: "trial" }))).toBeNull();
    expect(reminderAt(parseEntitlement({ active: false, plan: "yearly", source: "stripe", status: "trial", trialEndsAt: 1 }))).toBeNull();
  });

  it("is due from the reminder to the end, and on the next open if it was missed", () => {
    const end = sgt("2027-01-22T10:00:00");
    const e = trial(end);
    const at = reminderAt(e)!;
    expect(reminderDue(e, at - 1)).toBe(false);
    expect(reminderDue(e, at)).toBe(true);
    // The PC was off on the day: opening it two days later still shows it.
    expect(toastDue(e, at + 2 * DAY, null)).toBe(true);
    expect(reminderDue(e, end)).toBe(false);
  });

  it("toasts once per free week on this PC", () => {
    const end = sgt("2027-01-22T10:00:00");
    const at = reminderAt(trial(end))!;
    expect(toastDue(trial(end), at, end)).toBe(false);
    expect(toastDue(trial(end), at, end - 30 * DAY)).toBe(true); // an earlier free week's
  });

  it(`the holiday list still covers the next two months (through ${HOLIDAYS_KNOWN_THROUGH}): add MOM's next year`, () => {
    expect(sgDay(Date.now() + 60 * DAY) <= HOLIDAYS_KNOWN_THROUGH).toBe(true);
  });
});

describe("the free week's reminder: what it says", () => {
  const end = sgt("2027-01-22T10:00:00");
  it("the date it ends, the price that starts, and how to cancel or keep it", () => {
    expect(reminderText(trial(end, "yearly"), fmt)).toBe(
      "Your free week ends on 2027-01-22. After that it's S$44.98/year unless you cancel. Manage or cancel: Settings → Subscription."
    );
    expect(reminderText(trial(end, "monthly"), fmt)).toBe(
      "Your free week ends on 2027-01-22. After that it's S$7.98/month unless you cancel. Manage or cancel: Settings → Subscription."
    );
  });

  it("still names the date and the way out with no known plan", () => {
    expect(reminderText(trial(end, null), fmt)).toBe(
      "Your free week ends on 2027-01-22. After that your plan is charged unless you cancel. Manage or cancel: Settings → Subscription."
    );
    expect(reminderText(null, fmt)).toBeNull();
  });
});
