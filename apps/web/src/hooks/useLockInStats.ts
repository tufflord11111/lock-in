import { useEffect, useMemo, useState } from "react";
import { ref, onValue } from "firebase/database";
import { db } from "@lock-in/firebase";
import { streakOf } from "./accountLog";
import { useAccountLog } from "./useAccountLog";
import { DEFAULT_WEB_BLOCKS } from "../screens/BlockRegistry";

export type LockInStats = {
  /** Days in a row with a completed session, on any device (accountLog.ts). */
  streak: number;
  /** Blocked executables. */
  apps: number;
  /** Blocked domains: the defaults that are still in place, plus custom ones. */
  sites: number;
};

/**
 * The three numbers the Botanical stat strip and the Bento session card show.
 * Read-only; it never writes, so it is safe to mount more than once.
 */
export function useLockInStats(userId: string | undefined): LockInStats {
  const [apps, setApps] = useState(0);
  const [custom, setCustom] = useState(0);
  const [removed, setRemoved] = useState<string[]>([]);

  useEffect(() => {
    if (!userId) return;
    const subs = [
      onValue(ref(db, `users/${userId}/blockedApps`), (s) => setApps(Object.keys(s.val() || {}).length)),
      onValue(ref(db, `users/${userId}/customBlocks`), (s) => setCustom(Object.keys(s.val() || {}).length)),
      onValue(ref(db, `users/${userId}/removedDefaults`), (s) => setRemoved(s.val() || [])),
    ];
    return () => subs.forEach((u) => u());
  }, [userId]);

  const log = useAccountLog(userId);
  const streak = useMemo(() => streakOf(log.entries, log.now).current, [log]);

  const sites = DEFAULT_WEB_BLOCKS.filter((d) => !removed.includes(d)).length + custom;
  return { streak, apps, sites };
}
