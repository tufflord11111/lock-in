import { test } from "node:test";
import assert from "node:assert/strict";
import { CUTOFF, classify, createdAt, run, usedWindows, type Account } from "../scripts/legacyGrandfather";

const BEFORE = Date.parse("2026-11-01T00:00:00Z");
const NOW = Date.parse("2026-12-09T00:00:00Z");
const winUser = { devices: { "win-1": { platform: "windows", name: "PC" } } };

function acct(over: Partial<Account> = {}): Account {
  return { uid: "u", authCreated: BEFORE, user: winUser, entitlement: null, ...over };
}

test("cutoff is 2026-12-31 23:59:59 Singapore time", () => {
  assert.equal(new Date(CUTOFF).toISOString(), "2026-12-31T15:59:59.000Z");
});

test("Windows signals", () => {
  assert.equal(usedWindows(winUser), true);
  assert.equal(usedWindows({ extension_state: { status: "online" } }), true);
  assert.equal(usedWindows({ blockedApps: { a: "discord.exe" } }), true);
  assert.equal(usedWindows({ permanentExe: { a: 1 } }), true);
  assert.equal(usedWindows({ sessionHistory: { k: { minutes: 25, status: "completed" } } }), true, "untagged = desktop");
  assert.equal(usedWindows({ sessionHistory: { k: { minutes: 25, device: "windows" } } }), true);
  assert.equal(usedWindows({ sessionHistory: { k: { minutes: 25, device: "android" } } }), false);
  assert.equal(usedWindows({ devices: { a: { platform: "android" } }, androidSessionHistory: { x: {} } }), false);
  assert.equal(usedWindows(null), false);
});

test("Auth creationTime wins over the client-written config.createdAt", () => {
  const a = acct({ authCreated: BEFORE, user: { config: { createdAt: "2030-01-01T00:00:00Z" } } });
  assert.equal(createdAt(a), BEFORE);
  assert.equal(createdAt(acct({ authCreated: null, user: { config: { createdAt: "2026-01-01T00:00:00Z" } } })),
    Date.parse("2026-01-01T00:00:00Z"));
  assert.equal(createdAt(acct({ authCreated: null, user: {} })), null);
});

test("classify", () => {
  assert.equal(classify(acct()), "mark");
  assert.equal(classify(acct({ authCreated: CUTOFF })), "mark", "the cutoff second itself counts");
  assert.equal(classify(acct({ authCreated: CUTOFF + 1000 })), "after-cutoff");
  assert.equal(classify(acct({ user: { devices: { a: { platform: "android" } } } })), "not-windows");
  assert.equal(classify(acct({ authCreated: null, user: { devices: winUser.devices } })), "no-created-time");
  assert.equal(classify(acct({ entitlement: { active: true, source: "legacy", plan: "legacy" } })), "already-legacy");
  assert.equal(classify(acct({ entitlement: { active: true, source: "stripe", plan: "yearly", status: "active" } })), "already-active");
  assert.equal(classify(acct({ entitlement: { active: false, source: "play", status: "expired" } })), "mark",
    "a lapsed subscriber who used Windows before the cutoff is still grandfathered");
});

function deps(accounts: Account[]) {
  const writes: Array<[string, Record<string, unknown>]> = [];
  const lines: string[] = [];
  return {
    writes, lines,
    d: {
      accounts: async function* () { yield* accounts; },
      write: async (uid: string, v: Record<string, unknown>) => { writes.push([uid, v]); },
      now: () => NOW,
      log: (l: string) => lines.push(l),
    },
  };
}

const MIX = [
  acct({ uid: "a" }),
  acct({ uid: "b", authCreated: CUTOFF + 1 }),
  acct({ uid: "c", user: { devices: { x: { platform: "android" } } } }),
  acct({ uid: "d", entitlement: { active: false, source: "play", status: "expired", trialUsed: true } }),
  acct({ uid: "e", entitlement: { active: true, source: "play", status: "active" } }),
];

test("dry run is the default and writes nothing, but prints the counts", async () => {
  const { d, writes, lines } = deps(MIX);
  const r = await run(d, false);
  assert.equal(writes.length, 0);
  assert.equal(r.counts.mark, 2);
  assert.equal(r.scanned, 5);
  assert.match(lines[0], /DRY RUN/);
  assert.ok(lines.some((l) => /to mark legacy\s+2/.test(l)));
  assert.ok(lines.some((l) => /written\s+0/.test(l)));
  assert.equal(lines.join("\n").includes("\"a\""), false);
});

test("--apply writes legacy for the marked accounts only, keeping trialUsed", async () => {
  const { d, writes } = deps(MIX);
  const r = await run(d, true);
  assert.equal(r.written, 2);
  assert.deepEqual(writes.map(([u]) => u), ["a", "d"]);
  assert.deepEqual(writes[0][1], {
    active: true, plan: "legacy", source: "legacy", status: "active", trialUsed: false, updatedAt: NOW,
  });
  assert.equal(writes[1][1].trialUsed, true);
});

test("the script is not exported as a Function", async () => {
  const m = await import("../src/index");
  assert.equal(Object.keys(m).some((k) => /legacy|grandfather/i.test(k)), false);
});
