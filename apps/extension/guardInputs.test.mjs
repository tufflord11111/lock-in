import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { guardInputsKey } from "./guardInputs.js";

const base = {
  config: { focusActive: false, theme: "operator" },
  customBlocks: { reddit_com: "reddit.com" },
  removedDefaults: ["netflix.com"],
  permanentBlocks: { x_com: "x.com" },
  sessionState: { isActive: false, originDeviceId: "d1" },
  balance: { minutes: 300 },
  devices: { d1: { minutesToday: 4, lastSync: 1 } },
  presence: { state: "online", lastChanged: 1 },
  extension_state: { last_seen: 1, status: "online", version: "1.3.2" },
  history: { "2026-12-04": 25 },
  sessionHistory: { a: { minutes: 25 } },
};

test("writes Web Guard doesn't act on don't change the key (1.3.2 T9 loop)", () => {
  const key = guardInputsKey(base);
  for (const other of [
    { balance: { minutes: 0 } },
    { devices: { d1: { minutesToday: 5, lastSync: 2 } } },
    { presence: { state: "locked-in", lastChanged: 2 } },
    { extension_state: { last_seen: 2, status: "online", version: "1.3.2" } },
    { history: { "2026-12-04": 50 } },
    { sessionHistory: {} },
    { config: { ...base.config, theme: "notebook", lastResetDate: "2026-12-04" } },
  ]) {
    assert.equal(guardInputsKey({ ...base, ...other }), key, JSON.stringify(other));
  }
});

test("every input Web Guard decides from changes the key", () => {
  const key = guardInputsKey(base);
  for (const other of [
    { config: { ...base.config, focusActive: true } },
    { isLocked: true },
    { emergencyUnlock: { expiry: 123 } },
    { sessionState: { ...base.sessionState, isActive: true, endTime: 9, guard: 2 } },
    { sessionState: { ...base.sessionState, bailoutEnd: 7 } },
    { customBlocks: {} },
    { removedDefaults: [] },
    { permanentBlocks: { x_com: "x.com", y_com: "y.com" } },
  ]) {
    assert.notEqual(guardInputsKey({ ...base, ...other }), key, JSON.stringify(other));
  }
});

test("the handler acts on a snapshot only when the key changed, and forgets it on detach", () => {
  const bg = readFileSync(new URL("./background.js", import.meta.url), "utf8");
  // desktop-sync: the handler is onUserData, fed by one listener per path
  // Web Guard reads (userPaths.js) instead of one on the whole users/{uid}.
  const handler = bg.slice(bg.indexOf("function onUserData("), bg.indexOf("async function handleMissingProfile"));
  // Before anything is written, logged, applied or beaten.
  const skip = handler.indexOf("if (inputs === lastInputs) return;");
  assert.ok(skip > 0, "early return on an unchanged key");
  for (const later of ["persistGuardState()", "applyRules()", "console.log(", "updateBadge()", "beatShortly()"]) {
    assert.ok(handler.indexOf(later) > skip, `${later} after the check`);
  }
  // The key is taken on the session times in this PC's clock (serverClock.js),
  // so a new server offset counts as a change.
  const local = handler.indexOf("withLocalSessionTimes(data, serverOffsetMs)");
  assert.ok(local > 0 && local < handler.indexOf("guardInputsKey(data)"), "key after the time conversion");
  const detach = bg.slice(bg.indexOf("function detachFirebase()"), bg.indexOf("function stopLockInSession()"));
  assert.match(detach, /lastInputs = null;/);
  // The users/{uid} listeners: attached in one place, after the old ones are removed.
  assert.equal(bg.match(/createUserSnapshot\(/g).length, 1);
  assert.equal(bg.match(/USER_PATHS\.map\(/g).length, 1);
  assert.ok(bg.indexOf("detachFirebase();", bg.indexOf("function startLockInSession")) < bg.indexOf("createUserSnapshot("));
});
