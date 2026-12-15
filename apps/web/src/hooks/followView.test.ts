import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { idleSyncLine, mergedBlockedUrls } from "./followView";
import { MAX_FOLLOWED_MINUTES, countdown, plannedMinutesLeft, type LiveSession } from "./sync";
import { copyFor } from "../theme/copy";

const NOW = 1_800_000_000_000;
const MIN = 60_000;
const remote = (over: Partial<LiveSession> = {}): LiveSession => ({
  id: "s1",
  endTime: NOW + 30 * MIN,
  startedAt: NOW - 5 * MIN,
  objective: "",
  originDeviceId: "phone",
  scheduled: false,
  bailoutEnd: null,
  bailoutBy: null,
  ...over,
});
const dashboard = readFileSync(new URL("../screens/Dashboard.tsx", import.meta.url), "utf8").replace(/\r\n/g, "\n");

describe("\"started on your other device\" after a restart", () => {
  const hook = readFileSync(new URL("./useFocusSession.ts", import.meta.url), "utf8").replace(/\r\n/g, "\n");

  it("a restored session is another device's only if Rust kept it as one", () => {
    const adopt = hook.slice(hook.indexOf("adopting restored session from Rust"));
    expect(adopt.slice(0, adopt.indexOf("startCountdown()"))).toContain("setFollowing(s.session_follower === true);");
  });

  it("the account's copy of this PC's own session is dropped before it can be followed", () => {
    const mirror = hook.slice(hook.indexOf("const onNode = "));
    const own = mirror.indexOf("if (data.originDeviceId === deviceId) return;");
    expect(own).toBeGreaterThan(-1);
    expect(own).toBeLessThan(mirror.indexOf("follower: true"));
  });

  it("the dashboard says it only while following", () => {
    expect(dashboard.match(/sync\.following/g)).toHaveLength(1);
    expect(dashboard).toMatch(/\{following && \(\s*<p[^>]*>\s*\{t\("sync\.following"\)\}/);
  });
});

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
    expect(dashboard).toContain("idleSyncLine(remoteSession, disarmLatch, serverNow(), followGate)");
    expect(dashboard).toContain('invoke<{ disarm_latch?: boolean }>("get_enforcer_state")');
  });
});

describe("a followed session locks this pc to its real end (phase 4)", () => {
  const hook = readFileSync(new URL("./useFocusSession.ts", import.meta.url), "utf8").replace(/\r\n/g, "\n");
  const rust = readFileSync(new URL("../../../desktop/src-tauri/src/integrity.rs", import.meta.url), "utf8");

  it("a 10:30 pm to 7 am night lock: Rust is asked for all 510 minutes, and allows them", () => {
    expect(plannedMinutesLeft(NOW + 510 * MIN, NOW)).toBe(510);
    expect(MAX_FOLLOWED_MINUTES).toBe(24 * 60 + 15);
    expect(rust).toContain("MAX_FOLLOWED_MINUTES: u64 = 24 * 60 + 15;");
  });

  it("the joined countdown runs to Rust's deadline, as the mirror's does", () => {
    const join = hook.slice(hook.indexOf('if (outcome.kind === "join")'), hook.indexOf("// Start here."));
    expect(join).toContain("toServerTime(rust.session_end_time, serverOffset())");
    expect(hook).toContain("endTimeRef.current = endServer;");
  });

  it("nothing says the lock ends early any more", () => {
    expect(dashboard + hook).not.toMatch(/lockCapped|240/);
  });

  it("the countdown has hours once it is long", () => {
    expect(countdown(1523)).toBe("25:23");
    expect(countdown(90 * 60)).toBe("90:00");
    expect(countdown(510 * 60)).toBe("8:30:00");
    expect(countdown(-3)).toBe("00:00");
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

describe("without Pro this pc doesn't follow another device's session (SYNC_SPEC 8)", () => {
  const hook = readFileSync(new URL("./useFocusSession.ts", import.meta.url), "utf8").replace(/\r\n/g, "\n");
  const app = readFileSync(new URL("../App.tsx", import.meta.url), "utf8").replace(/\r\n/g, "\n");
  const mirror = hook.slice(hook.indexOf("const onNode ="), hook.indexOf("let last: unknown"));

  it("only an open gate arms one; the gate is asked before Rust is, and never about a stop", () => {
    const gate = mirror.indexOf("if (remoteActive && !mayFollowRef.current)");
    expect(gate).toBeGreaterThan(-1);
    expect(mirror.indexOf('invoke("update_enforcement"')).toBeGreaterThan(gate);
    expect(mirror.match(/mayFollowRef\.current/g)).toHaveLength(1);
    expect(app).toMatch(/billing\.gate === "open"\n {2}\);/);
  });

  it("it is still shown, its break is still followed, and the session running here isn't touched", () => {
    const gate = mirror.indexOf("!mayFollowRef.current");
    expect(mirror.indexOf("setRemoteSession(")).toBeLessThan(gate);
    expect(mirror.indexOf("followRemoteFuse(data)")).toBeLessThan(gate);
    expect(hook.match(/mayFollowRef\.current/g)!.length).toBe(2); // set, and asked once
  });

  it("once Pro is on, a session still running is joined, arm-only", () => {
    expect(hook).toContain("if (seenInitialPayload && !isActiveRef.current) onNode(last, true);");
    expect(hook).toContain('if (mayFollow) followNowRef.current?.();');
  });

  it("the dashboard says why, plainly", () => {
    expect(idleSyncLine(remote(), true, NOW, "paywall")?.key).toBe("sync.needsPro");
    expect(idleSyncLine(remote(), false, NOW, "checking")?.key).toBe("sync.notHere");
    const line = copyFor("operator", "sync.needsPro", { time: "14:00" }) ?? "";
    expect(line).toContain("14:00");
    expect(line).toContain("doesn't follow it");
  });
});
