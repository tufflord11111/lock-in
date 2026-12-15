import { readFileSync } from "node:fs";
import { describe, expect, it, vi } from "vitest";

const updateMock = vi.fn((_r: unknown, _v: unknown) => Promise.resolve());
vi.mock("@lock-in/firebase", () => ({ db: {} }));
vi.mock("firebase/database", async (orig) => ({
  ...(await orig<typeof import("firebase/database")>()),
  ref: (_db: unknown, path: string) => ({ path }),
  update: (r: unknown, v: unknown) => updateMock(r, v),
}));

const { deviceDisplayName, heartbeatFields, heartbeatKind, touchDevice } = await import("./deviceHeartbeat");
const { ownDailyReset } = await import("./deviceDay");
const src = (p: string) => readFileSync(new URL(p, import.meta.url), "utf8").replace(/\r\n/g, "\n");

describe("device heartbeat: lastSeen and kind (honest minutes)", () => {
  it("is the server's time, never this PC's clock", () => {
    expect(heartbeatFields("windows")).toEqual({ lastSeen: { ".sv": "timestamp" }, kind: "windows" });
  });

  it('the Tauri app is "windows", a plain browser "web"', () => {
    expect(heartbeatKind({ __TAURI_INTERNALS__: {} })).toBe("windows");
    expect(heartbeatKind({})).toBe("web");
    expect(heartbeatKind(undefined)).toBe("web");
  });

  it('the PC is listed as "Windows Desktop" (Tauri v2), a browser as "Web Browser"', () => {
    expect(deviceDisplayName({ __TAURI_INTERNALS__: {} })).toBe("Windows Desktop");
    // Tauri v1's marker alone is not the v2 app.
    expect(deviceDisplayName({ __TAURI_IPC__: () => {} })).toBe("Web Browser");
    expect(deviceDisplayName({})).toBe("Web Browser");
    const omni = src("./useOmniSync.ts");
    expect(omni).toContain("const deviceName = useMemo(() => deviceDisplayName(), []);");
    expect(omni).not.toContain("__TAURI_IPC__");
  });

  it("writes only lastSeen and kind on this device's own entry, signed in only", () => {
    updateMock.mockClear();
    touchDevice(undefined, "dev-1");
    expect(updateMock).not.toHaveBeenCalled();
    touchDevice("u1", "dev-1");
    expect(updateMock).toHaveBeenCalledWith({ path: "users/u1/devices/dev-1" }, { lastSeen: { ".sv": "timestamp" }, kind: "web" });
  });

  it("goes with every 60 s tick, and with each session start and end", () => {
    const omni = src("./useOmniSync.ts");
    expect(omni).toMatch(/lastSync: now,\n[^}]*\.\.\.heartbeatFields\(\),\n\s*\}\);/);
    expect(omni).toMatch(/setInterval\(tick, 60000\)/);
    expect(src("./useFocusSession.ts")).toMatch(/touchDevice\(userId, deviceId\);\n\s*\}, \[userId, deviceId, isActive\]\);/);
  });

  it("the daily reset keeps lastSeen and kind: it touches only this device's minutes", () => {
    const reset = ownDailyReset({ minutesToday: 40, minutesDate: "2026-12-09" }, "2026-12-10");
    expect(reset).toEqual({ minutesToday: 0, minutesDate: "2026-12-10" });
    expect(src("./useOmniSync.ts")).toMatch(/await update\(ownRef, reset\)/);
    // No write anywhere in the app replaces or clears the devices node.
    for (const f of ["./useOmniSync.ts", "./useFocusSession.ts", "./sync.ts", "../App.tsx"]) {
      expect(src(f), f).not.toMatch(/set\(\s*(devicesRef|ref\(db, `users\/\$\{\w+\}\/devices`\))/);
    }
  });
});
