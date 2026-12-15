import { useCallback, useEffect, useRef, useState } from "react";
import { onValue, ref, update } from "firebase/database";
import { db } from "@lock-in/firebase";
import { reportWriteFailure } from "../writeFailures";
import { isClosing } from "./accountClosing";
import { goalKey, readJson, writeJson } from "./localSessions";
import {
  GOAL_TEXT,
  dueGoal,
  goalStep,
  localDay,
  nextToConfig,
  pickGoal,
  readKept,
  type Goal,
  type GoalNext,
  type GoalSet,
  type GoalThere,
  type GoalWrite,
} from "./weeklyGoal";

const NONE: GoalSet = { goal: null, next: null };
const kept = (uid: string) => readKept(readJson<unknown>(goalKey(uid), null));

/**
 * The account's weekly goal, a lower one waiting for Monday, and how to change
 * it. A change made offline is sent at the next start if it has to be.
 */
export function useWeeklyGoal(uid: string | undefined): {
  goal: Goal;
  next: GoalNext | null;
  setGoal: (g: Goal) => void;
} {
  const [shown, show] = useState<GoalSet>(NONE);
  /** Writes on their way: the listener's echo of one is not the account's answer. */
  const pending = useRef({ n: 0 });
  /** Today, looked at again every minute, so a goal waiting for Monday starts while the app is open. */
  const [day, setDay] = useState(localDay);
  useEffect(() => {
    const t = setInterval(() => setDay(localDay()), 60_000);
    return () => clearInterval(t);
  }, []);

  const send = useCallback((id: string, set: GoalSet, write: GoalWrite) => {
    if (isClosing(id)) return;
    const before = kept(id);
    writeJson(goalKey(id), { here: set, agreed: before?.agreed ?? NONE });
    show(set);
    // This account's count: a sign-in meanwhile starts its own.
    const mine = pending.current;
    mine.n++;
    // Both fields in one update: the goal and the change waiting for it are one setting.
    update(ref(db, `users/${id}/config`), write).then(
      () => {
        if (--mine.n === 0 && !isClosing(id)) writeJson(goalKey(id), { here: set, agreed: set });
      },
      (err) => {
        if (--mine.n > 0 || isClosing(id)) return;
        const agreed = before?.agreed ?? NONE;
        writeJson(goalKey(id), { here: agreed, agreed });
        if (mine === pending.current) show(dueGoal(agreed, localDay()));
        reportWriteFailure(GOAL_TEXT.failed, err);
      }
    );
  }, []);

  useEffect(() => {
    pending.current = { n: 0 };
    if (!uid) return show(NONE);
    show(dueGoal(kept(uid)?.here ?? NONE, day));
    return onValue(
      ref(db, `users/${uid}/config`),
      (s) => {
        if (pending.current.n > 0) return;
        const config = (s.val() ?? {}) as Partial<GoalThere>;
        const step = goalStep(kept(uid), { weeklyGoal: config.weeklyGoal, weeklyGoalNext: config.weeklyGoalNext }, day);
        if (Object.keys(step.write).length > 0) return send(uid, step.goal, step.write);
        if (!isClosing(uid)) writeJson(goalKey(uid), { here: step.goal, agreed: step.goal });
        show(step.goal);
      },
      (err) => console.warn("[LOCK-IN] weekly goal listener error:", err)
    );
  }, [uid, day, send]);

  const setGoal = useCallback(
    (g: Goal) => {
      if (!uid) return;
      const today = localDay();
      const set = pickGoal(dueGoal(kept(uid)?.here ?? NONE, today), g, today);
      send(uid, set, { weeklyGoal: set.goal, weeklyGoalNext: nextToConfig(set.next) });
    },
    [uid, send]
  );

  return { goal: shown.goal, next: shown.next, setGoal };
}
