import { describe, expect, it } from "vitest";
import {
  ONLINE_MS,
  devicesInSession,
  lockedMinutesOf,
  lockedNow,
  phoneState,
  phones,
  sessionSplit,
  weekSplit,
} from "./devices";

const NOW = 1_800_000_000_000;
const PC = "pc-1";

describe("phones", () => {
  it("not connected: no devices, only PCs, or an Android row that never reported in", () => {
    expect(phoneState(phones(null, NOW))).toBe("not-connected");
    expect(phoneState(phones({ [PC]: { kind: "windows", lastSeen: NOW } }, NOW))).toBe("not-connected");
    expect(phoneState(phones({ a: { kind: "android", name: "Pixel" } }, NOW))).toBe("not-connected");
    expect(phoneState(phones({ a: { kind: "android", lastSeen: 0 } }, NOW))).toBe("not-connected");
    expect(phoneState(phones({ a: { kind: "android", lastSeen: "now" } }, NOW))).toBe("not-connected");
  });

  it("online within 2 minutes of the server's now, 2:00 included; offline after", () => {
    expect(phoneState(phones({ a: { kind: "android", lastSeen: NOW - ONLINE_MS } }, NOW))).toBe("online");
    expect(phoneState(phones({ a: { kind: "android", lastSeen: NOW - ONLINE_MS - 1 } }, NOW))).toBe("offline");
  });

  it("a lastSeen in the future (clock skew) counts as now", () => {
    expect(phoneState(phones({ a: { kind: "android", lastSeen: NOW + 60_000 } }, NOW))).toBe("online");
  });

  it("platform android counts as well as kind android (Android's own reader takes both)", () => {
    expect(phones({ a: { platform: "android", lastSeen: NOW } }, NOW)).toHaveLength(1);
  });

  it("several phones: latest first; online if any is", () => {
    const list = phones(
      {
        old: { kind: "android", lastSeen: NOW - 10 * ONLINE_MS, name: "Old phone" },
        new: { kind: "android", lastSeen: NOW - 1_000, name: "  Pixel 8  " },
      },
      NOW
    );
    expect(list.map((p) => [p.id, p.name, p.state])).toEqual([
      ["new", "Pixel 8", "online"],
      ["old", "Old phone", "offline"],
    ]);
    expect(phoneState(list)).toBe("online");
  });
});

describe("lockedNow: locked only when the device's own row says so", () => {
  it("a row whose to is within 2 minutes", () => {
    expect(lockedNow({ ph: { lockedMinutes: 3, from: NOW - 4e5, to: NOW - 30_000 } }, "ph", NOW)).toBe(true);
  });
  it("a stale row, a bare number, or no row is not locked", () => {
    expect(lockedNow({ ph: { lockedMinutes: 3, from: 1, to: NOW - ONLINE_MS - 1 } }, "ph", NOW)).toBe(false);
    expect(lockedNow({ ph: 12 }, "ph", NOW)).toBe(false);
    expect(lockedNow({}, "ph", NOW)).toBe(false);
    expect(lockedNow(null, "ph", NOW)).toBe(false);
  });
});

describe("honest minutes (Android's HonestMinutes, seen from the PC)", () => {
  it("reads a number or { lockedMinutes }", () => {
    expect(lockedMinutesOf(12)).toBe(12);
    expect(lockedMinutesOf({ lockedMinutes: 7.9, from: 1, to: 2 })).toBe(7);
    expect(lockedMinutesOf({ lockedMinutes: -1 })).toBeNull();
    expect(lockedMinutesOf("12")).toBeNull();
  });

  it("no other device's row: all this PC only", () => {
    expect(sessionSplit(25, null, PC)).toEqual({ honest: 0, pcOnly: 25 });
    expect(sessionSplit(25, { [PC]: { lockedMinutes: 25 } }, PC)).toEqual({ honest: 0, pcOnly: 25 });
  });

  it("the smallest other total, capped at this PC's own", () => {
    expect(sessionSplit(25, { [PC]: 25, ph: 25 }, PC)).toEqual({ honest: 25, pcOnly: 0 });
    expect(sessionSplit(25, { [PC]: 25, ph: { lockedMinutes: 18 } }, PC)).toEqual({ honest: 18, pcOnly: 7 });
    expect(sessionSplit(20, { ph: 50 }, PC)).toEqual({ honest: 20, pcOnly: 0 });
    expect(sessionSplit(25, { ph: 25, tab: 10 }, PC)).toEqual({ honest: 10, pcOnly: 15 });
  });

  it("a phone row of 0 minutes counts (it was in the session, never locked)", () => {
    expect(sessionSplit(25, { ph: 0 }, PC)).toEqual({ honest: 0, pcOnly: 25 });
  });

  it("devices in a session: this PC plus each other with minutes above 0", () => {
    expect(devicesInSession(null, PC)).toBe(1);
    expect(devicesInSession({ [PC]: 25, ph: 25 }, PC)).toBe(2);
    expect(devicesInSession({ [PC]: 25, ph: 0, junk: "x" }, PC)).toBe(1);
  });

  it("a week adds up; a session without an id is this PC only", () => {
    const rows = { s1: { ph: 25 }, s2: { ph: { lockedMinutes: 10 } } };
    const week = weekSplit(
      [
        { minutes: 25, sessionId: "s1" },
        { minutes: 25, sessionId: "s2" },
        { minutes: 25, sessionId: null },
        { minutes: 25, sessionId: "s3" },
      ],
      rows,
      PC
    );
    expect(week).toEqual({ honest: 35, pcOnly: 65 });
  });
});
