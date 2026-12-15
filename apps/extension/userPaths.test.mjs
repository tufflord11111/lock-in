import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { USER_PATHS, createUserSnapshot } from "./userPaths.js";

// A deferral the test runs by hand, standing in for the microtask.
function manualDefer() {
  const queue = [];
  return { defer: (fn) => queue.push(fn), run: () => queue.splice(0).forEach((fn) => fn()) };
}

const deliverAll = (snap, values) => {
  for (const p of USER_PATHS) snap.set(p, p in values ? values[p] : null);
};

test("waits for every path's first value before the first snapshot", () => {
  const got = [];
  const d = manualDefer();
  const snap = createUserSnapshot((data) => got.push(data), d.defer);
  snap.set("config", { focusActive: true });
  d.run();
  assert.equal(got.length, 0, "a missing config must not be guessed from half the paths");
  deliverAll(snap, { config: { focusActive: true } });
  d.run();
  assert.deepEqual(got, [{ config: { focusActive: true } }]);
});

test("rebuilds the users/{uid} shape the worker reads", () => {
  const got = [];
  const d = manualDefer();
  const snap = createUserSnapshot((data) => got.push(data), d.defer);
  const values = {
    config: { focusActive: true },
    sessionState: { isActive: true, guard: 2, endTime: 5, blockedUrls: ["x.com"] },
    isLocked: false,
    emergencyUnlock: { expiry: 3 },
    customBlocks: { a: "reddit.com" },
    removedDefaults: { b: "twitch.tv" },
    permanentBlocks: { c: "tiktok.com" },
  };
  deliverAll(snap, values);
  d.run();
  assert.deepEqual(got, [values]);
});

test("changes that land together (one multi-path update) are one snapshot", () => {
  const got = [];
  const d = manualDefer();
  const snap = createUserSnapshot((data) => got.push(data), d.defer);
  deliverAll(snap, { config: { focusActive: true }, sessionState: { isActive: true, endTime: 9 } });
  d.run();
  // The session's end: both flags in one update.
  snap.set("sessionState", { isActive: false });
  snap.set("config", { focusActive: false });
  d.run();
  assert.equal(got.length, 2);
  assert.deepEqual(got[1], { config: { focusActive: false }, sessionState: { isActive: false } });
});

test("a deleted account reads as null, as the whole node did", () => {
  const got = [];
  const d = manualDefer();
  const snap = createUserSnapshot((data) => got.push(data), d.defer);
  deliverAll(snap, {});
  d.run();
  assert.deepEqual(got, [null]);
});

test("nothing is delivered after stop, and unknown paths are ignored", () => {
  const got = [];
  const d = manualDefer();
  const snap = createUserSnapshot((data) => got.push(data), d.defer);
  snap.set("sessionHistory", { x: 1 });
  deliverAll(snap, { config: {} });
  snap.stop();
  d.run();
  assert.equal(got.length, 0);
});

test("covers every users/{uid} field the worker and its helpers read", () => {
  const src = ["background.js", "sessionSites.js", "sessionHold.js"]
    .map((f) => readFileSync(new URL(f, import.meta.url), "utf8"))
    .join("\n");
  const read = new Set([...src.matchAll(/\bdata\??\.(\w+)/g)].map((m) => m[1]));
  for (const field of read) assert.ok(USER_PATHS.includes(field), `reads data.${field} but doesn't listen to it`);
  // And the worker no longer listens to the whole node.
  assert.ok(!/ref\(db, `users\/\$\{activeUid\}`\)/.test(src));
});
