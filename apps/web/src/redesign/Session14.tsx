import { useEffect, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { onValue, ref } from "firebase/database";
import { db } from "@lock-in/firebase";
import { BailOut } from "../components/BailOut";
import { useCompanionSettingsView } from "../hooks/useCompanion";
import { serverNow } from "../serverTime";
import { C14 } from "./copy14";
import { DeviceRow } from "./DeviceRow";
import { COMPACT_BELOW_PX, useWindowHeight } from "./Home14";
import { LWhite } from "./LWhite";
import { useAccountDevices } from "./useAccountDevices";

type Peek = { session_id?: string | null; session_started_at?: number | null; session_end_time?: number | null };

/** mm:ss, as the ring shows it. */
export const ringTime = (seconds: number) =>
  `${Math.floor(Math.max(0, seconds) / 60)}:${String(Math.max(0, seconds) % 60).padStart(2, "0")}`;

/** What part of the ring is left: remaining over the session's length, 0..1. Unknown length: full. */
export function ringLeft(remainingMs: number, startedAt?: number | null, endAt?: number | null): number {
  if (typeof startedAt !== "number" || typeof endAt !== "number" || endAt <= startedAt) return 1;
  return Math.min(1, Math.max(0, remainingMs / (endAt - startedAt)));
}

/** The ring's geometry for a box of `size`: the band's stroke, its radius, and where its outer edge starts. */
export function ringGeometry(size: number) {
  const stroke = Math.round(size * 0.075);
  const r = size / 2 - stroke / 2 - 5;
  return { stroke, r, edgeTop: size / 2 - r - stroke / 2 - 1.5 };
}

function Ring({ left, size }: { left: number; size: number }) {
  const { stroke, r } = ringGeometry(size);
  const c = 2 * Math.PI * r;
  const mid = size / 2;
  return (
    <svg width={size} height={size} viewBox={`0 0 ${size} ${size}`} aria-hidden="true">
      <circle cx={mid} cy={mid} r={r} fill="none" className="stroke-accent/35" strokeWidth={stroke} />
      <circle
        cx={mid}
        cy={mid}
        r={r}
        fill="none"
        className="stroke-accent"
        strokeWidth={stroke}
        strokeLinecap="round"
        strokeDasharray={`${c * left} ${c}`}
        transform={`rotate(-90 ${mid} ${mid})`}
      />
      <circle cx={mid} cy={mid} r={r + stroke / 2 + 1.5} fill="none" className="stroke-ink" strokeWidth={3} />
      <circle cx={mid} cy={mid} r={r - stroke / 2 - 1.5} fill="none" className="stroke-ink" strokeWidth={3} />
    </svg>
  );
}

/**
 * A session on this PC, 1.4 redesign (behind REDESIGN_14): the ring, when it
 * ends, what it's for, the device row (the phone "locked" only when its own
 * sessionDevices row says so), and a quiet "need a break?", which becomes
 * "ride it out" in the last 5 minutes. L.White sleeps on the ring unless the
 * desktop companion is out. If the enforcer can't be read, the instant end
 * stays reachable, as on the Dashboard.
 */
export function Session14({
  userId,
  timeLeft,
  taskLabel,
  onEndSession,
  companionOut,
}: {
  userId: string;
  /** Seconds left, as the session hook counts them. */
  timeLeft: number;
  taskLabel: string;
  onEndSession: () => void;
  companionOut?: boolean;
}) {
  const companion = useCompanionSettingsView(userId);
  const birdOut = companionOut ?? companion.enabled;
  const devices = useAccountDevices(userId);
  const height = useWindowHeight();
  const compact = height < COMPACT_BELOW_PX;

  // Rust's view of the session (its id and length), and whether it can be read at all.
  const [peek, setPeek] = useState<Peek | null>(null);
  const [enforcerUnknown, setEnforcerUnknown] = useState(false);
  useEffect(() => {
    let alive = true;
    const probe = () =>
      invoke<Peek>("get_enforcer_state")
        .then((s) => {
          if (!alive) return;
          setPeek(s);
          setEnforcerUnknown(false);
        })
        .catch(() => alive && setEnforcerUnknown(true));
    void probe();
    const id = window.setInterval(probe, 5000);
    return () => {
      alive = false;
      window.clearInterval(id);
    };
  }, []);

  // The session's rows: who is locked in it now.
  const sessionId = peek?.session_id ?? null;
  const [rows, setRows] = useState<unknown>(null);
  useEffect(() => {
    setRows(null);
    if (!sessionId) return;
    return onValue(
      ref(db, `users/${userId}/sessionDevices/${sessionId}`),
      (s) => setRows(s.val()),
      (err) => console.warn("[LOCK-IN] sessionDevices listener error:", err)
    );
  }, [userId, sessionId]);

  const remainingMs = timeLeft * 1000;
  const until = new Date(Date.now() + remainingMs).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" });
  const why = taskLabel && taskLabel !== "Untitled Session" ? taskLabel : null;
  // The ring takes what the header, the lines below it and the nav leave: 320 at 800 high, 220 at the 640 minimum.
  const size = Math.round(Math.min(340, Math.max(220, height - 480)));
  // L.White sits on the ring: its feet (86% down the sprite) half-way into the band.
  const { stroke, edgeTop } = ringGeometry(size);
  const birdW = Math.round(size * 0.4);
  const birdFeet = Math.round(((birdW * 304) / 336) * 0.86);
  const above = birdOut ? 0 : Math.max(0, Math.round(birdFeet - edgeTop - stroke / 2));

  return (
    <div className={`h-full flex flex-col items-center justify-center ${compact ? "gap-2" : "gap-3"} pb-[70px] font-display`}>
      <div className="relative shrink-0" style={{ width: size, height: size + above }}>
        <div className="absolute left-0" style={{ top: above }}>
          <Ring left={ringLeft(remainingMs, peek?.session_started_at, peek?.session_end_time)} size={size} />
        </div>
        {!birdOut && (
          <LWhite row="sleep" width={birdW} className="absolute" style={{ top: 0, left: Math.round(size / 2 - birdW * 0.55) }} />
        )}
        <div className="absolute inset-x-0 text-center" style={{ top: above + size / 2 - (compact ? 34 : 50) }}>
          <p className={`${compact ? "text-5xl" : "text-7xl"} text-ink tabular-nums leading-none`} role="timer">
            {ringTime(timeLeft)}
          </p>
          <p className={`${compact ? "text-base" : "text-xl"} text-ink-muted mt-1`}>{C14.until(until)}</p>
        </div>
      </div>
      {why && <p className={`${compact ? "text-lg" : "text-2xl"} text-ink`}>{C14.forWhy(why)}</p>}
      <DeviceRow phones={devices.phones} session={{ rows, serverNow: serverNow() }} className={compact ? "" : "mt-2"} />
      <BailOut userId={userId} quiet={{ remainingMs }} className="w-full max-w-[420px]" />
      {enforcerUnknown && (
        <button
          type="button"
          onClick={onEndSession}
          className="w-full max-w-[420px] bg-highlight text-ink py-4 rounded-full text-lg border-2 border-ink"
        >
          Emergency Abort
        </button>
      )}
    </div>
  );
}
