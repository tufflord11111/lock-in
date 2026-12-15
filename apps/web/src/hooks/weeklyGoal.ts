/**
 * The weekly goal, shared with the phone: config/weeklyGoal and
 * config/weeklyGoalNext (docs/sync/SYNC_SPEC.md 7). 3, 5 or 7 completed
 * sessions a week that the user started, on any device; null is no goal.
 *
 * It changes at once only upwards: raising it can only ask more of this week.
 * Lowering it, or None, waits for next Monday, so a week can't be made "met" by
 * dropping the bar in it. Until then the goal stays and the lower one waits in
 * weeklyGoalNext. The phone's GoalChange and SharedSettings.step, line for line.
 * Pure; useWeeklyGoal.ts talks to Firebase.
 */
export const GOALS = [3, 5, 7] as const;
export type Goal = (typeof GOALS)[number] | null;

export const readGoal = (v: unknown): Goal => ((GOALS as readonly unknown[]).includes(v) ? (v as Goal) : null);

/** A lower goal waiting (null: None) and the Monday it starts, as a local date "2026-12-21". */
export interface GoalNext {
  goal: Goal;
  from: string;
}

/** The goal and what waits for it: one setting. */
export interface GoalSet {
  goal: Goal;
  next: GoalNext | null;
}

const NONE: GoalSet = { goal: null, next: null };

const isDay = (s: unknown): s is string => {
  if (typeof s !== "string" || !/^\d{4}-\d{2}-\d{2}$/.test(s)) return false;
  const [y, m, d] = s.split("-").map(Number);
  const t = new Date(y, m - 1, d);
  return t.getFullYear() === y && t.getMonth() === m - 1 && t.getDate() === d;
};

/** config/weeklyGoalNext: {goal: 3 | 5 | 7 | 0 for None, from: "2026-12-21"}. Anything else is nothing waiting. */
export function readNext(v: unknown): GoalNext | null {
  if (!v || typeof v !== "object") return null;
  const { goal, from } = v as { goal?: unknown; from?: unknown };
  if (!isDay(from) || (goal !== 0 && readGoal(goal) === null)) return null;
  return { goal: goal === 0 ? null : readGoal(goal), from };
}

export const nextToConfig = (n: GoalNext | null): { goal: number; from: string } | null =>
  n && { goal: n.goal ?? 0, from: n.from };

/** Today on this device, "2026-12-15". */
export const localDay = (ms: number = Date.now()): string => new Date(ms).toLocaleDateString("en-CA");

/** The Monday after `day`; on a Monday, the one a week on. */
export function nextMonday(day: string): string {
  const [y, m, d] = day.split("-").map(Number);
  const t = new Date(y, m - 1, d);
  t.setDate(t.getDate() + ((8 - t.getDay()) % 7 || 7));
  return localDay(t.getTime());
}

/** What counts on `today`: the change waiting, once its Monday has come. */
export const dueGoal = (g: GoalSet, today: string): GoalSet =>
  g.next && today >= g.next.from ? { goal: g.next.goal, next: null } : g;

/** Picking `pick` (null: None) on `today` with `now` in place. Picking the goal now takes back a change waiting. */
export function pickGoal(now: GoalSet, pick: Goal, today: string): GoalSet {
  if (pick === now.goal || (pick ?? 0) > (now.goal ?? 0)) return { goal: pick, next: null };
  return { goal: now.goal, next: { goal: pick, from: nextMonday(today) } };
}

const sameNext = (a: GoalNext | null, b: GoalNext | null) => a?.goal === b?.goal && a?.from === b?.from;
const same = (a: GoalSet, b: GoalSet) => a.goal === b.goal && sameNext(a.next, b.next);

/** What this PC keeps for an account: its own value, and the last one it and the account agreed on. */
export interface GoalKept {
  here: GoalSet;
  agreed: GoalSet;
}

/** The kept value; 1.4 builds before the waiting goal kept bare goals ({here: 5, agreed: 5}). */
export function readKept(v: unknown): GoalKept | null {
  if (!v || typeof v !== "object") return null;
  const k = v as { here?: unknown; agreed?: unknown };
  const set = (x: unknown): GoalSet =>
    x && typeof x === "object"
      ? { goal: readGoal((x as GoalSet).goal), next: readNext(nextToConfig((x as GoalSet).next ?? null)) }
      : { goal: readGoal(x), next: null };
  return { here: set(k.here), agreed: set(k.agreed) };
}

/** The account's two fields, as the database holds them. */
export interface GoalThere {
  weeklyGoal: unknown;
  weeklyGoalNext: unknown;
}

/** What to send: only the fields that differ from the account's. */
export type GoalWrite = Partial<{ weeklyGoal: Goal; weeklyGoalNext: { goal: number; from: string } | null }>;

/**
 * The account says `there`. Each side is taken as it counts on `today`. Changed
 * here since they last agreed: this PC's wins. Otherwise the account's. First
 * time on this account (`kept` null) the account's value wins, and where it has
 * none this PC's (which is none) stands. A goal changed by an app that leaves
 * weeklyGoalNext alone (desktop 1.3.x) replaces the change waiting. On the
 * Monday the change is due, the first device to notice writes it; doing it
 * twice writes nothing more.
 */
export function goalStep(kept: GoalKept | null, there: GoalThere, today: string): { goal: GoalSet; write: GoalWrite } {
  const goal = readGoal(there.weeklyGoal);
  const nextThere = readNext(there.weeklyGoalNext);
  const theirs = dueGoal({ goal, next: nextThere }, today);
  const mine = dueGoal(kept?.here ?? NONE, today);
  const was = kept && dueGoal(kept.agreed, today);
  const agreed =
    was === null
      ? goal !== null || nextThere !== null
        ? theirs
        : mine
      : !same(mine, was)
        ? mine
        : theirs.goal !== was.goal && sameNext(theirs.next, was.next)
          ? { goal: theirs.goal, next: null }
          : theirs;
  const write: GoalWrite = {};
  if (agreed.goal !== goal) write.weeklyGoal = agreed.goal;
  if (!sameNext(agreed.next, nextThere)) write.weeklyGoalNext = nextToConfig(agreed.next);
  return { goal: agreed, write };
}

/** "This week: 3 of 5 sessions"; past it "6 sessions this week · goal met ✓", never "6 of 5". null with no goal. */
export function goalLine(done: number, goal: Goal): string | null {
  if (goal === null) return null;
  return done > goal ? `${done} sessions this week · goal met ✓` : `This week: ${done} of ${goal} sessions`;
}

/** "Goal 5 · drops to 3 from Mon" while a lower goal waits; null when nothing waits. The phone's goalDrops. */
export function goalDrops(goal: Goal, next: GoalNext | null): string | null {
  if (goal === null || next === null) return null;
  return next.goal === null ? `Goal ${goal} · no goal from Mon` : `Goal ${goal} · drops to ${next.goal} from Mon`;
}

export const GOAL_TEXT = {
  title: "Weekly goal",
  body: "Sessions you finish in a week, on your phone or here. Your phone's schedules don't count. Your phone shows the same goal.",
  rule: "A higher goal starts now. A lower one, or None, starts next Monday.",
  none: "None",
  failed: "Couldn't save your weekly goal. The old one still applies.",
} as const;
