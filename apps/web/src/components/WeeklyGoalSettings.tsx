import { Target } from "lucide-react";
import { GOALS, GOAL_TEXT, goalDrops, type Goal, type GoalNext } from "../hooks/weeklyGoal";

/**
 * None, 3, 5 or 7 sessions a week: the same goal as on the phone. A higher one
 * starts now; a lower one, or None, waits for next Monday and is marked dashed
 * until then. Picking the goal in place again takes the waiting change back.
 */
export function WeeklyGoalSettings({
  goal,
  next = null,
  onChange,
}: {
  goal: Goal;
  next?: GoalNext | null;
  onChange: (g: Goal) => void;
}) {
  const drops = goalDrops(goal, next);
  return (
    <section className="bg-surface border-1 border-ink p-6 rounded-2xl shadow-[shadow:var(--shadow-2)]">
      <div className="flex items-center gap-3 mb-3">
        <Target size={18} className="text-ink" />
        <h2 className="text-sm font-black text-ink label-plain tracking-tight">{GOAL_TEXT.title}</h2>
      </div>
      <p className="text-[11px] font-bold text-ink-muted mb-1 leading-snug">{GOAL_TEXT.body}</p>
      <p className="text-[11px] font-bold text-ink-muted mb-4 leading-snug">{GOAL_TEXT.rule}</p>
      <div className="grid grid-cols-4 gap-2" role="group" aria-label={GOAL_TEXT.title}>
        {([null, ...GOALS] as Goal[]).map((g) => {
          const waiting = next !== null && next.goal === g;
          return (
            <button
              key={String(g)}
              aria-pressed={goal === g}
              onClick={() => (goal !== g || next !== null) && onChange(g)}
              className={`py-3 rounded-lg border-1 border-ink text-sm font-black transition-colors ${
                goal === g ? "bg-accent text-accent-ink" : "bg-surface text-ink hover:bg-ground"
              } ${waiting ? "outline-2 outline-dashed outline-offset-2 outline-ink" : ""}`}
            >
              {g ?? GOAL_TEXT.none}
            </button>
          );
        })}
      </div>
      {drops && <p className="text-[11px] font-bold text-ink mt-3 leading-snug">{drops}</p>}
    </section>
  );
}
