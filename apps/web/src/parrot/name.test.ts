import { readFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";

// The parrot is called L.White. Names only: the window's label ("parrot"),
// its events, its localStorage keys and the Pro feature list (Android's words,
// stored with each answer: "parrot outfits and perches") keep theirs.
const root = fileURLToPath(new URL("../../../..", import.meta.url));
const read = (p: string) => readFileSync(join(root, p), "utf8").replace(/\r\n/g, "\n");

describe("the parrot's name: L.White", () => {
  it("is what the settings, the toast, the tray and the window show", () => {
    const settings = read("apps/web/src/components/CompanionSettings.tsx");
    expect(settings).toContain(">L.White, parrot companion</h2>");
    expect(settings).toContain(">Show L.White</p>");
    expect(settings).toContain('aria-label="Show L.White"');
    expect(read("apps/web/src/hooks/useCompanion.ts")).toContain(`"Couldn't save L.White's settings. The old ones still apply."`);
    const rs = read("apps/desktop/src-tauri/src/companion.rs");
    expect(rs).toContain('TRAY_ITEM_ID, "Show L.White", true');
    expect(rs).toContain('.title("L.White")');
    expect(rs).toContain('const LABEL: &str = "parrot";'); // the window's label, not a name
    for (const page of ["apps/web/parrot.html", "apps/web/parrot-tour.html"]) {
      expect(read(page), page).toContain('aria-label="L.White"');
    }
    expect(read("apps/web/parrot.html")).toContain("<title>L.White</title>");
  });

  it("no shown string calls it the parrot any more", () => {
    const shown = [
      "apps/web/src/components/CompanionSettings.tsx",
      "apps/web/src/hooks/useCompanion.ts",
      "apps/desktop/src-tauri/src/companion.rs",
      "apps/web/parrot.html",
      "apps/web/parrot-tour.html",
      "apps/web/src/parrot/lines.ts",
    ];
    for (const f of shown) {
      const strings = read(f)
        .split("\n")
        .filter((l) => !/^\s*(\/\/|\*|\/\*|\{\/\*)/.test(l))
        .flatMap((l) => l.match(/"[^"]*"|>[^<{}]+</g) ?? []);
      const old = strings.filter((s) => /\b(the|your|Show|Lock-In) parrot\b|^>Parrot companion</i.test(s));
      expect(old, f).toEqual([]);
    }
  });
});
