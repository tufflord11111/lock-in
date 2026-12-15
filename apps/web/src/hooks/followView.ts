/**
 * What the dashboard says about another device's session (desktop-sync). Pure,
 * tested in followView.test.ts. Times are server time unless named local.
 */
import type { StartGate } from "../billing/entitlement";
import type { LiveSession } from "./sync";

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

export type IdleSyncLine = { key: "sync.latchPaused" | "sync.notHere" | "sync.needsPro"; endServer: number } | null;

/**
 * The line under an idle dashboard while another device's session runs. With
 * Rust's disarm latch set (an emergency disarm here), the mirror refuses other
 * devices' sessions until a session starts here (which joins the running one)
 * or a later launch finds nothing running: say so. Without it, the session
 * isn't armed here for some other reason (not yet, or Rust refused it), so the
 * plain line. `latch` null: Rust couldn't be read. `gate` "paywall": this PC
 * doesn't follow without Pro (SYNC_SPEC 8).
 */
export function idleSyncLine(
  remote: LiveSession | null,
  latch: boolean | null,
  serverNow: number,
  gate: StartGate = "open"
): IdleSyncLine {
  if (!remote || remote.endTime <= serverNow) return null;
  // Without Pro it would not be followed whatever the latch says.
  if (gate === "paywall") return { key: "sync.needsPro", endServer: remote.endTime };
  if (latch === true) return { key: "sync.latchPaused", endServer: remote.endTime };
  return { key: "sync.notHere", endServer: remote.endTime };
}
