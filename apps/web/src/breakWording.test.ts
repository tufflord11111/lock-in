import { readFileSync, readdirSync, statSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";
import { COPY_TABLE, copyFor } from "./theme/copy";
import { historyEntry } from "./hooks/sync";
import { CONSENT_TEXT } from "./study";

// 1.4, as Android 0.6: every bail-out word on screen says "break". What is
// stored, synced and logged keeps its old name, or an update would lose a
// running fuse, today's used break, or how a history row reads on other devices.

// Words, not names: "bail out", "bailing out", "bail-outs" (bailout.hold and
// bailout-armed are keys, below).
const BAIL_WORDS = /\bbail(?:ed|ing)?[ -]outs?\b/i;
const root = fileURLToPath(new URL("../../..", import.meta.url));
const read = (p: string) => readFileSync(join(root, p), "utf8").replace(/\r\n/g, "\n");

describe("break wording (1.4)", () => {
  it("says break, never bail out, in every theme", () => {
    for (const [theme, table] of Object.entries(COPY_TABLE)) {
      for (const [key, text] of Object.entries(table)) {
        if (text) expect(text, `${theme} ${key}`).not.toMatch(BAIL_WORDS);
      }
    }
    expect(copyFor("operator", "bailout.hold")).toBe("Hold to take a break");
    expect(copyFor("operator", "bailout.counting", { remaining: "4:12" })).toBe("Taking a break · 4:12 left");
    expect(copyFor("operator", "bailout.usedToday")).toBe("You've used today's break.");
  });

  it("has no bail-out word in a string the UI, Web Guard, tray or Rust messages show", () => {
    const files: string[] = [];
    const walk = (dir: string) => {
      for (const name of readdirSync(join(root, dir))) {
        const rel = `${dir}/${name}`;
        if (name === "node_modules" || name === "dist") continue;
        if (statSync(join(root, rel)).isDirectory()) walk(rel);
        else if (/\.(tsx?|js|html|rs)$/.test(name) && !/(\.test\.|_tests\.rs)/.test(name)) files.push(rel);
      }
    };
    ["apps/web/src", "apps/mobile/src", "apps/extension", "apps/desktop/src-tauri/src"].forEach((d) =>
      d === "apps/extension"
        ? readdirSync(join(root, d))
            .filter((n) => /\.(js|html)$/.test(n) && !n.includes(".test."))
            .forEach((n) => files.push(`${d}/${n}`))
        : walk(d)
    );
    const offenders: string[] = [];
    for (const f of files) {
      let src = read(f);
      // Rust's own tests sit at the end of lib.rs; they show nothing.
      if (f.endsWith("lib.rs")) src = src.slice(0, src.indexOf("#[cfg(test)]\nmod tests {"));
      src.split("\n").forEach((line, i) => {
        const code = line.trim();
        if (/^(\/\/|\*|\/\*|\{\/\*)/.test(code)) return; // comments
        if (/console\.|println!|eprintln!/.test(code)) return; // log lines, never shown
        for (const lit of code.match(/"(?:[^"\\]|\\.)*"|'(?:[^'\\]|\\.)*'|`[^`]*`|>[^<{}]+</g) ?? []) {
          if (lit === '"bailed-out"') continue; // the stored status, below
          if (lit === JSON.stringify(CONSENT_TEXT)) continue; // the study's consent, word for word as agreed (v 1)
          if (/^.\[(LOCK-IN|Enforcer)\]/.test(lit)) continue; // a log line's text on its own line
          if (BAIL_WORDS.test(lit)) offenders.push(`${f}:${i + 1} ${lit}`);
        }
      });
    }
    expect(offenders).toEqual([]);
  });

  it("keeps every stored, synced and logged name", () => {
    // History: the status and flag other devices and the rules read.
    const entry = historyEntry({ ended_at: 1, minutes: 0, status: "bailed-out", objective: "x" }, 0, "pc");
    expect(entry).toMatchObject({ status: "bailed-out", bailedOut: true });
    // Rust's stand-down reason for a burned-down fuse.
    expect(read("apps/desktop/src-tauri/src/lib.rs")).toContain('if bailing { "bailout-expired" }');
    expect(read("apps/web/src/hooks/standDown.ts")).toContain('"bailout-expired"');
    // ui-events.log names, on both sides of the allowlist.
    for (const e of ['"bailout-armed"', '"bailout-fired"']) {
      expect(read("apps/web/src/uiEventLog.ts")).toContain(e);
      expect(read("apps/desktop/src-tauri/src/lib.rs")).toContain(e);
    }
    // sessionState.bailoutEnd: the rules, Web Guard and the desktop's beat reply.
    expect(read("database.rules.json")).toContain("sessionState/bailoutEnd");
    expect(read("database.rules.json")).toContain('"bailedOut"');
    expect(read("apps/extension/sessionHold.js")).toContain("bailoutEnd");
    expect(read("apps/desktop/src-tauri/src/heartbeat.rs")).toContain('"bailoutEnd"');
    // The saved profile's keys (Rust: break_wording_left_stored_names_alone).
    for (const k of ["bailout_deadline", "bailout_used_date", "bailout_used_offset_min"]) {
      expect(read("apps/desktop/src-tauri/src/lib.rs")).toContain(`${k}: Option<`);
    }
    // The copy keys themselves are names too: themes and tests look them up.
    for (const k of ["bailout.action", "bailout.hold", "bailout.counting", "bailout.usedToday", "bailout.voidNotice"]) {
      expect(COPY_TABLE.operator[k], k).toBeTruthy();
    }
  });
});
