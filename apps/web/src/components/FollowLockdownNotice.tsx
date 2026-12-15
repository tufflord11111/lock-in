import { useEffect, useRef, useState } from "react";
import { browserList, countdownLeft } from "../hooks/followLockdown";

type Props = {
  /** Browsers lockdown would close right now, by name. */
  closable: string[];
  /** When the countdown started (this PC's clock). */
  startedAt: number;
  /** Lockdown on: called once, at zero or on "close now". */
  onLockDown: () => void;
};

const primary = "w-full bg-ink text-surface-inverse py-3 rounded-lg font-black text-[10px] label-action-sm";

/**
 * desktop-sync: a session from another device blocks websites here, and it
 * closes browsers without Web Guard, as a local start that blocks sites does.
 * No one here chose it, so this says so first: 30 seconds, or "close now".
 * There is no "leave them open", as there isn't at a local start (1.3.0).
 */
export function FollowLockdownNotice({ closable, startedAt, onLockDown }: Props) {
  const [now, setNow] = useState(() => Date.now());
  const fired = useRef(false);
  const left = countdownLeft(startedAt, now);

  const lockDown = () => {
    if (fired.current) return;
    fired.current = true;
    onLockDown();
  };

  useEffect(() => {
    const id = window.setInterval(() => setNow(Date.now()), 250);
    return () => window.clearInterval(id);
  }, []);
  useEffect(() => {
    if (left === 0) lockDown();
  });

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-6">
      <div className="absolute inset-0 bg-ink/40" />
      <div
        role="alertdialog"
        aria-modal="true"
        aria-labelledby="follow-lockdown-title"
        className="relative w-full max-w-md bg-surface border-1 border-ink rounded-2xl p-6 shadow-[shadow:var(--shadow-2)]"
      >
        <h2 id="follow-lockdown-title" className="text-lg font-black text-ink mb-2">
          closing browsers in {left}s
        </h2>
        <p className="text-sm font-bold text-ink/70 mb-3">
          a session from your other device blocks websites on this pc too, and lock-in can't block them in {browserList(closable)}.
        </p>
        <p className="text-xs font-bold text-ink/70 mb-3">
          then {browserList(closable)} and any browser without web guard signed in to this account get lock-in's usual 10
          second warning and close, and close again if reopened. unsaved typing in them is lost. save it now.
        </p>
        <button onClick={lockDown} className={primary}>
          close now
        </button>
      </div>
    </div>
  );
}
