import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, resolve } from "node:path";
import { describe, expect, it } from "vitest";
import { REDESIGN_14 } from "./flag";

const repo = resolve(__dirname, "../../../..");

/** Every file a build reads its settings or scripts from: package.json files, scripts/, tauri configs, .env files, CI. */
function buildInputs(): string[] {
  const files: string[] = [];
  const add = (p: string) => {
    try {
      if (statSync(p).isFile()) files.push(p);
    } catch {
      /* not there */
    }
  };
  const list = (dir: string) => {
    try {
      return readdirSync(dir);
    } catch {
      return [];
    }
  };
  add(join(repo, "package.json"));
  for (const app of list(join(repo, "apps"))) {
    add(join(repo, "apps", app, "package.json"));
    for (const f of list(join(repo, "apps", app))) if (f.startsWith(".env")) add(join(repo, "apps", app, f));
  }
  for (const f of list(join(repo, "scripts"))) add(join(repo, "scripts", f));
  for (const f of list(join(repo, "apps/desktop/src-tauri"))) if (/^tauri.*\.json$/.test(f)) add(join(repo, "apps/desktop/src-tauri", f));
  for (const f of list(join(repo, ".github/workflows"))) add(join(repo, ".github/workflows", f));
  for (const f of list(repo)) if (f.startsWith(".env")) add(join(repo, f));
  return files;
}

describe("REDESIGN_14", () => {
  it("is off unless the build sets VITE_REDESIGN_14=1", () => {
    expect(REDESIGN_14).toBe(false);
  });

  it("is set by no build script, config or env file, so release builds have it off", () => {
    const files = buildInputs();
    expect(files.length).toBeGreaterThan(5);
    const setting = files.filter((f) => readFileSync(f, "utf8").includes("VITE_REDESIGN_14"));
    expect(setting).toEqual([]);
  });
});
