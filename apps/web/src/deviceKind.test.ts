import { readdirSync, readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { deviceKind } from "./deviceId";

// CRLF checkouts (core.autocrlf) read as LF, as in the hooks' source tests.
const src = (p: string) => readFileSync(new URL(p, import.meta.url), "utf8").replace(/\r\n/g, "\n");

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

describe("no webview console line prints a device id (1.3.3)", () => {
  // Every console.* call in the app's own source, read to its closing paren.
  const consoleCalls = (text: string): string[] => {
    const out: string[] = [];
    const re = /console\.(log|info|warn|error|debug)\(/g;
    for (let m = re.exec(text); m; m = re.exec(text)) {
      let depth = 1;
      let i = m.index + m[0].length;
      for (; i < text.length && depth > 0; i++) {
        if (text[i] === "(") depth++;
        else if (text[i] === ")") depth--;
      }
      out.push(text.slice(m.index, i));
    }
    return out;
  };
  const files = (dir: URL): URL[] =>
    readdirSync(dir, { withFileTypes: true }).flatMap((e) =>
      e.isDirectory()
        ? files(new URL(`${e.name}/`, dir))
        : /\.tsx?$/.test(e.name) && !/\.test\.tsx?$/.test(e.name)
          ? [new URL(e.name, dir)]
          : [],
    );

  it("prints the kind (deviceKind) wherever it names another device", () => {
    const leaks: string[] = [];
    let calls = 0;
    for (const f of files(new URL("./", import.meta.url))) {
      for (const call of consoleCalls(readFileSync(f, "utf8"))) {
        calls++;
        const outsideKind = call.replace(/deviceKind\([^)]*\)/g, "");
        if (/originDeviceId|\bdeviceId\b|getDeviceId\(/.test(outsideKind)) leaks.push(`${f.pathname}: ${call}`);
      }
    }
    expect(calls).toBeGreaterThan(50); // the scan reads the real source
    expect(leaks).toEqual([]);
  });

  it("the four mirror and join lines use deviceKind", () => {
    const hook = src("./hooks/useFocusSession.ts");
    expect(hook.match(/from a \$\{deviceKind\(data\.originDeviceId\)\} device/g)).toHaveLength(2);
    expect(hook).toContain('${remoteActive ? "START" : "STOP"} from a ${\n            deviceKind(data.originDeviceId)\n          } device`');
    expect(hook).toContain("running from a ${deviceKind(joined.originDeviceId)} device until");
  });
});
