/**
 * What the dashboard says about another device's session (desktop-sync). Pure,
 * tested in followView.test.ts. Times are server time unless named local.
 */
import type { LiveSession } from "./sync";

/**
 * When the laptop's lock ends before the session it follows, or null. Rust
 * caps a session at RUST_MAX_MINUTES (240) from when it's armed here, so a
 * longer session from another device locks this PC only until then; the
 * countdown here shows that end, and the dashboard says so. A minute of slack
 * for rounding: a session that ends within it ends here "at the same time".
 */
export function laptopLockCap(
  following: boolean,
  sessionEndServer: number | null | undefined,
  lockEndServer: number | null,
  slackMs = 60_000
): number | null {
  if (!following || typeof sessionEndServer !== "number" || lockEndServer === null) return null;
  return sessionEndServer - lockEndServer > slackMs ? lockEndServer : null;
}

/**
 * sessionState/blockedUrls with this PC's block list added (desktop-sync), or
 * undefined (a transaction abort) when it has everything already. A session
 * joined or followed here blocks what a session started here would: the
 * started device's list stays, and this PC's own sites and apps are added, so
 * Web Guard here applies them too. Nothing is taken out.
 */
export function mergedBlockedUrls(current: unknown, mine: readonly string[]): string[] | undefined {
  const raw = Array.isArray(current) ? current : current && typeof current === "object" ? Object.values(current) : [];
  const have = raw.filter((u): u is string => typeof u === "string");
  const add = [...new Set(mine.filter((u) => typeof u === "string" && u !== "" && !have.includes(u)))];
  return add.length ? [...have, ...add] : undefined;
}

export type IdleSyncLine = { key: "sync.latchPaused" | "sync.capped" | "sync.notHere"; endServer: number } | null;

/**
 * The line under an idle dashboard while another device's session runs. With
 * Rust's disarm latch set (an emergency disarm here), the mirror refuses other
 * devices' sessions until a session starts here (which joins the running one)
 * or a later launch finds nothing running: say so. Without it, the session
 * isn't armed here for some other reason (not yet, or Rust refused it), so the
 * plain line. `latch` null: Rust couldn't be read.
 */
export function idleSyncLine(
  remote: LiveSession | null,
  latch: boolean | null,
  serverNow: number,
  cappedId: string | null = null
): IdleSyncLine {
  if (!remote || remote.endTime <= serverNow) return null;
  if (latch === true) return { key: "sync.latchPaused", endServer: remote.endTime };
  // The session whose lock here ended at the 240-minute cap: Rust never arms it again.
  if (remote.id !== null && remote.id === cappedId) return { key: "sync.capped", endServer: remote.endTime };
  return { key: "sync.notHere", endServer: remote.endTime };
}
