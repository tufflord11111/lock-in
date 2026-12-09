import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { idleSyncLine, laptopLockCap, mergedBlockedUrls } from "./followView";
import { RUST_MAX_MINUTES, plannedMinutesLeft, type LiveSession } from "./sync";
import { copyFor } from "../theme/copy";

const NOW = 1_800_000_000_000;
const MIN = 60_000;
const remote = (over: Partial<LiveSession> = {}): LiveSession => ({
  id: "s1",
  endTime: NOW + 30 * MIN,
  startedAt: NOW - 5 * MIN,
  objective: "",
  originDeviceId: "phone",
  bailoutEnd: null,
  bailoutBy: null,
  ...over,
});
const dashboard = readFileSync(new URL("../screens/Dashboard.tsx", import.meta.url), "utf8").replace(/\r\n/g, "\n");

describe("the disarm latch line (desktop-sync)", () => {
  it("shows while the latch is set and another device's session runs", () => {
    expect(idleSyncLine(remote(), true, NOW)).toEqual({ key: "sync.latchPaused", endServer: NOW + 30 * MIN });
  });

  it("isn't shown once that session is over, or with none running", () => {
    expect(idleSyncLine(remote({ endTime: NOW }), true, NOW)).toBeNull();
    expect(idleSyncLine(null, true, NOW)).toBeNull();
  });

  it("without the latch (or with Rust unreadable) it's the plain line instead", () => {
    expect(idleSyncLine(remote(), false, NOW)?.key).toBe("sync.notHere");
    expect(idleSyncLine(remote(), null, NOW)?.key).toBe("sync.notHere");
  });

  it("says what is paused, until when, and how it lifts", () => {
    const line = copyFor("operator", "sync.latchPaused", { time: "14:00" }) ?? "";
    expect(line).toBe(line.toLowerCase());
    expect(line).toContain("14:00");
    expect(line).toMatch(/paused/);
    expect(line).toMatch(/start a session here/);
  });

  it("the idle dashboard reads the latch from Rust and shows the line idleSyncLine picks", () => {
    expect(dashboard).toContain("idleSyncLine(remoteSession, disarmLatch, serverNow(), cappedId)");
    expect(dashboard).toContain('invoke<{ disarm_latch?: boolean; capped_session_id?: string | null }>("get_enforcer_state")');
  });
});

describe("a followed session longer than the laptop's 240-minute lock (desktop-sync)", () => {
  // Rust caps a session at now + plannedMinutes, and plannedMinutes is at most 240.
  const rustEnd = (sessionEnd: number) => NOW + plannedMinutesLeft(sessionEnd, NOW) * MIN;
  const hook = readFileSync(new URL("./useFocusSession.ts", import.meta.url), "utf8").replace(/\r\n/g, "\n");

  it("says when the laptop lock ends for a 6-hour session from the phone", () => {
    const sessionEnd = NOW + 360 * MIN;
    expect(RUST_MAX_MINUTES).toBe(240);
    expect(laptopLockCap(true, sessionEnd, rustEnd(sessionEnd))).toBe(NOW + 240 * MIN);
  });

  it("says nothing extra when the session ends here at the same time", () => {
    const sessionEnd = NOW + 90 * MIN;
    expect(laptopLockCap(true, sessionEnd, rustEnd(sessionEnd))).toBeNull();
    // Rounding up to whole minutes doesn't count as capped.
    expect(laptopLockCap(true, NOW + 30 * MIN + 1_000, NOW + 30 * MIN)).toBeNull();
    // Exactly 240 minutes: within the cap.
    expect(laptopLockCap(true, NOW + 240 * MIN, rustEnd(NOW + 240 * MIN))).toBeNull();
  });

  it("only for a followed session, and only once both ends are known", () => {
    expect(laptopLockCap(false, NOW + 360 * MIN, NOW + 240 * MIN)).toBeNull();
    expect(laptopLockCap(true, undefined, NOW + 240 * MIN)).toBeNull();
    expect(laptopLockCap(true, NOW + 360 * MIN, null)).toBeNull();
  });

  it("the line names the laptop lock's end and the session's", () => {
    const line = copyFor("operator", "sync.lockCapped", { time: "14:00", end: "16:00" }) ?? "";
    expect(line).toBe(line.toLowerCase());
    expect(line).toContain("laptop lock ends at 14:00");
    expect(line).toContain("16:00");
  });

  it("the joined countdown runs to Rust's deadline, as the mirror's does", () => {
    const join = hook.slice(hook.indexOf('if (outcome.kind === "join")'), hook.indexOf("// Start here."));
    expect(join).toContain("toServerTime(rust.session_end_time, serverOffset())");
    expect(hook).toContain("setLockEnd(endServer);");
    expect(dashboard).toContain("laptopLockCap(following, remoteSession?.endTime, lockEnd)");
    expect(dashboard).toContain('t("sync.lockCapped"');
  });
});

describe("a joined session blocks this pc's full list (desktop-sync)", () => {
  const hook = readFileSync(new URL("./useFocusSession.ts", import.meta.url), "utf8").replace(/\r\n/g, "\n");
  // What a start here writes: the session sites, then the apps (useFocusSession's masterBlockList).
  const laptop = ["youtube.com", "reddit.com", "discord.exe", "steam.exe"];

  it("adds this pc's sites and apps to the phone's session, keeping the phone's", () => {
    expect(mergedBlockedUrls(["youtube.com", "chess.com"], laptop)).toEqual([
      "youtube.com",
      "chess.com",
      "reddit.com",
      "discord.exe",
      "steam.exe",
    ]);
  });

  it("over a session with no list (Firebase drops an empty array)", () => {
    expect(mergedBlockedUrls(null, laptop)).toEqual(laptop);
    expect(mergedBlockedUrls({ 0: "x.com" }, ["y.com"])).toEqual(["x.com", "y.com"]);
  });

  it("writes nothing when the session has it all already, so the mirror's echo stops there", () => {
    expect(mergedBlockedUrls([...laptop, "chess.com"], laptop)).toBeUndefined();
    expect(mergedBlockedUrls(["a.com"], [])).toBeUndefined();
  });

  it("the start join adds the same list a start here writes; the mirror adds sites and apps", () => {
    const join = hook.slice(hook.indexOf('if (outcome.kind === "join")'), hook.indexOf("// Start here."));
    expect(join).toContain("addBlockListToSession(masterBlockList);");
    // Rust gets this pc's apps and the start's site options, as a local start does.
    expect(hook).toMatch(/const armHere = [\s\S]*?blockedList: exeList,[\s\S]*?blocksSites: options\.blocksSites === true/);
    // The mirror adds it once Rust says it is following the session here (not when the latch refused it).
    const mirror = hook.slice(hook.indexOf("fromRemote: true,"), hook.indexOf("remote session mirror failed"));
    const follows = mirror.indexOf("!rust.session_follower");
    const adds = mirror.indexOf("addBlockListRef.current([...blockedWebsitesRef.current, ...blockedAppsRef.current]);");
    expect(follows).toBeGreaterThan(0);
    expect(adds).toBeGreaterThan(follows);
    expect(hook).toContain("runTransaction(ref(db, `users/${userId}/sessionState/blockedUrls`), (cur) => mergedBlockedUrls(cur, list))");
  });
});

describe("a session whose laptop lock ended at the cap (desktop-sync)", () => {
  it("says the lock for it is over, and stays so for that session only", () => {
    expect(idleSyncLine(remote({ id: "phone-s1" }), false, NOW, "phone-s1")?.key).toBe("sync.capped");
    expect(idleSyncLine(remote({ id: "phone-s2" }), false, NOW, "phone-s1")?.key).toBe("sync.notHere");
    expect(idleSyncLine(remote({ id: null }), false, NOW, null)?.key).toBe("sync.notHere");
    // The latch line wins: it's what a start here would change.
    expect(idleSyncLine(remote({ id: "phone-s1" }), true, NOW, "phone-s1")?.key).toBe("sync.latchPaused");
  });

  it("the line is lowercase and names the limit", () => {
    const line = copyFor("operator", "sync.capped", { time: "16:00" }) ?? "";
    expect(line).toBe(line.toLowerCase());
    expect(line).toContain("240-minute limit");
  });
});
