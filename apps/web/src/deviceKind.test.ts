import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { deviceKind } from "./deviceId";

const src = (p: string) => readFileSync(new URL(p, import.meta.url), "utf8");

describe("remote-arm-refused names the kind of device, never its id", () => {
  it("reads the kind from the id's prefix", () => {
    expect(deviceKind("android-3f2b9c1e-0d4a-4a8e-9a51-2a7c5f0b8e11")).toBe("phone");
    expect(deviceKind("desktop-3f2b9c1e")).toBe("desktop");
    expect(deviceKind("web-3f2b9c1e")).toBe("web");
  });

  it("calls a bare UUID (desktop, web and the web-based phone build today) or anything odd unknown", () => {
    for (const id of ["3f2b9c1e-0d4a-4a8e-9a51-2a7c5f0b8e11", "", "Android-x", "phone", undefined, null, 42, {}]) {
      expect(deviceKind(id)).toBe("unknown");
    }
  });

  it("the mirror sends only the kind to Rust", () => {
    const hook = src("./hooks/useFocusSession.ts");
    const call = hook.slice(hook.indexOf('invoke("update_enforcement", {\n          isActive: remoteActive'));
    const args = call.slice(0, call.indexOf("})"));
    expect(args).toContain("remoteDevice: deviceKind(data.originDeviceId)");
    expect(args).not.toMatch(/originDeviceId\s*[,}]|:\s*data\.originDeviceId/);
  });
});
