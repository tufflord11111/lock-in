import { C14, pill } from "./copy14";
import { lockedNow, type Phone } from "./devices";

type Look = "on" | "off" | "hollow";

/** One pill's words and look, from the phones and (in a session) its sessionDevices rows. Pure, for tests. */
export function devicePills(
  list: Phone[],
  session: { rows: unknown; serverNow: number } | null
): { key: string; text: string; look: Look }[] {
  const pc = { key: "pc", text: session ? C14.thisPcLocked : C14.thisPc, look: "on" as Look };
  if (list.length === 0) return [pc, { key: "phone", text: pill(C14.phone, C14.notConnected), look: "off" }];
  const shown = list.slice(0, 3);
  const pills = shown.map((p) => {
    const name = list.length === 1 ? C14.phone : (p.name ?? C14.phone);
    // Locked only when the phone's own row says so; seen online is not locked.
    if (session && lockedNow(session.rows, p.id, session.serverNow))
      return { key: p.id, text: pill(name, C14.locked), look: "on" as Look };
    return p.state === "online"
      ? { key: p.id, text: pill(name, C14.online), look: "on" as Look }
      : { key: p.id, text: pill(name, C14.offline), look: "hollow" as Look };
  });
  const rest = list.length - shown.length;
  return [pc, ...pills, ...(rest > 0 ? [{ key: "more", text: C14.more(rest), look: "off" as Look }] : [])];
}

const PILL = "inline-flex items-center gap-2 h-10 px-4 rounded-full border-2 bg-surface text-base whitespace-nowrap";
const LOOK: Record<Look, { pill: string; dot: string }> = {
  on: { pill: "border-ink text-ink", dot: "bg-accent" },
  off: { pill: "border-ink/25 text-ink-muted", dot: "bg-ink/25" },
  hollow: { pill: "border-ink/25 text-ink-muted", dot: "border-2 border-ink-muted" },
};

/**
 * "This PC · Phone online/offline/not connected" (in a session: locked). The
 * phone pill opens `onPhone` when given (Connect your phone, while not connected).
 */
export function DeviceRow({
  phones,
  session = null,
  onPhone,
  align = "center",
  className = "",
}: {
  phones: Phone[];
  session?: { rows: unknown; serverNow: number } | null;
  onPhone?: () => void;
  align?: "center" | "start";
  className?: string;
}) {
  const pills = devicePills(phones, session);
  return (
    <ul className={`flex flex-wrap ${align === "start" ? "justify-start" : "justify-center"} gap-3 ${className}`} aria-label="Devices">
      {pills.map((p) => {
        const look = LOOK[p.look];
        const body = (
          <>
            <span aria-hidden="true" className={`w-3 h-3 rounded-full ${look.dot}`} />
            {p.text}
          </>
        );
        return (
          <li key={p.key}>
            {onPhone && p.key !== "pc" ? (
              <button type="button" onClick={onPhone} className={`${PILL} ${look.pill} hover:border-ink`}>
                {body}
              </button>
            ) : (
              <span className={`${PILL} ${look.pill}`}>{body}</span>
            )}
          </li>
        );
      })}
    </ul>
  );
}
