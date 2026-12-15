import { useEffect, useMemo, useState } from "react";
import { get, onValue, ref } from "firebase/database";
import { db } from "@lock-in/firebase";
import { getDeviceId } from "../deviceId";
import { bailedOutTodayOnServer } from "../hooks/sync";
import { C14 } from "./copy14";
import { weekSplit } from "./devices";
import { useCompact } from "./Home14";
import { keptLines, weekNumbers } from "../hooks/accountLog";
import { useAccountLog } from "../hooks/useAccountLog";
import { goalDrops, goalLine, type Goal, type GoalNext } from "../hooks/weeklyGoal";
import { completedCount, thisPcWeek } from "./progress";

/** How long the sessions' rows are waited for; what hasn't come by then counts as this PC only, never as honest. */
const ROWS_WAIT_MS = 5_000;

const DAYS = ["M", "T", "W", "T", "F", "S", "S"];
const today = () => new Date().toLocaleDateString("en-CA");
const dayOf = (ms: number) => new Date(ms).toLocaleDateString("en-CA");

/** The account's session history, live; null until read. Only mounted with REDESIGN_14 on. */
export function useSessionHistory(uid: string | undefined): unknown {
  const [history, setHistory] = useState<unknown>(null);
  useEffect(() => {
    if (!uid) return;
    return onValue(
      ref(db, `users/${uid}/sessionHistory`),
      (s) => setHistory(s.val() ?? {}),
      (err) => console.warn("[LOCK-IN] sessionHistory listener error:", err)
    );
  }, [uid]);
  return history;
}

/** Sessions completed on the account, for the nav; null until known. Pass no uid (flag off) and it reads nothing. */
export function useCompletedCount(uid: string | undefined): number | null {
  const history = useSessionHistory(uid);
  return history === null ? null : completedCount(history);
}

/**
 * Progress, 1.4 redesign (behind REDESIGN_14): honest minutes this week (when
 * every connected device was locked: Android's rule, seen from the PC), this
 * PC only, the streak and today's break, the schedules' "kept" lines, and the
 * account's week in bars, every device together (SYNC_SPEC 2).
 */
export function Progress14({
  userId,
  streak,
  goal = null,
  goalNext = null,
  fixture,
}: {
  userId: string;
  streak: number;
  /** The account's weekly goal, shared with the phone. */
  goal?: Goal;
  /** A lower goal waiting for next Monday. */
  goalNext?: GoalNext | null;
  /** Harness only: the account's sessions and schedules, instead of Firebase's. */
  fixture?: { history: unknown; schedules: unknown };
}) {
  const compact = useCompact();
  const history = useSessionHistory(userId);
  const log = useAccountLog(userId, fixture);
  const week = useMemo(() => thisPcWeek(log.entries, log.now), [log]);
  const kept = useMemo(() => keptLines(log.entries, log.now), [log]);
  const ids = useMemo(() => [...new Set(week.map((s) => s.sessionId).filter((x): x is string => !!x))].sort(), [week]);

  // Each shared session's rows, read once per set of sessions.
  const [rows, setRows] = useState<Record<string, unknown>>({});
  useEffect(() => {
    let alive = true;
    const timeout = new Promise<null>((r) => window.setTimeout(() => r(null), ROWS_WAIT_MS));
    void Promise.all(
      ids.map((id) =>
        Promise.race([get(ref(db, `users/${userId}/sessionDevices/${id}`)).then((s) => s.val()), timeout])
          .catch(() => null)
          .then((v) => [id, v] as const)
      )
    ).then((pairs) => alive && setRows(Object.fromEntries(pairs)));
    return () => {
      alive = false;
    };
  }, [userId, ids.join("|")]); // eslint-disable-line react-hooks/exhaustive-deps

  const split = weekSplit(week, rows, getDeviceId());
  const { bars, minutes: total, completed } = weekNumbers(log.entries, log.now);
  const max = Math.max(50, ...bars);
  const todayIndex = (new Date().getDay() + 6) % 7;
  const breakUsed = bailedOutTodayOnServer(null, history, today(), dayOf);

  return (
    <div className={`h-full flex items-start justify-center ${compact ? "gap-8 pt-2" : "gap-16 pt-10"} pb-[70px] font-display`}>
      <div className="max-w-[520px]">
        <h2 className={`${compact ? "text-4xl" : "text-5xl"} text-ink`}>{C14.honest(split.honest)}</h2>
        <p className={`${compact ? "text-xl" : "text-2xl"} text-ink mt-2`}>{C14.honestNote}</p>
        <p className={`${compact ? "text-2xl" : "text-3xl"} text-ink ${compact ? "mt-5" : "mt-8"}`}>{C14.pcOnlyMin(split.pcOnly)}</p>
        <p className={`${compact ? "text-xl" : "text-2xl"} text-ink mt-1`}>{C14.pcOnlyNote}</p>
        <p className={`text-xl text-ink-muted ${compact ? "mt-5" : "mt-8"}`}>
          {[streak >= 1 ? C14.streak(streak) : null, breakUsed ? C14.breakUsed : C14.breakLeft].filter(Boolean).join(" · ")}
        </p>
        {goalLine(completed, goal) && <p className="text-xl text-ink-muted mt-1">{goalLine(completed, goal)}</p>}
        {goalDrops(goal, goalNext) && <p className="text-xl text-ink-muted mt-1">{goalDrops(goal, goalNext)}</p>}
        {kept.map((line) => (
          <p key={line} className="text-xl text-ink-muted mt-1">
            {line}
          </p>
        ))}
      </div>
      <div className={`${compact ? "w-[340px] p-4" : "w-[440px] p-6"} shrink-0 bg-surface border-2 border-ink rounded-2xl`}>
        <p className="text-2xl text-ink mb-3">{C14.thisWeek(total)}</p>
        <div className="flex justify-between items-end" role="img" aria-label={C14.weekBarsLabel(bars)}>
          {bars.map((m, i) => (
            <div key={i} className="flex flex-col items-center gap-2 w-[14%]">
              <div className={`${compact ? "h-[120px]" : "h-[180px]"} flex items-end`}>
                <div
                  className={`w-8 rounded-t-lg ${i === todayIndex ? "bg-ink" : "bg-ink/35"}`}
                  style={{ height: `${Math.max(4, (m / max) * 100)}%`, minHeight: 4 }}
                />
              </div>
              <span className="text-lg text-ink-muted">{DAYS[i]}</span>
            </div>
          ))}
        </div>
      </div>
    </div>
  );
}
