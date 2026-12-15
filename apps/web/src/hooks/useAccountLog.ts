import { useEffect, useMemo, useState, useSyncExternalStore } from "react";
import { onValue, orderByChild, query, ref, startAt } from "firebase/database";
import { db } from "@lock-in/firebase";
import { serverNow } from "../serverTime";
import { bootSnapshot } from "../snapshot";
import { BACK_MS, mergeLog, readLog, stampKinds, type KeptKinds, type LogEntry } from "./accountLog";
import { kindsKey, localSessions, readJson, subscribeLocal, writeJson } from "./localSessions";
import { readSchedules, type Schedule } from "./schedules";

/**
 * The account's sessions, live, for every screen that counts them
 * (docs/sync/SYNC_SPEC.md 2): sessionHistory's last 400 days, with this PC's own
 * finished sessions that aren't up yet.
 */

/** The boot snapshot's sessions, as a sessionHistory node. */
function bootNode(uid: string | undefined): unknown {
  const boot = bootSnapshot();
  if (!boot || boot.uid !== uid) return null;
  return Object.fromEntries(boot.sessionHistory.map((e, i) => [typeof e.key === "string" ? e.key : `boot-${i}`, e]));
}

export interface AccountLog {
  /** Every session, this PC's unsent ones included. */
  entries: LogEntry[];
  /** The server's records only: what the Pack's number is made of. */
  account: LogEntry[];
  /** The server has answered for the sessions and the schedules in this run. */
  heard: boolean;
  /** Server time, renewed every minute and with every new session: a week or a day turns over by itself. */
  now: number;
}

/** `fixture`: the harness's sessionHistory and schedules, instead of the account's. */
export function useAccountLog(uid: string | undefined, fixture?: { history: unknown; schedules: unknown }): AccountLog {
  const [node, setNode] = useState<{ uid?: string; value: unknown; heard: boolean }>(() => ({
    uid,
    value: fixture ? fixture.history : bootNode(uid),
    heard: false,
  }));
  const [schedules, setSchedules] = useState<{ uid?: string; list: Schedule[] | null; heard: boolean }>({
    uid,
    list: fixture ? readSchedules(fixture.schedules) : null,
    heard: false,
  });

  useEffect(() => {
    if (!uid || fixture) return;
    setNode((n) => (n.uid === uid ? n : { uid, value: bootNode(uid), heard: false }));
    setSchedules((s) => (s.uid === uid ? s : { uid, list: null, heard: false }));
    const subs = [
      onValue(
        query(ref(db, `users/${uid}/sessionHistory`), orderByChild("timestamp"), startAt(serverNow() - BACK_MS)),
        (s) => setNode({ uid, value: s.val(), heard: true }),
        (err) => console.warn("[LOCK-IN] sessionHistory listener error:", err)
      ),
      onValue(
        ref(db, `users/${uid}/schedules`),
        (s) => setSchedules({ uid, list: readSchedules(s.val()), heard: true }),
        (err) => console.warn("[LOCK-IN] schedules listener error:", err)
      ),
    ];
    return () => subs.forEach((u) => u());
  }, [uid]); // eslint-disable-line react-hooks/exhaustive-deps

  const local = useSyncExternalStore(subscribeLocal, () => localSessions(uid));
  const ours = node.uid === uid && schedules.uid === uid;

  const stamped = useMemo(
    () =>
      stampKinds(
        ours ? readLog(node.value) : [],
        uid ? readJson<KeptKinds>(kindsKey(uid), {}) : {},
        ours ? schedules.list : null
      ),
    [uid, ours, node.value, schedules.list]
  );
  useEffect(() => {
    // Only from a whole, real answer: the snapshot's shorter list would drop older ones.
    if (uid && node.heard && schedules.heard && ours && Object.keys(stamped.kept).length > 0) {
      writeJson(kindsKey(uid), stamped.kept);
    }
  }, [uid, ours, node.heard, schedules.heard, stamped]);

  const entries = useMemo(() => mergeLog(local, stamped.entries), [local, stamped]);
  const [tick, setTick] = useState(0);
  useEffect(() => {
    const id = window.setInterval(() => setTick((t) => t + 1), 60_000);
    return () => window.clearInterval(id);
  }, []);
  const heard = ours && node.heard && schedules.heard;
  return useMemo(
    () => ({ entries, account: stamped.entries, heard, now: serverNow() }),
    [entries, stamped, heard, tick] // eslint-disable-line react-hooks/exhaustive-deps
  );
}
