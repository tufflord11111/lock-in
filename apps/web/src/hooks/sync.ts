import { SESSION_GUARD } from "./b2";
import { deviceKind, type DeviceKind } from "../deviceId";

/**
 * Cross-device session sync (desktop-sync): the pure parts, so they are tested
 * without Firebase or Tauri (sync.test.ts).
 *
 * Times. Everything written to sessionState (startedAt, endTime, bailoutEnd) is
 * SERVER time: the phone and this PC disagree about the clock, the server
 * doesn't. Rust keeps its own deadlines in THIS PC's clock, so a time crosses
 * into Rust with toLocalTime and comes back with toServerTime. The offset is
 * Firebase's .info/serverTimeOffset (server = local + offset).
 */

/** A server time for a time read off this PC's clock. */
export function toServerTime(localMs: number, offsetMs: number): number {
  return localMs + offsetMs;
}

/** This PC's clock reading at a server time. */
export function toLocalTime(serverMs: number, offsetMs: number): number {
  return serverMs - offsetMs;
}

/** Whole seconds from `nowMs` to `endMs` (same clock), never below 0. */
export function secondsUntil(endMs: number, nowMs: number): number {
  return Math.max(0, Math.ceil((endMs - nowMs) / 1000));
}

/** A countdown as "42:07", and from 100 minutes on with hours: a night lock is "8:30:00", not "510:00". */
export function countdown(seconds: number): string {
  const s = Math.max(0, Math.floor(seconds));
  const two = (n: number) => String(n).padStart(2, "0");
  if (s < 6000) return `${two(Math.floor(s / 60))}:${two(s % 60)}`;
  return `${Math.floor(s / 3600)}:${two(Math.floor(s / 60) % 60)}:${two(s % 60)}`;
}

// ── Starting a session: start a new one, or join the one already running ────

/** Stamped on sessions this build writes (the design's shared session shape). */
export const SESSION_VERSION = 2;
/** The rules' cap on lengthMs and on endTime - now: 24 h 15 min. */
export const MAX_LENGTH_MS = 87_300_000;
/** What Rust locks for at most on another device's session (integrity::MAX_FOLLOWED_MINUTES): the rules' 24 h 15 min. */
export const MAX_FOLLOWED_MINUTES = MAX_LENGTH_MS / 60_000;

export type SessionKind = "manual" | "scheduled";

/** sessionState as this build writes it at a start. */
export interface StartState {
  isActive: true;
  guard: typeof SESSION_GUARD;
  v: typeof SESSION_VERSION;
  id: string;
  startedAt: number;
  endTime: number;
  lengthMs: number;
  kind: SessionKind;
  objective: string;
  blockedUrls: string[];
  originDeviceId: string;
}

/** A running session, as any device wrote it. Times are server time. */
export interface LiveSession {
  id: string | null;
  endTime: number;
  startedAt: number | null;
  objective: string;
  originDeviceId: string | null;
  /** A schedule started it (the phone's). */
  scheduled: boolean;
  bailoutEnd: number | null;
  bailoutBy: string | null;
}

/** The new session's sessionState. `startedAt` is server time. guard 2 as 1.3.1 (B2). */
export function buildStartState(p: {
  id: string;
  startedAt: number;
  lengthMs: number;
  kind: SessionKind;
  objective: string;
  blockedUrls: string[];
  originDeviceId: string;
}): StartState {
  const lengthMs = Math.min(Math.max(0, Math.floor(p.lengthMs)), MAX_LENGTH_MS);
  return {
    isActive: true,
    guard: SESSION_GUARD, // Web Guard and the rules hold it to its end (1.3.1 B2)
    v: SESSION_VERSION,
    id: p.id,
    startedAt: p.startedAt,
    endTime: p.startedAt + lengthMs,
    lengthMs,
    kind: p.kind,
    objective: p.objective,
    blockedUrls: p.blockedUrls,
    originDeviceId: p.originDeviceId,
  };
}

const num = (v: unknown): number | null => (typeof v === "number" && Number.isFinite(v) ? v : null);
const str = (v: unknown): string | null => (typeof v === "string" ? v : null);

/**
 * The session `node` holds if it is still running at `serverNow`, else null.
 * Running: active, with an endTime still ahead, and no Bail out fuse that has
 * already burned down (that session is over; the rules let it be replaced).
 */
export function liveSession(node: unknown, serverNow: number): LiveSession | null {
  if (!node || typeof node !== "object") return null;
  const s = node as Record<string, unknown>;
  const endTime = num(s.endTime);
  if (s.isActive !== true || endTime === null || endTime <= serverNow) return null;
  const bailoutEnd = num(s.bailoutEnd);
  if (bailoutEnd !== null && bailoutEnd <= serverNow) return null;
  return {
    id: str(s.id),
    endTime,
    startedAt: num(s.startedAt),
    objective: str(s.objective) ?? "",
    originDeviceId: str(s.originDeviceId),
    scheduled: s.kind === "scheduled",
    bailoutEnd,
    bailoutBy: str(s.bailoutBy),
  };
}

/**
 * The transaction's update function at a start: write the new session, or
 * abort (undefined) because one is already running, which this device then
 * joins. Firebase calls it again with the server's value if its guess was
 * stale, so a simultaneous start on two devices has one winner.
 */
export function startTransactionUpdate(current: unknown, proposed: StartState, serverNow: number): StartState | undefined {
  return liveSession(current, serverNow) ? undefined : proposed;
}

export type StartOutcome = { kind: "start" } | { kind: "join"; session: LiveSession };

/** What a finished start transaction means for this device. */
export function startOutcome(committed: boolean, value: unknown, serverNow: number): StartOutcome {
  if (committed) return { kind: "start" };
  const session = liveSession(value, serverNow);
  // Aborted, yet nothing is running by now (it ended meanwhile): start ours
  // here; the transaction's answer arrived too late to have written it.
  return session ? { kind: "join", session } : { kind: "start" };
}

/**
 * Decide start or join. Online, waits up to `waitMs` for the transaction.
 * Offline, or with no answer in time, the session starts here at once (the
 * design's offline start): the transaction keeps going in the background, and
 * if it finds another session running by then, this one stays local.
 */
export async function decideStart(
  tx: Promise<{ committed: boolean; value: unknown }>,
  opts: { connected: boolean; waitMs: number; serverNow: () => number }
): Promise<StartOutcome & { pending?: boolean }> {
  if (!opts.connected) return { kind: "start", pending: true };
  let timer: ReturnType<typeof setTimeout> | undefined;
  const timeout = new Promise<"timeout">((resolve) => {
    timer = setTimeout(() => resolve("timeout"), opts.waitMs);
  });
  try {
    const r = await Promise.race([tx, timeout]);
    if (r === "timeout") return { kind: "start", pending: true };
    return startOutcome(r.committed, r.value, opts.serverNow());
  } catch {
    // The write was refused or failed: the session still runs here.
    return { kind: "start", pending: true };
  } finally {
    clearTimeout(timer);
  }
}

/** Minutes Rust is told the joined session has left: all of them, so it holds to the session's real end. */
export function plannedMinutesLeft(endServer: number, serverNow: number): number {
  const mins = Math.ceil((endServer - serverNow) / 60_000);
  return Math.min(MAX_FOLLOWED_MINUTES, Math.max(1, mins));
}

/** A session id: unique enough across one account's devices, and what the rules take (≤ 64). */
export function newSessionId(random: () => string = () => crypto.randomUUID()): string {
  return random().slice(0, 64);
}

// ── Another device's session ────────────────────────────────────────────────

/**
 * Another device's session that is running now, for the UI to show, or null
 * (nothing running, or it's this PC's own). Times are server time.
 */
export function remoteSessionView(node: unknown, deviceId: string, serverNow: number): LiveSession | null {
  const live = liveSession(node, serverNow);
  if (!live || live.originDeviceId === deviceId) return null;
  return live;
}

/**
 * The sessionState patch disarm recovery writes to clear a session that isn't
 * running any more. It is stamped with THIS PC's id, like every other stop it
 * writes: left with the old originDeviceId (the phone's, for a session the
 * phone started), the phone would read the stop as the echo of its own write
 * and ignore it. A patch, not the whole node, so endTime, objective and
 * blockedUrls survive.
 */
export function disarmClearPatch(
  deviceId: string,
): { isActive: false; originDeviceId: string; endReason: "disarmed" } {
  // endReason "disarmed" tells the phone (Android 0.5) this was an emergency
  // disarm, not a completed or bailed-out end: it keeps its own lock to its end.
  return { isActive: false, originDeviceId: deviceId, endReason: "disarmed" };
}

// ── History and devices ─────────────────────────────────────────────────────

/** This build's tag on history entries and its devices/{id} entry (the rules: android|windows|web). */
export const DEVICE_PLATFORM = "windows";

/**
 * The sessionHistory entry for a session Rust ended here. Tagged with the
 * device and, when known, the session's cross-device id. The time is server
 * time (the rules refuse one more than 24 hours ahead of the server's).
 */
export function historyEntry(
  r: { ended_at: number; minutes: number; status: string; objective: string; session_id?: string | null; scheduled?: boolean },
  offsetMs: number,
  deviceId: string
): Record<string, unknown> {
  const bailedOut = r.status === "bailed-out";
  return {
    objective: r.objective.slice(0, 500), // the rules refuse a longer one
    minutes: r.minutes,
    timestamp: toServerTime(r.ended_at, offsetMs),
    status: r.status,
    ...(bailedOut ? { bailedOut: true } : {}),
    device: DEVICE_PLATFORM,
    deviceId, // who started it (SYNC_SPEC 1)
    kind: r.scheduled ? "scheduled" : "manual",
    ...(typeof r.session_id === "string" && r.session_id ? { sessionId: r.session_id } : {}),
  };
}

// ── One Bail out per account per day, across devices ────────────────────────

const isBailedOutEntry = (e: unknown): e is { timestamp: number } => {
  if (!e || typeof e !== "object") return false;
  const r = e as Record<string, unknown>;
  return (r.bailedOut === true || r.status === "bailed-out") && typeof r.timestamp === "number";
};

/**
 * Has this account bailed out today on any device, by what the server holds?
 * A fuse armed on the session now (sessionState.bailoutEnd), or a bailed-out
 * history entry, on this PC's calendar day `today` ("YYYY-MM-DD", the day
 * `dayOf` gives a time). This PC's own bail-out is Rust's to know as well.
 */
export function bailedOutTodayOnServer(
  node: unknown,
  history: unknown,
  today: string,
  dayOf: (ms: number) => string
): boolean {
  const s = node && typeof node === "object" ? (node as Record<string, unknown>) : null;
  if (s && typeof s.bailoutEnd === "number" && dayOf(s.bailoutEnd) === today) return true;
  if (!history || typeof history !== "object") return false;
  return Object.values(history as Record<string, unknown>).some(
    (e) => isBailedOutEntry(e) && dayOf(e.timestamp) === today
  );
}

export type FuseView =
  | { kind: "burning"; endServer: number; byOther: boolean; from?: DeviceKind }
  | { kind: "used-today" }
  | { kind: "available" };

/**
 * What Bail out shows. Burning: this PC's own fuse (Rust's, in this PC's
 * clock), or one another device armed on the running session. Then used
 * today, here (Rust) or on any device (the server). Else available.
 */
export function bailoutView(p: {
  rustDeadline: number | null;
  rustUsedToday: boolean;
  serverUsedToday: boolean;
  node: unknown;
  deviceId: string;
  localNow: number;
  offsetMs: number;
}): FuseView {
  const serverNow = toServerTime(p.localNow, p.offsetMs);
  const live = liveSession(p.node, serverNow);
  const remoteFuse =
    live && live.bailoutEnd !== null && live.bailoutEnd > serverNow ? live : null;
  const byOther = remoteFuse !== null && remoteFuse.bailoutBy !== p.deviceId;
  // Which kind of device lit another device's fuse: what the countdown names.
  const other = byOther ? { from: deviceKind(remoteFuse!.bailoutBy) } : {};
  if (p.rustDeadline !== null && p.rustDeadline > p.localNow) {
    return { kind: "burning", endServer: toServerTime(p.rustDeadline, p.offsetMs), byOther, ...other };
  }
  if (remoteFuse) return { kind: "burning", endServer: remoteFuse.bailoutEnd as number, byOther, ...other };
  if (p.rustUsedToday || p.serverUsedToday) return { kind: "used-today" };
  return { kind: "available" };
}

export type BailoutLine = {
  key: "bailout.counting" | "bailout.countingFromPhone" | "bailout.countingFromOther" | "bailout.countingSub" | "bailout.usedToday";
  vars?: { remaining: string };
};

/**
 * What Bail out says for `view`, top to bottom; empty means the hold button.
 * Another device's fuse is named ("Break started on your phone · 4:12 left")
 * and says today's bail-out is used, since this PC's button is gone until the
 * session ends: one per account per day. Blocking here goes on until the end
 * either way; this is only what's shown.
 */
export function bailoutLines(view: FuseView, remaining: string): BailoutLine[] {
  if (view.kind === "available") return [];
  if (view.kind === "used-today") return [{ key: "bailout.usedToday" }];
  if (!view.byOther) return [{ key: "bailout.counting", vars: { remaining } }, { key: "bailout.countingSub" }];
  const key = view.from === "phone" ? "bailout.countingFromPhone" : "bailout.countingFromOther";
  return [{ key, vars: { remaining } }, { key: "bailout.countingSub" }, { key: "bailout.usedToday" }];
}

/**
 * Does a fuse on the running session, armed by another device, start this
 * PC's own (desktop-sync)? Only for the session Rust is running here (same id,
 * or with no ids the same end within a minute), and only once: not one this
 * PC armed, and not while Rust's fuse already burns. Rust's arm_bailout still
 * applies its own once-a-day rule and its own five minutes.
 */
export function shouldFollowFuse(
  node: unknown,
  deviceId: string,
  serverNow: number,
  offsetMs: number,
  rust: { focus_active: boolean; bailout_deadline?: number | null; session_id?: string | null; session_end_time: number | null } | null
): boolean {
  const live = liveSession(node, serverNow);
  if (!live || live.bailoutEnd === null || live.bailoutBy === deviceId) return false;
  if (!rust?.focus_active || typeof rust.bailout_deadline === "number") return false;
  if (live.id && rust.session_id) return live.id === rust.session_id;
  if (rust.session_end_time == null) return false;
  return Math.abs(toLocalTime(live.endTime, offsetMs) - rust.session_end_time) <= 60_000;
}
