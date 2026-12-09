/**
 * Browser lockdown for a session from another device (desktop-sync). Pure,
 * tested in followLockdown.test.ts.
 *
 * A local start that blocks sites closes browsers without Web Guard, after
 * the Start dialog says so. A session the remote mirror armed had no one here
 * to say yes, so the dashboard warns first: 30 seconds, with "close now".
 * Then Rust turns lockdown on (follow_lockdown) and it runs as a local start's
 * does, its usual 10-second warning per browser included.
 */

export const FOLLOW_LOCKDOWN_MS = 30_000;

/** What get_enforcer_state says about the running session. */
export interface FollowRust {
  focus_active: boolean;
  session_remote_armed?: boolean;
  browser_lockdown?: boolean;
  session_blocks_sites?: boolean;
}

/** lockdown_status: whether browsers can be checked, and which would close now. */
export interface BrowserStatus {
  listening: boolean;
  closable: string[];
}

export type FollowLockdownStep = "none" | "lock-now" | "countdown";

/**
 * What to do for the running session.
 *  - none: not a mirror-armed session, lockdown already on, this PC's list
 *    blocks no sites (a local start would block apps only too), or the
 *    browser check can't run (a local start offers apps-only then: closing
 *    without heartbeats would close Web Guard browsers too).
 *  - lock-now: nothing would close right now, so nothing to warn about.
 *  - countdown: the 30-second warning, then lockdown.
 */
export function followLockdownStep(rust: FollowRust | null, sites: number, status: BrowserStatus | null): FollowLockdownStep {
  if (!rust?.focus_active || rust.session_remote_armed !== true) return "none";
  if (rust.browser_lockdown === true || rust.session_blocks_sites === true) return "none";
  if (sites <= 0) return "none";
  if (!status?.listening) return "none";
  return status.closable.length > 0 ? "countdown" : "lock-now";
}

/** Whole seconds left on the countdown started at `startedAt`. */
export function countdownLeft(startedAt: number, now: number, totalMs = FOLLOW_LOCKDOWN_MS): number {
  return Math.max(0, Math.ceil((startedAt + totalMs - now) / 1000));
}

/** "Chrome", "Chrome and Firefox", "Chrome, Edge and Firefox". */
export function browserList(names: string[]): string {
  if (names.length < 2) return names[0] ?? "";
  return `${names.slice(0, -1).join(", ")} and ${names[names.length - 1]}`;
}
