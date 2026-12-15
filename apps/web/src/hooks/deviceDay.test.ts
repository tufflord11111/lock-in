import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { minutesTodayOf, ownDailyReset } from "./deviceDay";

const dayOf = (ms: number) => new Date(ms).toISOString().slice(0, 10);
const NOW = Date.UTC(2026, 11, 3, 12);
const TODAY = dayOf(NOW);
const src = readFileSync(new URL("./useOmniSync.ts", import.meta.url), "utf8").replace(/\r\n/g, "\n");

describe("daily reset touches only this device (desktop-sync)", () => {
  it("resets this device's own counter on a new day, and not twice", () => {
    expect(ownDailyReset({ minutesToday: 40, minutesDate: "2026-12-02" }, TODAY)).toEqual({ minutesToday: 0, minutesDate: TODAY });
    expect(ownDailyReset(null, TODAY)).toEqual({ minutesToday: 0, minutesDate: TODAY });
    expect(ownDailyReset({ minutesToday: 5, minutesDate: TODAY }, TODAY)).toBeNull();
  });

  it("writes only users/$uid/devices/{this device}, never the devices node", () => {
    const reset = src.slice(src.indexOf("const checkDailyReset"), src.indexOf("// 3. Heartbeat"));
    expect(reset).toContain("ref(db, `users/${userId}/devices/${deviceId}`)");
    expect(reset).toContain("await update(ownRef, reset);");
    expect(reset).not.toMatch(/\bset\(/);
    expect(reset).not.toContain("users/${userId}/devices`");
    expect(src).not.toMatch(/set\(devicesRef, null\)/);
  });

  it("leaves the phone's entry and FCM token alone (the reset is a field update of this one entry)", () => {
    const phone = { name: "Pixel", platform: "android", fcmToken: "t", minutesToday: 12, minutesDate: "2026-12-02" };
    const update = ownDailyReset({ minutesToday: 3, minutesDate: "2026-12-02" }, TODAY)!;
    expect(Object.keys(update).sort()).toEqual(["minutesDate", "minutesToday"]);
    // Yesterday's phone minutes simply don't count today.
    expect(minutesTodayOf(phone, TODAY, dayOf)).toBe(0);
  });
});

describe("minutes today across devices", () => {
  it("counts an entry only for its own day", () => {
    expect(minutesTodayOf({ minutesToday: 25, minutesDate: TODAY }, TODAY, dayOf)).toBe(25);
    expect(minutesTodayOf({ minutesToday: 25, minutesDate: "2026-12-02" }, TODAY, dayOf)).toBe(0);
  });

  it("counts an older build's entry (no minutesDate) only if it synced today", () => {
    expect(minutesTodayOf({ minutesToday: 9, lastSync: NOW }, TODAY, dayOf)).toBe(9);
    expect(minutesTodayOf({ minutesToday: 9, lastSync: NOW - 24 * 3_600_000 }, TODAY, dayOf)).toBe(0);
    expect(minutesTodayOf({ minutesToday: 9 }, TODAY, dayOf)).toBe(0);
    expect(minutesTodayOf(null, TODAY, dayOf)).toBe(0);
  });
});
