import { describe, expect, it } from "vitest";
import {
  MAX_LENGTH_MS,
  bailedOutTodayOnServer,
  bailoutView,
  shouldFollowFuse,
  historyEntry,
  buildStartState,
  decideStart,
  liveSession,
  newSessionId,
  plannedMinutesLeft,
  remoteSessionView,
  secondsUntil,
  startOutcome,
  startTransactionUpdate,
  toLocalTime,
  toServerTime,
} from "./sync";
import { followerShouldWriteEnd, serverSessionToRearm } from "./sessionGuards";

const MIN = 60_000;
// This PC's clock runs 2 minutes behind the server: server = local + 2 min.
const OFFSET = 2 * MIN;
const LOCAL_NOW = 1_800_000_000_000;
const SERVER_NOW = LOCAL_NOW + OFFSET;

describe("server time (desktop-sync)", () => {
  it("converts between this PC's clock and the server's", () => {
    expect(toServerTime(LOCAL_NOW, OFFSET)).toBe(SERVER_NOW);
    expect(toLocalTime(SERVER_NOW, OFFSET)).toBe(LOCAL_NOW);
    expect(toLocalTime(toServerTime(123, -456), -456)).toBe(123);
  });

  it("counts a server deadline down against the server's clock, not this PC's", () => {
    const end = SERVER_NOW + 25 * MIN;
    expect(secondsUntil(end, SERVER_NOW)).toBe(25 * 60);
    // Against the raw local clock it would read 2 minutes long.
    expect(secondsUntil(end, LOCAL_NOW)).toBe(27 * 60);
  });

  it("rounds a part second up and never goes below zero", () => {
    expect(secondsUntil(SERVER_NOW + 1_500, SERVER_NOW)).toBe(2);
    expect(secondsUntil(SERVER_NOW - 5_000, SERVER_NOW)).toBe(0);
  });

  it("hands Rust a re-armed session in this PC's clock", () => {
    const state = {
      isActive: true,
      originDeviceId: "dev1",
      startedAt: SERVER_NOW - 5 * MIN,
      endTime: SERVER_NOW + 20 * MIN,
      objective: "write",
    };
    expect(serverSessionToRearm(state, "dev1", "uid1", SERVER_NOW, OFFSET)).toEqual({
      startedAt: LOCAL_NOW - 5 * MIN,
      endTime: LOCAL_NOW + 20 * MIN,
      objective: "write",
      uid: "uid1",
    });
    // Judged by server time: ended on the server means not re-armed, even
    // though this PC's slow clock still has a minute to go.
    const ended = { ...state, endTime: SERVER_NOW - MIN };
    expect(serverSessionToRearm(ended, "dev1", "uid1", SERVER_NOW, OFFSET)).toBeNull();
  });
});

const proposed = buildStartState({
  id: "laptop-session",
  startedAt: SERVER_NOW,
  lengthMs: 25 * MIN,
  kind: "manual",
  objective: "essay",
  blockedUrls: ["youtube.com"],
  originDeviceId: "laptop",
});
const phoneSession = {
  isActive: true,
  guard: 2,
  v: 2,
  id: "phone-session",
  startedAt: SERVER_NOW - 10 * MIN,
  endTime: SERVER_NOW + 30 * MIN,
  objective: "revise",
  originDeviceId: "phone",
};

describe("start state (desktop-sync)", () => {
  it("is the 1.3.1 guarded session plus the shared fields, in server time", () => {
    expect(proposed).toEqual({
      isActive: true,
      guard: 2,
      v: 2,
      id: "laptop-session",
      startedAt: SERVER_NOW,
      endTime: SERVER_NOW + 25 * MIN,
      lengthMs: 25 * MIN,
      kind: "manual",
      objective: "essay",
      blockedUrls: ["youtube.com"],
      originDeviceId: "laptop",
    });
  });

  it("never asks for more than the rules allow", () => {
    const long = buildStartState({ ...proposed, lengthMs: 30 * 60 * MIN });
    expect(long.lengthMs).toBe(MAX_LENGTH_MS);
    expect(long.endTime - long.startedAt).toBe(MAX_LENGTH_MS);
  });

  it("makes ids the rules take", () => {
    expect(newSessionId(() => "x".repeat(80))).toHaveLength(64);
    expect(newSessionId()).toMatch(/^[0-9a-f-]{36}$/);
  });
});

describe("join or start (desktop-sync)", () => {
  it("starts when nothing is running", () => {
    expect(startTransactionUpdate(null, proposed, SERVER_NOW)).toBe(proposed);
    expect(startTransactionUpdate({ isActive: false, originDeviceId: "phone" }, proposed, SERVER_NOW)).toBe(proposed);
  });

  it("joins a session another device has running", () => {
    expect(startTransactionUpdate(phoneSession, proposed, SERVER_NOW)).toBeUndefined();
    expect(startOutcome(false, phoneSession, SERVER_NOW)).toEqual({
      kind: "join",
      session: {
        id: "phone-session",
        endTime: SERVER_NOW + 30 * MIN,
        startedAt: SERVER_NOW - 10 * MIN,
        objective: "revise",
        originDeviceId: "phone",
        scheduled: false,
        bailoutEnd: null,
        bailoutBy: null,
      },
    });
    // A schedule's session says so: it locks here, but it isn't focus time.
    const night = startOutcome(false, { ...phoneSession, kind: "scheduled" }, SERVER_NOW);
    expect(night.kind === "join" && night.session.scheduled).toBe(true);
  });

  it("judges 'running' by server time, not this PC's clock", () => {
    // Ended 1 minute ago on the server; this PC's slow clock (2 min behind)
    // would still call it running.
    const ended = { ...phoneSession, endTime: SERVER_NOW - MIN };
    expect(startTransactionUpdate(ended, proposed, SERVER_NOW)).toBe(proposed);
    expect(startTransactionUpdate(ended, proposed, LOCAL_NOW)).toBeUndefined();
  });

  it("replaces a session whose Bail out fuse has burned down", () => {
    const bailed = { ...phoneSession, bailoutEnd: SERVER_NOW - 1_000 };
    expect(startTransactionUpdate(bailed, proposed, SERVER_NOW)).toBe(proposed);
    // Still burning: the session is running, so it's joined.
    const burning = { ...phoneSession, bailoutEnd: SERVER_NOW + MIN, bailoutBy: "phone" };
    expect(startTransactionUpdate(burning, proposed, SERVER_NOW)).toBeUndefined();
    expect(liveSession(burning, SERVER_NOW)?.bailoutBy).toBe("phone");
  });

  it("ignores a session with no endTime (it could never end)", () => {
    expect(liveSession({ isActive: true, originDeviceId: "phone" }, SERVER_NOW)).toBeNull();
  });

  it("starts ours when the transaction committed", () => {
    expect(startOutcome(true, proposed, SERVER_NOW)).toEqual({ kind: "start" });
  });

  it("starts ours when the session it aborted for has ended since", () => {
    expect(startOutcome(false, { ...phoneSession, endTime: SERVER_NOW - 1 }, SERVER_NOW)).toEqual({ kind: "start" });
  });

  it("tells Rust whole minutes left, within what it arms", () => {
    expect(plannedMinutesLeft(SERVER_NOW + 30 * MIN, SERVER_NOW)).toBe(30);
    expect(plannedMinutesLeft(SERVER_NOW + 30 * MIN + 1, SERVER_NOW)).toBe(31);
    // A 10:30 pm to 7 am night lock: all of it. At most what the rules take.
    expect(plannedMinutesLeft(SERVER_NOW + 510 * MIN, SERVER_NOW)).toBe(510);
    expect(plannedMinutesLeft(SERVER_NOW + 2000 * MIN, SERVER_NOW)).toBe(1455);
    expect(plannedMinutesLeft(SERVER_NOW + 1_000, SERVER_NOW)).toBe(1);
  });
});

describe("waiting for the start transaction (desktop-sync)", () => {
  const now = () => SERVER_NOW;

  it("joins when the transaction aborts for a running session", async () => {
    const tx = Promise.resolve({ committed: false, value: phoneSession });
    const out = await decideStart(tx, { connected: true, waitMs: 1000, serverNow: now });
    expect(out.kind).toBe("join");
  });

  it("starts when it commits", async () => {
    const tx = Promise.resolve({ committed: true, value: proposed });
    expect(await decideStart(tx, { connected: true, waitMs: 1000, serverNow: now })).toEqual({ kind: "start" });
  });

  it("starts here at once offline, leaving the transaction to finish later", async () => {
    const never = new Promise<{ committed: boolean; value: unknown }>(() => {});
    expect(await decideStart(never, { connected: false, waitMs: 1000, serverNow: now })).toEqual({
      kind: "start",
      pending: true,
    });
  });

  it("starts here when the server doesn't answer in time", async () => {
    const never = new Promise<{ committed: boolean; value: unknown }>(() => {});
    expect(await decideStart(never, { connected: true, waitMs: 5, serverNow: now })).toEqual({
      kind: "start",
      pending: true,
    });
  });

  it("still starts here when the write is refused", async () => {
    const refused = Promise.reject(new Error("PERMISSION_DENIED"));
    expect(await decideStart(refused, { connected: true, waitMs: 1000, serverNow: now })).toEqual({
      kind: "start",
      pending: true,
    });
  });
});

describe("another device's session on this PC (desktop-sync)", () => {
  it("shows a session the phone has running, with its server-time end", () => {
    const view = remoteSessionView(phoneSession, "laptop", SERVER_NOW);
    expect(view?.originDeviceId).toBe("phone");
    expect(view?.endTime).toBe(SERVER_NOW + 30 * MIN);
    // The countdown runs on server time: 30 minutes, though this PC's clock
    // (2 minutes slow) would read 32.
    expect(secondsUntil(view!.endTime, SERVER_NOW)).toBe(30 * 60);
    expect(toLocalTime(view!.endTime, OFFSET)).toBe(LOCAL_NOW + 30 * MIN);
  });

  it("never shows this PC's own session as another device's", () => {
    expect(remoteSessionView({ ...phoneSession, originDeviceId: "laptop" }, "laptop", SERVER_NOW)).toBeNull();
  });

  it("shows nothing once it has ended, by server time, or burned its fuse", () => {
    expect(remoteSessionView({ ...phoneSession, endTime: SERVER_NOW - 1 }, "laptop", SERVER_NOW)).toBeNull();
    expect(remoteSessionView({ ...phoneSession, isActive: false }, "laptop", SERVER_NOW)).toBeNull();
    expect(remoteSessionView({ ...phoneSession, bailoutEnd: SERVER_NOW - 1 }, "laptop", SERVER_NOW)).toBeNull();
    expect(remoteSessionView(null, "laptop", SERVER_NOW)).toBeNull();
  });

  it("shows one from a device that wrote no originDeviceId (it isn't this PC's)", () => {
    const { originDeviceId: _drop, ...anon } = phoneSession;
    expect(remoteSessionView(anon, "laptop", SERVER_NOW)?.originDeviceId).toBeNull();
  });

  it("leaves a followed session's natural end to its own device, but clears after a fuse", () => {
    expect(followerShouldWriteEnd({ follower: false, voided: false })).toBe(true);
    expect(followerShouldWriteEnd({ follower: false, voided: true })).toBe(true);
    expect(followerShouldWriteEnd({ follower: true, voided: false })).toBe(false);
    expect(followerShouldWriteEnd({ follower: true, voided: true })).toBe(true);
  });
});

describe("one Bail out per account per day, across devices (desktop-sync)", () => {
  // Days in UTC here, so the test doesn't depend on the machine's zone.
  const dayOf = (ms: number) => new Date(ms).toISOString().slice(0, 10);
  const today = dayOf(SERVER_NOW);
  const yesterday = dayOf(SERVER_NOW - 24 * 60 * MIN);

  it("counts a fuse armed today on the running session, from any device", () => {
    const burning = { ...phoneSession, bailoutEnd: SERVER_NOW + 4 * MIN, bailoutBy: "phone" };
    expect(bailedOutTodayOnServer(burning, null, today, dayOf)).toBe(true);
    expect(bailedOutTodayOnServer(phoneSession, null, today, dayOf)).toBe(false);
  });

  it("counts a bailed-out history entry from today, from any device", () => {
    const history = {
      "session-1": { minutes: 25, status: "completed", timestamp: SERVER_NOW - 60 * MIN, device: "windows" },
      "phone-abc": { minutes: 0, bailedOut: true, timestamp: SERVER_NOW - 30 * MIN, device: "android" },
    };
    expect(bailedOutTodayOnServer(null, history, today, dayOf)).toBe(true);
    // A desktop 1.3.1 entry says it with status only.
    const old = { "session-2": { minutes: 0, status: "bailed-out", timestamp: SERVER_NOW - MIN } };
    expect(bailedOutTodayOnServer(null, old, today, dayOf)).toBe(true);
  });

  it("doesn't count yesterday's, completed sessions, or entries with no time", () => {
    const history = {
      a: { minutes: 0, bailedOut: true, timestamp: SERVER_NOW - 24 * 60 * MIN },
      b: { minutes: 25, status: "completed", timestamp: SERVER_NOW },
      c: { minutes: 0, bailedOut: true },
    };
    expect(dayOf(SERVER_NOW - 24 * 60 * MIN)).toBe(yesterday);
    expect(bailedOutTodayOnServer(null, history, today, dayOf)).toBe(false);
    expect(bailedOutTodayOnServer(null, null, today, dayOf)).toBe(false);
  });

  const view = (over: Partial<Parameters<typeof bailoutView>[0]>) =>
    bailoutView({
      rustDeadline: null,
      rustUsedToday: false,
      serverUsedToday: false,
      node: phoneSession,
      deviceId: "laptop",
      localNow: LOCAL_NOW,
      offsetMs: OFFSET,
      ...over,
    });

  it("is available when no device has bailed out today", () => {
    expect(view({})).toEqual({ kind: "available" });
  });

  it("is refused here once another device bailed out today", () => {
    expect(view({ serverUsedToday: true })).toEqual({ kind: "used-today" });
    expect(view({ rustUsedToday: true })).toEqual({ kind: "used-today" });
  });

  it("shows the fuse another device armed, by server time", () => {
    const node = { ...phoneSession, bailoutEnd: SERVER_NOW + 4 * MIN, bailoutBy: "phone" };
    expect(view({ node, serverUsedToday: true })).toEqual({ kind: "burning", endServer: SERVER_NOW + 4 * MIN, byOther: true, from: "unknown" });
  });

  it("shows this PC's own fuse from Rust, as its own", () => {
    const node = { ...phoneSession, originDeviceId: "laptop", bailoutEnd: SERVER_NOW + 5 * MIN, bailoutBy: "laptop" };
    expect(view({ node, rustDeadline: LOCAL_NOW + 5 * MIN, rustUsedToday: true })).toEqual({
      kind: "burning",
      endServer: SERVER_NOW + 5 * MIN,
      byOther: false,
    });
  });

  it("is used, not burning, once the fuse has burned down", () => {
    const node = { ...phoneSession, bailoutEnd: SERVER_NOW - 1_000, bailoutBy: "phone" };
    expect(view({ node, serverUsedToday: true, rustDeadline: LOCAL_NOW - 1_000 })).toEqual({ kind: "used-today" });
  });

  const rust = {
    focus_active: true,
    bailout_deadline: null,
    session_id: "phone-session",
    session_end_time: LOCAL_NOW + 30 * MIN,
  };
  const phoneFuse = { ...phoneSession, bailoutEnd: SERVER_NOW + 5 * MIN, bailoutBy: "phone" };

  it("starts this PC's fuse when the phone bails out of the session running here", () => {
    expect(shouldFollowFuse(phoneFuse, "laptop", SERVER_NOW, OFFSET, rust)).toBe(true);
    // This PC's own session, the phone bailing out of it: same id.
    const own = { ...phoneFuse, originDeviceId: "laptop" };
    expect(shouldFollowFuse(own, "laptop", SERVER_NOW, OFFSET, rust)).toBe(true);
  });

  it("matches by end time when either side has no id (1.3.1 sessions)", () => {
    const { id: _id, ...noId } = phoneFuse;
    expect(shouldFollowFuse(noId, "laptop", SERVER_NOW, OFFSET, rust)).toBe(true);
    expect(shouldFollowFuse(noId, "laptop", SERVER_NOW, OFFSET, { ...rust, session_end_time: LOCAL_NOW + 50 * MIN })).toBe(false);
  });

  it("never follows its own fuse, a different session, one already burning, or with nothing armed", () => {
    expect(shouldFollowFuse({ ...phoneFuse, bailoutBy: "laptop" }, "laptop", SERVER_NOW, OFFSET, rust)).toBe(false);
    expect(shouldFollowFuse(phoneFuse, "laptop", SERVER_NOW, OFFSET, { ...rust, session_id: "other" })).toBe(false);
    expect(shouldFollowFuse(phoneFuse, "laptop", SERVER_NOW, OFFSET, { ...rust, bailout_deadline: LOCAL_NOW + MIN })).toBe(false);
    expect(shouldFollowFuse(phoneFuse, "laptop", SERVER_NOW, OFFSET, { ...rust, focus_active: false })).toBe(false);
    expect(shouldFollowFuse(phoneFuse, "laptop", SERVER_NOW, OFFSET, null)).toBe(false);
    expect(shouldFollowFuse(phoneSession, "laptop", SERVER_NOW, OFFSET, rust)).toBe(false);
    // Burned down already: the session is over, nothing to follow.
    expect(shouldFollowFuse({ ...phoneFuse, bailoutEnd: SERVER_NOW - 1 }, "laptop", SERVER_NOW, OFFSET, rust)).toBe(false);
  });
});

describe("history entries (desktop-sync)", () => {
  it("are tagged windows, carry the session id, and use server time", () => {
    const e = historyEntry(
      { ended_at: LOCAL_NOW, minutes: 25, status: "completed", objective: "essay", session_id: "s-1" },
      OFFSET,
      "pc"
    );
    expect(e).toEqual({
      objective: "essay",
      minutes: 25,
      timestamp: SERVER_NOW,
      status: "completed",
      device: "windows",
      deviceId: "pc",
      kind: "manual",
      sessionId: "s-1",
    });
  });

  it("mark a bail-out, and leave sessionId out when unknown", () => {
    const e = historyEntry({ ended_at: LOCAL_NOW, minutes: 0, status: "bailed-out", objective: "", session_id: null }, 0, "pc");
    expect(e).toEqual({ objective: "", minutes: 0, timestamp: LOCAL_NOW, status: "bailed-out", bailedOut: true, device: "windows", deviceId: "pc", kind: "manual" });
  });
});
