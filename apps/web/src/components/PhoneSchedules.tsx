import { useEffect, useState } from "react";
import { onValue, ref } from "firebase/database";
import { Smartphone } from "lucide-react";
import { db } from "@lock-in/firebase";
import { SCHEDULES_TEXT, codeOfRow, daysText, readSchedules, scheduleName, timesText, type Schedule } from "../hooks/schedules";

/** The phone's schedules, read-only (SYNC_SPEC 4): the phone makes them, changes them and runs them. */
export function PhoneSchedules({ userId, fixture }: { userId: string; fixture?: unknown }) {
  const [list, setList] = useState<Schedule[] | "failed" | null>(() => (fixture !== undefined ? readSchedules(fixture) : null));

  useEffect(() => {
    if (!userId || fixture !== undefined) return;
    return onValue(
      ref(db, `users/${userId}/schedules`),
      (s) => setList(readSchedules(s.val())),
      () => setList("failed")
    );
  }, [userId, fixture]);

  return (
    <section className="bg-surface border-1 border-ink shadow-[shadow:var(--shadow-2)] rounded-xl p-6 shrink-0">
      <div className="flex items-center justify-between gap-4 mb-1">
        <div className="flex items-center gap-3">
          <Smartphone size={18} className="text-ink" />
          <h2 className="text-xl font-black text-ink label-plain tracking-tight">{SCHEDULES_TEXT.title}</h2>
        </div>
        <span className="text-[11px] font-bold text-ink-muted">{SCHEDULES_TEXT.edit}</span>
      </div>
      <p className="text-[12px] font-bold text-ink-muted mb-4">{SCHEDULES_TEXT.body}</p>

      {list === "failed" ? (
        <p className="text-sm font-bold text-ink-muted" role="status">{SCHEDULES_TEXT.failed}</p>
      ) : list === null ? (
        <p className="text-sm font-bold text-ink-muted" role="status">…</p>
      ) : list.length === 0 ? (
        <p className="text-sm font-bold text-ink-muted">{SCHEDULES_TEXT.empty}</p>
      ) : (
        <ul className="flex flex-col gap-2">
          {list.map((s) => (
            <li
              key={s.id}
              className={`flex items-center justify-between gap-4 py-3 px-4 rounded-lg border-1 ${
                s.enabled ? "bg-ground border-ink" : "bg-surface border-dashed border-ink/40"
              }`}
            >
              <div className="min-w-0">
                <p className={`text-sm font-black ${s.enabled ? "text-ink" : "text-ink-muted"}`}>{scheduleName(codeOfRow(s.id))}</p>
                <p className="text-[12px] font-bold text-ink-muted">{daysText(s.days)}</p>
              </div>
              <div className="flex items-center gap-3 shrink-0">
                <span className={`text-sm font-bold tabular-nums ${s.enabled ? "text-ink" : "text-ink-muted"}`}>{timesText(s)}</span>
                {!s.enabled && (
                  <span className="text-[11px] font-black text-ink-muted border border-ink/40 rounded-full px-2 py-0.5">{SCHEDULES_TEXT.off}</span>
                )}
              </div>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
