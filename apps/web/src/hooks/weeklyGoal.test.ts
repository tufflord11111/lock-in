import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  GOAL_TEXT,
  dueGoal,
  goalDrops,
  goalLine,
  goalStep,
  nextMonday,
  nextToConfig,
  pickGoal,
  readGoal,
  readKept,
  readNext,
  type Goal,
  type GoalNext,
  type GoalSet,
} from "./weeklyGoal";

/** docs/sync/SYNC_SPEC.md 7: the settings both devices share (the phone's SyncModelTest and GoalChangeTest). */
const src = (p: string) => readFileSync(new URL(p, import.meta.url), "utf8").replace(/\r\n/g, "\n");

const tue = "2026-12-15";
const mon = "2026-12-21";
const g = (goal: Goal, next: GoalNext | null = null): GoalSet => ({ goal, next });
const n = (goal: Goal, from = mon): GoalNext => ({ goal, from });
const kept = (here: GoalSet, agreed: GoalSet = here) => ({ here, agreed });
const there = (weeklyGoal: unknown, weeklyGoalNext: unknown = null) => ({ weeklyGoal, weeklyGoalNext });

describe("the shared weekly goal", () => {
  it("first time on an account, the account's goal wins and nothing is written", () => {
    expect(goalStep(null, there(5), tue)).toEqual({ goal: g(5), write: {} });
    expect(goalStep(null, there(null), tue)).toEqual({ goal: g(null), write: {} });
    expect(goalStep(null, there(5, { goal: 3, from: mon }), tue)).toEqual({ goal: g(5, n(3)), write: {} });
  });

  it("after that the side that changed wins, and agreeing writes nothing", () => {
    expect(goalStep(kept(g(7), g(3)), there(3), tue)).toEqual({ goal: g(7), write: { weeklyGoal: 7 } });
    expect(goalStep(kept(g(3)), there(5), tue)).toEqual({ goal: g(5), write: {} });
    expect(goalStep(kept(g(3)), there(null), tue)).toEqual({ goal: g(null), write: {} });
    expect(goalStep(kept(g(7), g(3)), there(7), tue)).toEqual({ goal: g(7), write: {} });
  });

  it("raising counts now, lowering and None wait for next Monday", () => {
    expect(pickGoal(g(5), 7, tue)).toEqual(g(7));
    expect(pickGoal(g(null), 3, tue)).toEqual(g(3));
    expect(pickGoal(g(5), 3, tue)).toEqual(g(5, n(3)));
    expect(pickGoal(g(5), null, tue)).toEqual(g(5, n(null)));
    expect(pickGoal(g(5), 3, mon)).toEqual(g(5, n(3, "2026-12-28")));
  });

  it("picking the goal now takes a change back, and a raise replaces it", () => {
    expect(pickGoal(g(5, n(3)), 5, tue)).toEqual(g(5));
    expect(pickGoal(g(5, n(3)), 7, tue)).toEqual(g(7));
    expect(pickGoal(g(5, n(3)), null, tue)).toEqual(g(5, n(null)));
  });

  it("next Monday is a local date, a week on from a Monday, across months and years", () => {
    expect([nextMonday("2026-12-20"), nextMonday(tue), nextMonday(mon), nextMonday("2026-12-30")]).toEqual([
      mon,
      mon,
      "2026-12-28",
      "2027-01-04",
    ]);
  });

  it("the change counts from its Monday", () => {
    expect(dueGoal(g(5, n(3)), "2026-12-20")).toEqual(g(5, n(3)));
    expect(dueGoal(g(5, n(3)), mon)).toEqual(g(3));
    expect(dueGoal(g(5, n(null)), "2026-12-24")).toEqual(g(null));
  });

  it("reads and writes config/weeklyGoalNext as the phone does", () => {
    expect(readNext({ goal: 3, from: mon })).toEqual(n(3));
    expect(readNext({ goal: 0, from: mon })).toEqual(n(null));
    for (const bad of [null, "", { goal: 4, from: mon }, { goal: 3, from: "monday" }, { goal: 3 }, { goal: 3, from: "2026-02-30" }])
      expect(readNext(bad)).toBeNull();
    expect(nextToConfig(n(null))).toEqual({ goal: 0, from: mon });
    expect(nextToConfig(null)).toBeNull();
  });

  it("sync: a drop here sends what waits and leaves the goal", () => {
    expect(goalStep(kept(g(5, n(3)), g(5)), there(5), tue)).toEqual({
      goal: g(5, n(3)),
      write: { weeklyGoalNext: { goal: 3, from: mon } },
    });
  });

  it("sync: a drop there is taken, and its Monday applies it once", () => {
    const drop = { goal: 3, from: mon };
    expect(goalStep(kept(g(5)), there(5, drop), tue)).toEqual({ goal: g(5, n(3)), write: {} });
    expect(goalStep(kept(g(5, n(3))), there(5, drop), mon)).toEqual({
      goal: g(3),
      write: { weeklyGoal: 3, weeklyGoalNext: null },
    });
    expect(goalStep(kept(g(5, n(3))), there(3), mon)).toEqual({ goal: g(3), write: {} });
    expect(goalStep(kept(g(5, n(null))), there(5, { goal: 0, from: mon }), mon)).toEqual({
      goal: g(null),
      write: { weeklyGoal: null, weeklyGoalNext: null },
    });
  });

  it("sync: a goal set by an app that knows nothing of the change replaces it", () => {
    expect(goalStep(kept(g(5, n(3))), there(7, { goal: 3, from: mon }), tue)).toEqual({
      goal: g(7),
      write: { weeklyGoalNext: null },
    });
  });

  it("keeps what was agreed with the change, and reads what an earlier build kept", () => {
    expect(readKept(JSON.parse(JSON.stringify(kept(g(5, n(3))))))).toEqual(kept(g(5, n(3))));
    expect(readKept({ here: 5, agreed: 3 })).toEqual(kept(g(5), g(3)));
    expect(readKept(null)).toBeNull();
  });

  it("is 3, 5, 7 or none, and reads like the phone's lines", () => {
    expect([readGoal(5), readGoal(4), readGoal("5"), readGoal(undefined)]).toEqual([5, null, null, null]);
    expect(goalLine(3, 5)).toBe("This week: 3 of 5 sessions");
    expect(goalLine(5, 5)).toBe("This week: 5 of 5 sessions");
    expect(goalLine(6, 5)).toBe("6 sessions this week · goal met ✓");
    expect(goalLine(6, null)).toBeNull();
    expect(goalDrops(5, n(3))).toBe("Goal 5 · drops to 3 from Mon");
    expect(goalDrops(5, n(null))).toBe("Goal 5 · no goal from Mon");
    expect(goalDrops(5, null)).toBeNull();
    expect(GOAL_TEXT.body).toContain("schedules don't count");
    expect(GOAL_TEXT.rule).toBe("A higher goal starts now. A lower one, or None, starts next Monday.");
  });

  it("writes the goal and its waiting change in one update of config, and the parrot to config/companion with its version", () => {
    expect(src("./useWeeklyGoal.ts")).toContain("update(ref(db, `users/${id}/config`), write)");
    expect(src("./useWeeklyGoal.ts")).toContain("{ weeklyGoal: set.goal, weeklyGoalNext: nextToConfig(set.next) }");
    expect(src("./useCompanion.ts")).toContain("config/companion`), { ...patch, v: 1 }");
  });
});
