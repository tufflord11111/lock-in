import { useEffect, useState } from "react";
import { HoldButton } from "../components/HoldButton";
import { useCompanionSettingsView } from "../hooks/useCompanion";
import { useCopy } from "../theme/copy";
import { C14 } from "./copy14";
import { DeviceRow } from "./DeviceRow";
import { Branch, LWhite } from "./LWhite";
import { useAccountDevices } from "./useAccountDevices";

/** The lengths on offer: today's presets (Dashboard), and the 2-minute Micro in DEV_MODE builds. */
export const LENGTHS = [25, 45, 60, 90];
const MICRO = 2;
/** From this long up a start is held, not clicked: the same rule as the Dashboard. */
export const HOLD_FROM_MIN = 45;

/** Below this window height (the minimum window is 640) the redesign's screens shrink so they fit. */
export const COMPACT_BELOW_PX = 760;

export function useWindowHeight(): number {
  const [h, setH] = useState(() => window.innerHeight);
  useEffect(() => {
    const on = () => setH(window.innerHeight);
    window.addEventListener("resize", on);
    return () => window.removeEventListener("resize", on);
  }, []);
  return h;
}

export const useCompact = (): boolean => useWindowHeight() < COMPACT_BELOW_PX;

/**
 * Home, 1.4 redesign (behind REDESIGN_14): L.White, one Lock in button, the
 * device row. Nothing else until asked for: the length shows on clicking the
 * time. One L.White at a time: while the desktop companion is out, the branch
 * is empty.
 */
export function Home14({
  userId,
  onStartSession,
  devMode,
  onConnectPhone,
  companionOut,
}: {
  userId: string;
  onStartSession: (minutes: number, label: string) => void;
  devMode: boolean;
  onConnectPhone?: () => void;
  /** Whether the desktop companion is out; read from the account when not given (the harness gives it). */
  companionOut?: boolean;
}) {
  const t = useCopy();
  const [minutes, setMinutes] = useState(25);
  const [picking, setPicking] = useState(false);
  const companion = useCompanionSettingsView(userId);
  const birdOut = companionOut ?? companion.enabled;
  const devices = useAccountDevices(userId);
  const compact = useCompact();
  const lengths = devMode ? [...LENGTHS, MICRO] : LENGTHS;
  const hold = minutes >= HOLD_FROM_MIN;
  const start = () => onStartSession(minutes, "Untitled Session");

  const BTN = `${compact ? "h-14 text-xl" : "h-16 text-2xl"} bg-accent text-accent-ink transition-transform active:translate-y-[2px]`;

  return (
    // pb clears the bottom nav, which sits over the last ~70px of this area.
    <div className={`h-full flex flex-col items-center justify-center ${compact ? "gap-3" : "gap-8"} pb-[70px] font-display`}>
      <div className="flex flex-col items-center">
        {/* One L.White at a time: while the desktop companion is out, the branch is empty. */}
        <div className="relative w-[340px] h-[300px]" style={{ zoom: compact ? 0.5 : 1 }}>
          <Branch width={330} className="absolute left-[5px] top-[150px]" />
          {!birdOut && <LWhite row="idle" width={210} className="absolute left-[45px] top-[18px]" />}
        </div>
        <p className={`${compact ? "text-2xl" : "text-3xl"} text-ink`}>{C14.ready}</p>
      </div>

      <div className="flex flex-col items-center gap-3">
        <div className="flex items-stretch rounded-full overflow-hidden border-2 border-ink">
          {hold ? (
            <HoldButton
              onComplete={start}
              ariaLabel={t("hold.instruction") ?? "Hold to start"}
              className={`${BTN} pl-10 pr-4 min-w-[300px]`}
              fillClassName="bg-ink/20"
            >
              {C14.holdToLockIn}
            </HoldButton>
          ) : (
            <button type="button" onClick={start} className={`${BTN} pl-12 pr-3 min-w-[260px]`}>
              {C14.lockIn}
            </button>
          )}
          <button
            type="button"
            aria-expanded={picking}
            aria-label={C14.changeTimeLabel(minutes)}
            onClick={() => setPicking((p) => !p)}
            className={`${BTN} border-l-2 border-ink/30 pl-3 pr-10`}
          >
            <span aria-hidden="true">· </span>
            <span className="underline decoration-dotted underline-offset-4">{C14.minutes(minutes)}</span>
          </button>
        </div>
        {picking ? (
          <div role="group" aria-label={C14.pickTime} className="flex gap-2">
            {lengths.map((m) => (
              <button
                key={m}
                type="button"
                aria-pressed={m === minutes}
                onClick={() => {
                  setMinutes(m);
                  setPicking(false);
                }}
                className={`h-10 px-4 rounded-full border-2 text-lg ${
                  m === minutes ? "bg-accent text-accent-ink border-ink" : "bg-surface text-ink border-ink/30"
                }`}
              >
                {C14.minutes(m)}
              </button>
            ))}
          </div>
        ) : (
          <p className="text-lg text-ink-muted">{C14.changeTime}</p>
        )}
        {hold && <p className="text-base text-ink-muted text-center max-w-[360px]">{t("hold.warning")}</p>}
        <DeviceRow
          phones={devices.phones}
          onPhone={devices.state === "not-connected" ? onConnectPhone : undefined}
          className={compact ? "" : "mt-3"}
        />
      </div>
    </div>
  );
}
