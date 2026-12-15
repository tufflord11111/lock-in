import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { SCHEDULES_TEXT, daysText, occurrence, readSchedules, timesText } from "./schedules";

const row = (over: Record<string, unknown> = {}) => ({
  days: "1234567", startMin: 1350, endMin: 420, enabled: true, deviceId: "android-1", updatedAt: 1, ...over,
});

describe("the phone's schedules on the plan page (SYNC_SPEC 4)", () => {
  it("reads the rows by start time and leaves unreadable ones out", () => {
    const list = readSchedules({ n: row(), f: row({ startMin: 540, endMin: 660, days: "15" }), x: row({ startMin: 1440 }), y: null, z: row({ days: "89" }) });
    expect(list.map((s) => s.id)).toEqual(["f", "n"]);
    expect(list[0].days).toEqual([1, 5]);
    expect(readSchedules(null)).toEqual([]);
  });

  it("says the days and the times, past midnight too", () => {
    const [night] = readSchedules({ n: row() });
    expect(timesText(night, "en-US").replace(/\s/g, " ")).toBe("10:30 PM – 7:00 AM the next day");
    expect([daysText([1, 2, 3, 4, 5, 6, 7]), daysText([1, 2, 3, 4, 5]), daysText([6, 7])]).toEqual(["Every day", "Mon–Fri", "Sat, Sun"]);
    const o = occurrence(night, new Date(2026, 11, 13, 15));
    expect([o.start, o.end]).toEqual([new Date(2026, 11, 13, 22, 30).getTime(), new Date(2026, 11, 14, 7).getTime()]);
  });

  it("is read-only here, and promises other devices only when they're online", () => {
    const card = readFileSync(new URL("../components/PhoneSchedules.tsx", import.meta.url), "utf8");
    expect(card).not.toMatch(/\b(set|update|remove|push|runTransaction)\(/);
    expect(SCHEDULES_TEXT.body).toContain("when they're online");
    expect(SCHEDULES_TEXT.edit).toBe("Edit on your phone");
  });
});
