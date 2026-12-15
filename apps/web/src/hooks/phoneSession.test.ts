import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { followerShouldWriteEnd, serverSessionToRearm } from "./sessionGuards";
import { idleSyncLine, mergedBlockedUrls } from "./followView";
import { COPY_TABLE, copyFor } from "../theme/copy";
import {
  bailoutLines,
  bailoutView,
  liveSession,
  plannedMinutesLeft,
  remoteSessionView,
  shouldFollowFuse,
  startOutcome,
  startTransactionUpdate,
  buildStartState,
  disarmClearPatch,
  toLocalTime,
} from "./sync";

/**
 * desktop-sync: a session the PHONE starts. Android writes sessionState with
 * guard 2, v 2, id, startedAt / endTime in server time, lengthMs, kind,
 * originDeviceId = the phone's id ("android-<random>", not a UUID from
 * deviceId.ts), blockedUrls = the phone's list, then config/focusActive.
 */
const MIN = 60_000;
const SERVER_NOW = 1_800_000_000_000;
const OFFSET = -90_000; // this laptop's clock is 90 s fast: server = local + offset
const LAPTOP = "0f8fad5b-d9cb-469f-a165-70867728950e";
const PHONE = "android-k3j9x2q7";
const phoneNode = (over: Record<string, unknown> = {}) => ({
  isActive: true,
  guard: 2,
  v: 2,
  id: "android-s-5f2a91",
  startedAt: SERVER_NOW - 5 * MIN,
  endTime: SERVER_NOW + 40 * MIN,
  lengthMs: 45 * MIN,
  kind: "manual",
  objective: "revise",
  originDeviceId: PHONE,
  blockedUrls: ["youtube.com", "instagram.com"],
  ...over,
});

describe("a session the phone starts (desktop-sync)", () => {
  it("is another device's live session here, whatever the shape of the phone's id", () => {
    const live = liveSession(phoneNode(), SERVER_NOW);
    expect(live).toMatchObject({ id: "android-s-5f2a91", originDeviceId: PHONE, endTime: SERVER_NOW + 40 * MIN });
    expect(remoteSessionView(phoneNode(), LAPTOP, SERVER_NOW)?.originDeviceId).toBe(PHONE);
  });

  it("is armed here to its server-time end, in this pc's clock, for the minutes it has left", () => {
    expect(toLocalTime(SERVER_NOW + 40 * MIN, OFFSET)).toBe(SERVER_NOW + 40 * MIN + 90_000);
    expect(plannedMinutesLeft(SERVER_NOW + 40 * MIN, SERVER_NOW)).toBe(40);
  });

  it("a start here joins it as a follower instead of writing over it", () => {
    const mine = buildStartState({
      id: "laptop-s-1",
      startedAt: SERVER_NOW,
      lengthMs: 25 * MIN,
      kind: "manual",
      objective: "",
      blockedUrls: [],
      originDeviceId: LAPTOP,
    });
    expect(startTransactionUpdate(phoneNode(), mine, SERVER_NOW)).toBeUndefined();
    const outcome = startOutcome(false, phoneNode(), SERVER_NOW);
    expect(outcome.kind).toBe("join");
    if (outcome.kind === "join") expect(outcome.session.originDeviceId !== LAPTOP).toBe(true); // follower
  });

  it("this pc never re-arms it as its own, and doesn't write its end or history", () => {
    expect(serverSessionToRearm(phoneNode(), LAPTOP, "uid1", SERVER_NOW)).toBeNull();
    expect(followerShouldWriteEnd({ follower: true, voided: false })).toBe(false);
  });

  it("this pc's list is added to the phone's blockedUrls, keeping the phone's", () => {
    expect(mergedBlockedUrls(phoneNode().blockedUrls, ["youtube.com", "discord.exe"])).toEqual([
      "youtube.com",
      "instagram.com",
      "discord.exe",
    ]);
  });

  it("the phone's Bail out starts the fuse here, and is shown as the other device's", () => {
    const node = phoneNode({ bailoutEnd: SERVER_NOW + 5 * MIN, bailoutBy: PHONE });
    const rust = { focus_active: true, bailout_deadline: null, session_id: "android-s-5f2a91", session_end_time: toLocalTime(SERVER_NOW + 40 * MIN, OFFSET) };
    expect(shouldFollowFuse(node, LAPTOP, SERVER_NOW, OFFSET, rust)).toBe(true);
    const view = bailoutView({ rustDeadline: null, rustUsedToday: false, serverUsedToday: false, node, deviceId: LAPTOP, localNow: SERVER_NOW - OFFSET, offsetMs: OFFSET });
    expect(view).toMatchObject({ kind: "burning", byOther: true });
  });

  it("idle here (the latch), the dashboard says it's paused", () => {
    expect(idleSyncLine(remoteSessionView(phoneNode(), LAPTOP, SERVER_NOW), true, SERVER_NOW)?.key).toBe("sync.latchPaused");
  });

  it("nothing checks a device id's format", () => {
    for (const f of ["./sync.ts", "./useFocusSession.ts", "./sessionGuards.ts", "./followView.ts"]) {
      const src = readFileSync(new URL(f, import.meta.url), "utf8");
      expect(src).not.toMatch(/\[0-9a-f\]\{8\}|uuid.*test\(|isUuid/i);
    }
  });
});

describe("disarm recovery clears an ended phone session with this pc's id", () => {
  // The phone skips a sessionState write whose originDeviceId is its own: that's
  // the echo of its own write. Recovery's stop must not look like one.
  const phoneSeesOwnEcho = (node: { originDeviceId?: unknown }) => node.originDeviceId === PHONE;

  it("the patch stamps this pc's id, so the phone takes the stop as another device's", () => {
    const ended = { ...phoneNode({ endTime: SERVER_NOW - MIN }), ...disarmClearPatch(LAPTOP) };
    expect(ended.isActive).toBe(false);
    expect(ended.originDeviceId).toBe(LAPTOP);
    expect(phoneSeesOwnEcho(ended)).toBe(false);
    // A patch, not the whole node: the session's other fields survive.
    expect(ended).toMatchObject({ id: "android-s-5f2a91", objective: "revise", blockedUrls: ["youtube.com", "instagram.com"] });
  });

  it("the patch says endReason \"disarmed\", which the phone reads as stopped elsewhere", () => {
    // Android 0.5 SharedSession.stoppedElsewhere: !isActive && (endReason == null
    // || endReason == "disarmed") && serverNow < end. "completed" or
    // "bailed-out" would read as a real end instead.
    const stoppedElsewhere = (n: { isActive?: unknown; endReason?: unknown; endTime?: unknown }, now: number) =>
      n.isActive !== true && (n.endReason == null || n.endReason === "disarmed") && now < (n.endTime as number);
    const patch = disarmClearPatch(LAPTOP);
    expect(patch).toEqual({ isActive: false, originDeviceId: LAPTOP, endReason: "disarmed" });
    const stopped = { ...phoneNode({ endTime: SERVER_NOW + 30 * MIN }), ...patch };
    expect(stoppedElsewhere(stopped, SERVER_NOW)).toBe(true);
    expect(stoppedElsewhere({ ...stopped, endReason: "completed" }, SERVER_NOW)).toBe(false);
    // Fits the live rules' endReason bound (a string of 32 or fewer).
    expect(patch.endReason.length).toBeLessThanOrEqual(32);
  });

  it("the old isActive-only patch is what the phone ignored", () => {
    const before = { ...phoneNode({ endTime: SERVER_NOW - MIN }), isActive: false };
    expect(phoneSeesOwnEcho(before)).toBe(true);
  });

  it("useDisarmRecovery writes that patch, with the id it checked the session against", () => {
    const src = readFileSync(new URL("./useDisarmRecovery.ts", import.meta.url), "utf8").replace(/\r\n/g, "\n");
    expect(src).toContain("update(ref(db, `users/${userId}/sessionState`), disarmClearPatch(deviceId))");
    expect(src).toContain("remoteSessionView(node, deviceId, serverNow())");
    expect(src).not.toMatch(/sessionState`\), \{ isActive: false \}/);
  });
});

describe("the phone's bail-out fuse, shown here (1.3.3)", () => {
  // The phone shares a fuse as {bailoutEnd: server now + 5 min, bailoutBy: its id}
  // on the running session (SessionSync.flushFuses on sync-0.5). This PC reads it.
  const FUSE_END = SERVER_NOW + 4 * MIN + 12_000; // 4:12 to go
  const fused = phoneNode({ bailoutEnd: FUSE_END, bailoutBy: PHONE });
  const localNow = SERVER_NOW - OFFSET;
  const view = (over: Partial<Parameters<typeof bailoutView>[0]> = {}) =>
    bailoutView({ rustDeadline: null, rustUsedToday: false, serverUsedToday: true, node: fused, deviceId: LAPTOP, localNow, offsetMs: OFFSET, ...over });
  const shown = (v: ReturnType<typeof bailoutView>, theme: keyof typeof COPY_TABLE = "operator") => {
    const remaining = v.kind === "burning" ? clock(toLocalTime(v.endServer, OFFSET) - localNow) : "";
    return bailoutLines(v, remaining).map((l) => copyFor(theme, l.key, l.vars));
  };
  // BailOut.tsx's clock(), copied: mm:ss rounded up, never below 0:00.
  const clock = (ms: number) => {
    const t = Math.max(0, Math.ceil(ms / 1000));
    return `${Math.floor(t / 60)}:${String(t % 60).padStart(2, "0")}`;
  };

  it('says "Break started on your phone · 4:12 left", in every theme', () => {
    expect(view()).toEqual({ kind: "burning", endServer: FUSE_END, byOther: true, from: "phone" });
    for (const theme of Object.keys(COPY_TABLE) as (keyof typeof COPY_TABLE)[]) {
      expect(shown(view(), theme)[0]).toBe("Break started on your phone · 4:12 left");
    }
  });

  it("still names the phone once this PC's own fuse follows it (Rust's deadline)", () => {
    const v = view({ rustDeadline: localNow + 5 * MIN, rustUsedToday: true });
    expect(v).toMatchObject({ kind: "burning", byOther: true, from: "phone" });
    expect(shown(v)[0]).toBe("Break started on your phone · 5:00 left");
  });

  it("says today's bail-out is used, and offers no hold button, while the phone's fuse runs", () => {
    // Even before the history or Rust say so: the burning fuse alone.
    const lines = shown(view({ serverUsedToday: false }));
    expect(lines).toEqual([
      "Break started on your phone · 4:12 left",
      "Blocking continues until then. This can't be cancelled.",
      "You've used today's break.",
    ]);
    // BailOut renders the hold button only when there are no lines.
    const src = readFileSync(new URL("../components/BailOut.tsx", import.meta.url), "utf8");
    expect(src).toMatch(/const lines = bailoutLines\(view, remaining\);\s*if \(lines\.length > 0\)/);
    expect(src.indexOf("<HoldButton")).toBeGreaterThan(src.indexOf("if (lines.length > 0)"));
  });

  it("is reading only: the session stays live, so enforced, until the fuse burns down", () => {
    expect(liveSession(fused, FUSE_END - 1)).not.toBeNull();
    expect(liveSession(fused, FUSE_END)).toBeNull();
    // BailOut writes only this PC's own fuse, from the hold button.
    const src = readFileSync(new URL("../components/BailOut.tsx", import.meta.url), "utf8");
    expect(src.match(/update\(/g)?.length).toBe(2); // writeBailoutEnd and its one retry
    // One call, from the hold; its only argument is the 1.4 ride-it-out ask.
    expect(src.match(/invoke<BailoutResult>\("arm_bailout"/g)?.length).toBe(1);
    expect(src).toMatch(/invoke<BailoutResult>\("arm_bailout", quiet \? \{ rideOut: true \} : \{\}\)/);
  });

  it("another PC's or an unknown device's fuse is not called a phone", () => {
    const other = phoneNode({ bailoutEnd: FUSE_END, bailoutBy: "desktop-x" });
    expect(shown(view({ node: other }))[0]).toBe("Break started on your other device · 4:12 left");
    const legacy = phoneNode({ bailoutEnd: FUSE_END });
    expect(shown(view({ node: legacy }))[0]).toBe("Break started on your other device · 4:12 left");
  });

  it("this PC's own fuse keeps its own wording, and no used-today line", () => {
    const mine = phoneNode({ originDeviceId: LAPTOP, bailoutEnd: FUSE_END, bailoutBy: LAPTOP });
    expect(shown(view({ node: mine, rustDeadline: localNow + 4 * MIN + 12_000, rustUsedToday: true }))).toEqual([
      "Taking a break · 4:12 left",
      "Blocking continues until then. This can't be cancelled.",
    ]);
  });
});
