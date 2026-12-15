import { useState } from "react";
import { C14 } from "./copy14";
import { DeviceRow } from "./DeviceRow";
import { useCompact } from "./Home14";
import { PLAY_LISTING_URL } from "./playListing";
import { useAccountDevices } from "./useAccountDevices";

/** First run shows it once per account on this PC; this key remembers that. */
export const connectSeenKey = (uid: string) => `redesign14.connectSeen.${uid}`;
export const connectSeen = (uid: string) => localStorage.getItem(connectSeenKey(uid)) === "1";
export const markConnectSeen = (uid: string) => localStorage.setItem(connectSeenKey(uid), "1");

/**
 * Connect your phone, 1.4 redesign (behind REDESIGN_14): install on Android,
 * sign in with the same account, and the device row changes by itself when
 * the phone reports in (users/$uid/devices). Until the Play listing is live
 * the card says so and links nowhere. One button, Next; Skip for now while
 * the phone hasn't connected.
 */
export function ConnectPhone14({ userId, email, onDone }: { userId: string; email: string | null; onDone: () => void }) {
  const compact = useCompact();
  const [copied, setCopied] = useState(false);
  const devices = useAccountDevices(userId);
  const line =
    devices.state === "online" ? C14.connectOnline : devices.state === "offline" ? C14.connectOffline : C14.connectWaiting;

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label={C14.connectTitle}
      className="fixed inset-0 z-[60] bg-ground flex flex-col items-center justify-center font-display px-10"
      style={{ backgroundImage: "var(--grid-image)", backgroundSize: "var(--grid-size)" }}
    >
      <div className={`flex items-center ${compact ? "gap-10" : "gap-16"} max-w-[1040px] w-full`}>
        <div className="flex-1 min-w-0">
          <h1 className={`${compact ? "text-4xl" : "text-5xl"} text-ink`}>{C14.connectTitle}</h1>
          <p className={`${compact ? "text-xl" : "text-2xl"} text-ink mt-4 leading-snug`}>{C14.connectBody}</p>
          {email && <p className="text-lg text-ink-muted mt-4">{C14.signedInAs(email)}</p>}
          <DeviceRow phones={devices.phones} align="start" className="mt-6" />
          <p className="text-lg text-ink-muted mt-3" role="status">
            {line}
          </p>
        </div>
        <div className="w-[320px] shrink-0 bg-surface border-2 border-ink rounded-2xl p-6 flex flex-col items-center gap-3 text-center">
          {PLAY_LISTING_URL ? (
            // The desktop opens no browser (see WelcomeSequence): the link is shown, and copied on click.
            <>
              <p className="text-2xl text-ink">{C14.getItOnPlay}</p>
              <p className="text-base text-ink-muted break-all select-all">{PLAY_LISTING_URL}</p>
              <button
                type="button"
                onClick={() => void navigator.clipboard?.writeText(PLAY_LISTING_URL!).then(() => setCopied(true))}
                className="text-lg text-ink underline underline-offset-4"
              >
                {copied ? C14.copied : C14.copyLink}
              </button>
            </>
          ) : (
            <>
              <div className="w-[200px] h-[200px] rounded-xl border-2 border-dashed border-ink/25 bg-surface-alt flex items-center justify-center">
                <p className="text-2xl text-ink">{C14.androidSoon}</p>
              </div>
              <p className="text-base text-ink-muted">{C14.androidSoonNote}</p>
            </>
          )}
        </div>
      </div>
      <div className={`flex flex-col items-center gap-3 ${compact ? "mt-10" : "mt-16"}`}>
        <button
          type="button"
          onClick={onDone}
          className={`${compact ? "h-14" : "h-16"} text-2xl min-w-[340px] rounded-full bg-accent text-accent-ink border-2 border-ink`}
        >
          {C14.next}
        </button>
        {devices.state === "not-connected" && (
          <button type="button" onClick={onDone} className="text-lg text-ink-muted hover:underline underline-offset-4">
            {C14.skip}
          </button>
        )}
      </div>
    </div>
  );
}
