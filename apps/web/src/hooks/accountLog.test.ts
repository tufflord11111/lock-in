import { describe, expect, it } from "vitest";
import {
  dayMinutes,
  keptLines,
  localEntry,
  mergeLog,
  readLog,
  stampKinds,
  streakOf,
  weekNumbers,
  type LocalRecord,
} from "./accountLog";
import { codeOfRow, readSchedules } from "./schedules";
import { historyEntry } from "./sync";

/** docs/sync/SYNC_SPEC.md, "Test cases both apps should pass", and the rest of sections 1 to 3 (the phone's AccountLogTest). */

/** December 2026: the 14th is a Monday. This PC's clock. */
const at = (day: number, h: number, min = 0) => new Date(2026, 11, day, h, min).getTime();

const rec = (end: number, minutes: number, extra: Record<string, unknown> = {}) => ({
  objective: "",
  minutes,
  timestamp: end,
  status: "completed",
  device: "windows",
  ...extra,
});
const lock = (end: number, extra: Record<string, unknown> = {}) =>
  rec(end, 510, { device: "android", kind: "scheduled", schedule: "night", ...extra });
const here = (ended_at: number, minutes: number, extra: Partial<LocalRecord> = {}): LocalRecord => ({
  ended_at,
  minutes,
  status: "completed",
  ...extra,
});
/** The whole calculation, with no schedules known. */
const all = (node: Record<string, unknown>, local: LocalRecord[] = []) =>
  mergeLog(local.map((r) => localEntry(r, 0)), stampKinds(readLog(node), {}, null).entries);
const week = (log: ReturnType<typeof all>, now: number) => {
  const w = weekNumbers(log, now);
  return [w.minutes, w.sessions, w.completed];
};

describe("the spec's shared cases", () => {
  it("phone 25 + laptop 50 completed: 75 min, 2 sessions", () => {
    const log = all({ a: rec(at(14, 9), 25, { device: "android" }), b: rec(at(15, 10), 50) });
    expect(week(log, at(16, 8))).toEqual([75, 2, 2]);
  });

  it("a night lock and the phone's 25: 25 min, 1 session, and its own line", () => {
    const log = all({ n: lock(at(14, 7)), a: rec(at(14, 9), 25, { device: "android" }) });
    expect(week(log, at(14, 10))).toEqual([25, 1, 1]);
    expect(keptLines(log, at(14, 10))).toEqual(["Night lock kept: 1 of 1 night"]);
  });

  it("only night locks: 0 min, no streak, goal 0", () => {
    const log = all(Object.fromEntries([14, 15, 16, 17].map((d) => [`n${d}`, lock(at(d, 7))])));
    expect(week(log, at(17, 8))).toEqual([0, 0, 0]);
    expect(streakOf(log, at(17, 8))).toEqual({ current: 0, best: 0 });
    expect(dayMinutes(log, at(17, 8), 30).every((d) => d.minutes === 0)).toBe(true);
  });

  it("7 night locks, one ended with a break: 6 of 7 nights", () => {
    const nights = [14, 15, 16, 17, 18, 19, 20].map((d) => [
      `n${d}`,
      lock(at(d, 7), d === 16 ? { status: "bailed-out", bailedOut: true, minutes: 0 } : {}),
    ]);
    expect(keptLines(all(Object.fromEntries(nights)), at(20, 8))).toEqual(["Night lock kept: 6 of 7 nights"]);
  });

  it("the phone followed the laptop's 50: 50 min once, 1 session", () => {
    const log = all({ a: rec(at(14, 10), 48, { device: "android", status: "aborted", sessionId: "s" }), b: rec(at(14, 10), 50, { sessionId: "s" }) });
    expect(week(log, at(14, 11))).toEqual([50, 1, 1]);
  });

  it("laptop break and phone aborted at 12: 12 min, no streak day", () => {
    const log = all({
      a: rec(at(14, 9), 0, { status: "bailed-out", bailedOut: true }),
      b: rec(at(14, 10), 12, { device: "android", status: "aborted" }),
    });
    expect(week(log, at(14, 11))).toEqual([12, 1, 0]);
    expect(streakOf(log, at(14, 11)).current).toBe(0);
  });

  it("Sat on the phone, Sun on the laptop, none yet Monday: 2-day streak", () => {
    const log = all({ a: rec(at(12, 20), 25, { device: "android" }), b: rec(at(13, 20), 50), c: rec(at(10, 20), 50) });
    expect(streakOf(log, at(14, 9)).current).toBe(2);
    expect(streakOf(log, at(15, 9)).current).toBe(0);
    expect(streakOf(log, at(15, 9)).best).toBe(2);
  });
});

describe("this PC's own sessions before their records are up", () => {
  it("count at once, and once", () => {
    const mine = here(at(14, 9), 25);
    expect(week(all({}, [mine]), at(14, 10))).toEqual([25, 1, 1]);
    expect(week(all({ [`session-${at(14, 9)}`]: rec(at(14, 9), 25) }, [mine]), at(14, 10))).toEqual([25, 1, 1]);
    // The flush may hand the same one over twice.
    expect(week(all({}, [mine, mine]), at(14, 10))).toEqual([25, 1, 1]);
  });

  it("a followed one counts until the starter's record arrives", () => {
    const followed = here(at(14, 10), 50, { follower: true, session_id: "p1" });
    expect(week(all({}, [followed]), at(14, 11))).toEqual([50, 1, 1]);
    const starter = rec(at(14, 10) + 3000, 49, { device: "android", sessionId: "p1" });
    expect(week(all({ a: starter }, [followed]), at(14, 11))).toEqual([49, 1, 1]);
    // No id on one side: the record that ended with it. An hour apart is another session.
    const noId = { ...followed, session_id: null };
    expect(week(all({ a: rec(at(14, 10) + 90_000, 50, { device: "android" }) }, [noId]), at(14, 11))).toEqual([50, 1, 1]);
    expect(week(all({ a: rec(at(14, 11), 50, { device: "android" }) }, [noId]), at(14, 12))).toEqual([100, 2, 2]);
  });

  it("a followed night lock adds nothing here either", () => {
    const log = all({}, [here(at(14, 7), 510, { follower: true, scheduled: true, session_id: "n" })]);
    expect(week(log, at(14, 8))).toEqual([0, 0, 0]);
    expect(streakOf(log, at(14, 8)).current).toBe(0);
  });
});

describe("the week", () => {
  it("runs from Monday 00:00 to now; an overnight session counts whole on the day it ends", () => {
    const log = all({ a: rec(at(14, 0, 30), 84), b: rec(at(13, 23, 59), 40), c: rec(at(16, 9), 10), later: rec(at(17, 9), 99) });
    const w = weekNumbers(log, at(16, 12));
    expect(w.bars).toEqual([84, 0, 10, 0, 0, 0, 0]);
    expect([w.minutes, w.activeDays]).toEqual([94, 2]);
    expect(weekNumbers(log, at(13, 23, 59)).minutes).toBe(40);
  });

  it("odd records are left out; old ones without a device or an id still count", () => {
    const node = { a: null, b: "x", c: { minutes: 5 }, d: { minutes: 25, timestamp: at(14, 9), status: "completed" } };
    expect(readLog(node).map((e) => e.id)).toEqual(["d"]);
    expect(readLog(null)).toEqual([]);
    expect(readLog({ x: rec(at(14, 9), 99_999) })[0].minutes).toBe(1440);
  });

  it("kept lines: one for each schedule that ran, in order, and only this week's", () => {
    const log = all({
      a: lock(at(15, 9), { schedule: "own" }),
      b: lock(at(15, 16), { schedule: "focus", status: "bailed-out" }),
      c: lock(at(16, 16), { schedule: "focus", status: "bailed-out" }),
      d: lock(at(14, 7)),
      e: lock(at(13, 7)),
    });
    expect(keptLines(log, at(16, 20))).toEqual([
      "Night lock kept: 1 of 1 night",
      "Focus time kept: 0 of 2 days",
      "Your schedule kept: 1 of 1 time",
    ]);
  });
});

describe("records from before the kind was kept", () => {
  const every = "1234567";
  const schedules = readSchedules({
    "abcd1234-first-run-night": { days: every, startMin: 1350, endMin: 420, enabled: true, deviceId: "android-x", updatedAt: 1 },
    "abcd1234-first-run-me": { days: every, startMin: 1140, endMin: 1200, enabled: true, deviceId: "android-x", updatedAt: 1 },
    "abcd1234-9f": { days: "6", startMin: 600, endMin: 660, enabled: true, deviceId: "android-x", updatedAt: 1 },
    bad: { days: "", startMin: 5, endMin: 9 },
  });
  const kindOf = (end: number, minutes: number, device = "android") => {
    const [e] = stampKinds(readLog({ x: rec(end, minutes, { device }) }), {}, schedules).entries;
    return e.kind === "scheduled" ? e.schedule : e.kind;
  };

  it("are told by the schedules", () => {
    expect(schedules).toHaveLength(3);
    expect(kindOf(at(14, 7), 509)).toBe("night");
    expect(kindOf(at(13, 20), 59)).toBe("me");
    expect(kindOf(at(14, 7), 120), "late, to its end").toBe("night");
    expect(kindOf(at(14, 7, 40), 509), "a sleeping phone's late end").toBe("night");
    expect(kindOf(at(14, 1), 150), "stopped early").toBe("night");
    expect(kindOf(at(12, 11), 60), "Saturday's own one").toBe("own");
    expect(kindOf(at(11, 11), 60), "not on a Friday").toBe("manual");
    expect(kindOf(at(13, 19, 58), 2), "two minutes of one's own").toBe("manual");
    expect(kindOf(at(13, 22), 60)).toBe("manual");
    expect(kindOf(at(14, 7), 509, "windows"), "a laptop has no schedules").toBe("manual");
  });

  it("the answer is kept when a schedule changes later, and nothing is settled without schedules", () => {
    const log = readLog({ a: rec(at(14, 7), 509, { device: "android" }), b: rec(at(13, 22), 60, { device: "android" }) });
    const first = stampKinds(log, {}, schedules);
    expect(first.kept).toEqual({ a: "night", b: "manual" });
    expect(stampKinds(log, first.kept, []).entries).toEqual(first.entries);
    expect(stampKinds(log, {}, null).kept).toEqual({});
    expect(stampKinds(log, {}, []).kept).toEqual({});
  });

  it("a row's id says which schedule it is", () => {
    expect(codeOfRow("abcd1234-first-run-morning")).toBe("morning");
    expect(codeOfRow("abcd1234-first-run-else")).toBe("own");
    expect(codeOfRow("abcd1234-0f3c")).toBe("own");
  });
});

describe("the record this PC writes", () => {
  it("says who started it, that the user did, and cuts a long objective", () => {
    const e = historyEntry(
      { ended_at: at(14, 9), minutes: 25, status: "completed", objective: "x".repeat(600), session_id: "s" },
      0,
      "pc-1"
    );
    expect(e).toMatchObject({ deviceId: "pc-1", kind: "manual", sessionId: "s", device: "windows" });
    expect((e.objective as string).length).toBe(500);
    expect("schedule" in e).toBe(false);
  });
});
