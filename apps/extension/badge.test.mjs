import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { makeBadge, ICON_LOCKED, ICON_IDLE } from "./badge.js";

function fakeAction({ fail = false } = {}) {
  const calls = [];
  return {
    calls,
    setIcon: (a) => { calls.push(["icon", a.path]); return fail ? Promise.reject(new Error("x")) : Promise.resolve(); },
    setTitle: (a) => { calls.push(["title", a.title]); return Promise.resolve(); },
  };
}

test("the icon is set only when the state shown changes (1.3.2 T9)", () => {
  let locked = false;
  const action = fakeAction();
  const update = makeBadge(() => locked, action);
  for (let i = 0; i < 1000; i++) update(); // a snapshot or keepAlive each time
  assert.deepEqual(action.calls, [["icon", ICON_IDLE], ["title", "Lock-In: idle"]]);
  locked = true;
  update(); update();
  assert.deepEqual(action.calls.slice(2), [["icon", ICON_LOCKED], ["title", "Lock-In: locked in"]]);
});

test("force sets it again: the browser puts the manifest's icon back at startup", () => {
  const action = fakeAction();
  const update = makeBadge(() => true, action);
  update();
  update({ force: true });
  assert.equal(action.calls.filter(([k]) => k === "icon").length, 2);
});

test("a set that failed is tried again on the next update", async () => {
  const action = fakeAction({ fail: true });
  const update = makeBadge(() => false, action);
  update();
  await new Promise((r) => setTimeout(r, 0));
  update();
  assert.equal(action.calls.filter(([k]) => k === "icon").length, 2);
});

test("the worker sets the icon only through makeBadge, and forces it at startup and install", () => {
  const bg = readFileSync(new URL("./background.js", import.meta.url), "utf8");
  assert.doesNotMatch(bg, /chrome\.action\.setIcon/);
  assert.match(bg, /makeBadge\(isLockedNow, chrome\.action\)/);
  assert.equal(bg.match(/hydrating\.then\(\(\) => updateBadge\(\{ force: true \}\)\)/g).length, 2);
});
