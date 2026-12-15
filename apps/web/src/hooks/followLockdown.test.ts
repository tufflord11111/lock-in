import { readFileSync } from "node:fs";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { FollowLockdownNotice } from "../components/FollowLockdownNotice";
import { FOLLOW_LOCKDOWN_MS, browserList, countdownLeft, followLockdownStep, type FollowRust } from "./followLockdown";

const followed: FollowRust = { focus_active: true, session_remote_armed: true, browser_lockdown: false, session_blocks_sites: false };
const browsers = { listening: true, closable: ["Firefox"] };
const read = (p: string) => readFileSync(new URL(p, import.meta.url), "utf8").replace(/\r\n/g, "\n");

describe("browser lockdown for a followed session (desktop-sync)", () => {
  it("warns first when a browser would close now", () => {
    expect(followLockdownStep(followed, 8, browsers)).toBe("countdown");
  });

  it("locks down at once when nothing would close now", () => {
    expect(followLockdownStep(followed, 8, { listening: true, closable: [] })).toBe("lock-now");
  });

  it("only for a session the mirror armed, and only once", () => {
    expect(followLockdownStep({ ...followed, session_remote_armed: false }, 8, browsers)).toBe("none");
    expect(followLockdownStep({ ...followed, browser_lockdown: true }, 8, browsers)).toBe("none");
    expect(followLockdownStep({ ...followed, session_blocks_sites: true }, 8, browsers)).toBe("none");
    expect(followLockdownStep({ ...followed, focus_active: false }, 8, browsers)).toBe("none");
    expect(followLockdownStep(null, 8, browsers)).toBe("none");
  });

  it("not when this pc's list blocks no sites, or browsers can't be checked (apps only, as at a local start)", () => {
    expect(followLockdownStep(followed, 0, browsers)).toBe("none");
    expect(followLockdownStep(followed, 8, { listening: false, closable: ["Firefox"] })).toBe("none");
    expect(followLockdownStep(followed, 8, null)).toBe("none");
  });
});

describe("the 30-second countdown", () => {
  const start = 1_800_000_000_000;
  it("counts 30 seconds down to zero, and no further", () => {
    expect(FOLLOW_LOCKDOWN_MS).toBe(30_000);
    expect(countdownLeft(start, start)).toBe(30);
    expect(countdownLeft(start, start + 400)).toBe(30);
    expect(countdownLeft(start, start + 1_000)).toBe(29);
    expect(countdownLeft(start, start + 29_001)).toBe(1);
    expect(countdownLeft(start, start + 30_000)).toBe(0);
    expect(countdownLeft(start, start + 90_000)).toBe(0);
  });

  it("the notice shows the seconds left, the browsers, and close now", () => {
    const html = renderToStaticMarkup(
      createElement(FollowLockdownNotice, { closable: ["Firefox", "Opera"], startedAt: Date.now(), onLockDown: () => {} })
    );
    expect(html).toContain("closing browsers in 30s");
    expect(html).toContain("Firefox and Opera");
    expect(html).toContain("close now");
    expect(html).toContain("10\n          second warning".replace(/\n\s+/, " "));
    expect(html).not.toMatch(/not now|leave them open/i);
  });

  it("at zero or on close now it locks down once", () => {
    const src = read("../components/FollowLockdownNotice.tsx");
    expect(src).toContain("if (left === 0) lockDown();");
    expect(src).toContain("<button onClick={lockDown}");
    expect(src).toMatch(/if \(fired\.current\) return;\s+fired\.current = true;\s+onLockDown\(\);/);
  });

  it("lists browsers as the start dialog does", () => {
    expect(browserList(["Chrome"])).toBe("Chrome");
    expect(browserList(["Chrome", "Edge", "Firefox"])).toBe("Chrome, Edge and Firefox");
  });
});

describe("wiring", () => {
  it("the app asks Rust, then shows the countdown or locks down, once per session", () => {
    const app = read("../App.tsx");
    expect(app).toContain('followLockdownStep(rust, sessionSites.length, status)');
    expect(app).toContain('invoke<boolean>("follow_lockdown")');
    expect(app).toContain("followLockdownFor.current = rust.session_end_time;");
    expect(app).toContain("onLockDown={lockDownFollowed}");
  });

  it("the mirror arms without lockdown; the local start's path is unchanged", () => {
    const hook = read("./useFocusSession.ts");
    const mirror = hook.slice(hook.indexOf("invoke(\"update_enforcement\", {\n          isActive: remoteActive"), hook.indexOf("remote session mirror failed"));
    expect(mirror).toContain("fromRemote: true");
    expect(mirror).not.toMatch(/lockdown|blocksSites/);
    const app = read("../App.tsx");
    expect(app).toContain('startSession(minutes, label, { lockdown: true, blocksSites: true });');
  });
});
