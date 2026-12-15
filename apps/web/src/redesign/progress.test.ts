import { describe, expect, it } from "vitest";
import { readLog } from "../hooks/accountLog";
import { completedCount, navTabs, thisPcWeek } from "./progress";

// Thursday 2026-12-10, 15:00 local.
const NOW = new Date(2026, 11, 10, 15, 0);
const at = (y: number, m: number, d: number, h = 10) => new Date(y, m, d, h).getTime();

describe("progress", () => {
  it("this PC's split: this week's sessions this app recorded, a schedule's left out", () => {
    const history = {
      a: { device: "windows", timestamp: at(2026, 11, 7), minutes: 25, status: "completed", sessionId: "s1" },
      b: { device: "windows", timestamp: at(2026, 11, 10), minutes: 25, status: "completed" },
      c: { device: "android", timestamp: at(2026, 11, 10), minutes: 25, status: "completed" },
      d: { device: "windows", timestamp: at(2026, 11, 6), minutes: 25, status: "completed" }, // last week
      e: { device: "windows", timestamp: at(2026, 11, 9), minutes: 0, status: "bailed-out", bailedOut: true },
      g: { device: "windows", timestamp: at(2026, 11, 9), minutes: 510, status: "completed", kind: "scheduled" },
      f: "junk",
    };
    expect(thisPcWeek(readLog(history), NOW.getTime())).toEqual([
      { minutes: 25, sessionId: "s1" },
      { minutes: 25, sessionId: null },
    ]);
  });

  it("the nav opens as sessions are completed; blocks (settings) is always there", () => {
    expect(navTabs(null)).toEqual(["home", "settings"]);
    expect(navTabs(0)).toEqual(["home", "settings"]);
    expect(navTabs(1)).toEqual(["home", "analytics", "settings"]);
    expect(navTabs(3)).toEqual(["home", "analytics", "progress", "pack", "settings"]);
    expect(completedCount({ a: { status: "completed" }, b: { status: "bailed-out" }, c: { status: "completed" } })).toBe(2);
  });
});
