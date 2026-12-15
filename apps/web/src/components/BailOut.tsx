import { useCallback, useEffect, useMemo, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { HoldButton } from "./HoldButton";
import { useCopy } from "../theme/copy";
import { logUiEvent } from "../uiEventLog";
import { onValue, ref, update } from "firebase/database";
import { db } from "@lock-in/firebase";
import { bailoutEndFor, isPermissionDenied } from "../hooks/b2";
import { serverNow, serverOffset } from "../serverTime";
import { getDeviceId } from "../deviceId";
import { bailedOutTodayOnServer, bailoutLines, bailoutView, toLocalTime } from "../hooks/sync";
import { C14 } from "../redesign/copy14";
import { inRideOut } from "../redesign/rideOut";

type BailoutResult = {
  armed: boolean;
  deadline: number | null;
  refused: string | null;
  remaining_ms: number | null;
};

type EnforcerPeek = {
  focus_active: boolean;
  bailout_deadline: number | null;
  bailout_used_date: string | null;
  bailout_fuse_ms: number;
};

const isTauri =
  typeof window !== "undefined" &&
  !!(window as unknown as { __TAURI_INTERNALS__?: unknown }).__TAURI_INTERNALS__;

/** mm:ss from milliseconds, floored at 0:00. */
function clock(ms: number): string {
  const total = Math.max(0, Math.ceil(ms / 1000));
  return `${Math.floor(total / 60)}:${String(total % 60).padStart(2, "0")}`;
}

const today = () => new Date().toLocaleDateString("en-CA");
const dayOf = (ms: number) => new Date(ms).toLocaleDateString("en-CA");

/**
 * Tell Web Guard, the rules and the account's other devices when the fuse
 * burns down (1.3.1 B2), in server time, and that this PC armed it
 * (bailoutBy, desktop-sync): the other devices show it and stand down with
 * it. The rules take bailoutEnd once, and only at least 4.5 minutes out; a
 * write that arrived late (queued offline) is refused, so it is sent once
 * more from the server's now. Rust's own fuse is unaffected either way.
 */
async function writeBailoutEnd(uid: string, bailoutEnd: number, deadline: number): Promise<void> {
  const at = ref(db, `users/${uid}/sessionState`);
  const bailoutBy = getDeviceId();
  try {
    await update(at, { bailoutEnd, bailoutBy });
  } catch (err) {
    if (!isPermissionDenied(err)) return console.warn("[LOCK-IN] bailoutEnd write failed:", err);
    await update(at, { bailoutEnd: serverNow() + Math.max(0, deadline - Date.now()) + 1_000, bailoutBy }).catch((e) =>
      console.warn("[LOCK-IN] bailoutEnd refused twice; sites stay blocked until the session's end:", e)
    );
  }
}

/** "5 minutes" / "30 seconds" — the fuse length, said the way a person would. */
function humanFuse(ms: number): string {
  if (ms < 60_000) return `${Math.round(ms / 1000)} seconds`;
  const mins = Math.round(ms / 60_000);
  return mins === 1 ? "1 minute" : `${mins} minutes`;
}

/**
 * The escape hatch, on a fuse.
 *
 * Bailing out does not stop the session — it schedules its end a few minutes
 * out and voids it. Rust owns the deadline and the countdown here only renders
 * what Rust already decided, so quitting the app or signing out does not bring
 * the end forward. The deadline is wall-clock time, though: moving the Windows
 * clock forward does end the fuse, and any session, early. There is no cancel:
 * a fuse you can put out is not a commitment.
 */
export function BailOut({
  userId,
  className = "",
  quiet,
}: {
  userId?: string;
  className?: string;
  /**
   * The 1.4 redesign's session screen (REDESIGN_14 only): the break sits
   * behind a quiet "need a break?" link, and in the last 5 minutes there is
   * none ("Ends in 4 min, ride it out"), which Rust enforces too (rideOut).
   * remainingMs: what the session screen shows as left. Without it, today's control.
   */
  quiet?: { remainingMs: number };
}) {
  const [open, setOpen] = useState(false);
  const t = useCopy();
  const [deadline, setDeadline] = useState<number | null>(null);
  const [usedToday, setUsedToday] = useState(false);
  const [now, setNow] = useState(() => Date.now());
  const [refusal, setRefusal] = useState<string | null>(null);
  /** What Rust says a fuse armed now would burn for — DEV_MODE shortens it. */
  const [fuseMs, setFuseMs] = useState(5 * 60 * 1000);
  // desktop-sync: one Bail out per account per day, across devices. The
  // running session (a fuse another device armed) and the history (a bail-out
  // on any device today) say what the server knows.
  const deviceId = useMemo(getDeviceId, []);
  const [sessionNode, setSessionNode] = useState<unknown>(null);
  const [historyNode, setHistoryNode] = useState<unknown>(null);
  useEffect(() => {
    if (!userId) return;
    const offs = [
      onValue(ref(db, `users/${userId}/sessionState`), (s) => setSessionNode(s.val()), () => {}),
      onValue(ref(db, `users/${userId}/sessionHistory`), (s) => setHistoryNode(s.val()), () => {}),
    ];
    return () => offs.forEach((off) => off());
  }, [userId]);
  const serverUsedToday = bailedOutTodayOnServer(sessionNode, historyNode, today(), dayOf);

  // Rust is the only source of truth for the fuse; poll it rather than keep a
  // second copy that could disagree after a restart or a sign-out.
  const peek = useCallback(async () => {
    if (!isTauri) return;
    try {
      const state = await invoke<EnforcerPeek>("get_enforcer_state");
      setDeadline(state.bailout_deadline ?? null);
      setUsedToday(state.bailout_used_date === today());
      if (typeof state.bailout_fuse_ms === "number") setFuseMs(state.bailout_fuse_ms);
    } catch {
      /* state unknown — the disarm panel owns that case, not this one */
    }
  }, []);

  useEffect(() => {
    void peek();
    const id = window.setInterval(() => {
      setNow(Date.now());
      void peek();
    }, 1000);
    return () => window.clearInterval(id);
  }, [peek]);

  const arm = useCallback(async () => {
    if (!isTauri) return;
    setRefusal(null);
    // Another device used today's bail-out: refused here too (desktop-sync).
    if (serverUsedToday) {
      setRefusal("used-today");
      return;
    }
    try {
      // Rust uses this PC's local date (1.3.1 H2). The redesign asks for the ride-it-out rule.
      const res = await invoke<BailoutResult>("arm_bailout", quiet ? { rideOut: true } : {});
      if (res.armed) {
        setDeadline(res.deadline ?? null);
        setUsedToday(true);
        logUiEvent("bailout-armed", userId);
        if (userId && typeof res.deadline === "number") void writeBailoutEnd(userId, bailoutEndFor(res.deadline, serverOffset()), res.deadline);
        return;
      }
      if (res.refused === "already-burning") setDeadline(res.deadline ?? null);
      else setRefusal(res.refused);
      await peek();
    } catch (err) {
      console.error("[LOCK-IN] arm_bailout failed:", err);
    }
  }, [peek, userId, serverUsedToday, quiet]);

  const offset = serverOffset();
  const view = bailoutView({
    rustDeadline: deadline,
    rustUsedToday: usedToday || refusal === "used-today",
    serverUsedToday,
    node: sessionNode,
    deviceId,
    localNow: now,
    offsetMs: offset,
  });

  // What it says comes from bailoutLines (sync.ts, tested there): this PC's
  // fuse, another device's ("Break started on your phone · 4:12 left", and
  // today's bail-out is used), or used today. Showing only: the session stays
  // enforced until it ends, by Rust and the session's own stop.
  const remaining = view.kind === "burning" ? clock(toLocalTime(view.endServer, offset) - now) : "";
  const lines = bailoutLines(view, remaining);

  if (lines.length > 0) {
    const [head, ...rest] = lines;
    return (
      <div className={`flex flex-col items-center gap-1 ${className}`} role="status">
        <p
          className={
            view.kind === "burning"
              ? "text-sm font-black text-danger tabular-nums text-center"
              : "text-[10px] font-bold text-ink-muted text-center leading-snug"
          }
        >
          {t(head.key, head.vars)}
        </p>
        {rest.map((l) => (
          <p key={l.key} className="text-[10px] font-bold text-ink-muted text-center leading-snug">
            {t(l.key, l.vars)}
          </p>
        ))}
      </div>
    );
  }

  // The redesign: ride it out in the last 5 minutes (or once Rust said too late), else a quiet link first.
  if (quiet && (inRideOut(quiet.remainingMs) || refusal === "too-late")) {
    return (
      <p className={`text-lg text-ink-muted text-center ${className}`} role="status">
        {C14.rideOut(quiet.remainingMs)}
      </p>
    );
  }
  if (quiet && !open) {
    return (
      <button type="button" onClick={() => setOpen(true)} className={`text-lg text-ink-muted underline-offset-4 hover:underline ${className}`}>
        {C14.needBreak}
      </button>
    );
  }
  return (
    <div className={`flex flex-col items-center gap-2 ${className}`}>
      <HoldButton
        onComplete={arm}
        ariaLabel={t("bailout.confirm") ?? "Hold to take a break"}
        className="w-full py-3 rounded-xl border-1 border-danger text-danger text-[11px] font-black label-action-sm"
        fillClassName="bg-danger/20"
      >
        {t("bailout.hold")}
      </HoldButton>
      <p className="text-[10px] font-bold text-ink-muted text-center leading-snug">
        {t("bailout.explain", { fuse: humanFuse(fuseMs) })}
      </p>
    </div>
  );
}
