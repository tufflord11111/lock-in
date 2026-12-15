import { useEffect, useState } from "react";
import { get, ref } from "firebase/database";
import { db } from "@lock-in/firebase";
import type { SessionRecord } from "../components/EnforcerDisarmPanel";
import { getDeviceId } from "../deviceId";
import { C14 } from "./copy14";
import { finishCard, outcomeOf } from "./finish";
import { useCompact } from "./Home14";
import { LWhite } from "./LWhite";
import { useAccountDevices } from "./useAccountDevices";

/** How long the devices card waits for the session's rows before it says what it knows. */
const ROWS_WAIT_MS = 5_000;

/**
 * The end of a session, 1.4 redesign (behind REDESIGN_14), over whatever tab
 * is open: "Locked in." with the minutes, the devices card ("Locked in on 2
 * devices" or "This PC only"), the streak with L.White, and Done. After a
 * break: "This one didn't count. That's fine." Stopped early: what still counts.
 */
export function Finish14({
  userId,
  record,
  streak,
  onDone,
  onConnectPhone,
}: {
  userId: string;
  record: SessionRecord;
  streak: number;
  onDone: () => void;
  onConnectPhone?: () => void;
}) {
  const compact = useCompact();
  const devices = useAccountDevices(userId);
  const outcome = outcomeOf(record.status);
  const why = record.objective && record.objective !== "Untitled Session" ? record.objective : null;

  // The session's rows, read once: a phone's last word may land a little after ours.
  const [rows, setRows] = useState<unknown>(undefined);
  useEffect(() => {
    if (!record.session_id || outcome === "break") return setRows(null);
    let alive = true;
    const timer = window.setTimeout(() => alive && setRows(null), ROWS_WAIT_MS);
    get(ref(db, `users/${userId}/sessionDevices/${record.session_id}`))
      .then((s) => alive && setRows(s.val()))
      .catch(() => alive && setRows(null))
      .finally(() => window.clearTimeout(timer));
    return () => {
      alive = false;
      window.clearTimeout(timer);
    };
  }, [userId, record.session_id, outcome]);

  const card = rows === undefined ? null : finishCard(rows, getDeviceId(), record.minutes, devices.state);
  const bird = outcome === "break" ? "droopy_idle" : "happy";

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label={outcome === "break" ? C14.didntCount : outcome === "stopped" ? C14.stoppedEarly : C14.lockedIn}
      className="fixed inset-0 z-[60] bg-ground flex flex-col items-center justify-center gap-4 font-display text-center px-8"
      style={{ backgroundImage: "var(--grid-image)", backgroundSize: "var(--grid-size)" }}
    >
      <LWhite row={bird} width={compact ? 150 : 220} />
      {outcome === "break" ? (
        <p className={`${compact ? "text-3xl" : "text-4xl"} text-ink`}>{C14.didntCount}</p>
      ) : (
        <>
          <p className={`${compact ? "text-4xl" : "text-5xl"} text-ink`}>
            {outcome === "completed" ? C14.lockedIn : C14.stoppedEarly}
          </p>
          {outcome === "completed" ? (
            <p className={`${compact ? "text-2xl" : "text-3xl"} text-ink`}>{C14.minutesFor(record.minutes, why)}</p>
          ) : (
            record.minutes > 0 && <p className={`${compact ? "text-2xl" : "text-3xl"} text-ink`}>{C14.stillCount(record.minutes)}</p>
          )}
          <div className="min-h-[88px] min-w-[420px] bg-surface border-2 border-ink rounded-2xl px-8 py-4 flex flex-col items-center justify-center gap-1">
            {card && (
              <>
                <p className="text-2xl text-ink">{card.title}</p>
                {card.detail && <p className="text-lg text-ink-muted">{card.detail}</p>}
                {card.connect && onConnectPhone && (
                  <button type="button" onClick={onConnectPhone} className="text-lg text-ink-muted underline underline-offset-4">
                    {C14.connectPhone}
                  </button>
                )}
              </>
            )}
          </div>
          {outcome === "completed" && (
            <p className="text-xl text-ink-muted">{streak >= 2 ? C14.streakKeptWatch(streak) : C14.keptWatch}</p>
          )}
        </>
      )}
      <button
        type="button"
        onClick={onDone}
        autoFocus
        className={`mt-4 ${compact ? "h-14" : "h-16"} text-2xl min-w-[340px] rounded-full bg-accent text-accent-ink border-2 border-ink`}
      >
        {C14.done}
      </button>
    </div>
  );
}
