import test from "node:test";
import assert from "node:assert/strict";
import { browserFromBrands, BEAT_URL, beatBody, WINDOW_TYPES } from "./beat.js";

const brands = (...names) => names.map((brand) => ({ brand, version: "130" }));

test("names the browsers it can identify", () => {
  assert.equal(browserFromBrands(brands("Not?A_Brand", "Chromium", "Google Chrome")), "chrome");
  assert.equal(browserFromBrands(brands("Microsoft Edge", "Chromium")), "edge");
  assert.equal(browserFromBrands(brands("Brave", "Chromium")), "brave");
  assert.equal(browserFromBrands(brands("Chromium"), true), "brave");
});

test("anything else is chromium, which allows nothing", () => {
  assert.equal(browserFromBrands(brands("Chromium")), "chromium");
  assert.equal(browserFromBrands(brands("Opera", "Chromium")), "chromium");
  assert.equal(browserFromBrands(undefined), "chromium");
});

test("beats go to loopback only", () => {
  assert.equal(new URL(BEAT_URL).hostname, "127.0.0.1");
});

test("the beat carries this profile's id and how many windows Web Guard sees", () => {
  const body = beatBody({ browser: "chrome", version: "1.3.1", incognitoAllowed: true, uid: "u1", profileId: "p1", windows: 3, locked: true, hostAccess: true });
  assert.deepEqual(body, { locked: true, hostAccess: true, browser: "chrome", version: "1.3.1", incognitoAllowed: true, uid: "u1", profileId: "p1", windows: 3 });
  const bad = beatBody({ browser: "edge", version: "1.3.1", incognitoAllowed: undefined, uid: undefined, profileId: 5, windows: -1 });
  assert.equal(bad.incognitoAllowed, false);
  assert.equal(bad.uid, null);
  assert.equal(bad.profileId, null);
  assert.equal(bad.windows, null, "a count it can't vouch for is left out, not guessed");
  assert.equal(bad.locked, false);
  assert.equal(bad.hostAccess, false, "unknown site access is reported as none");
});

test("Web Guard counts exactly the window types Lock-In counts (attest.rs counts_as_browser_window)", () => {
  // normal: tabbed windows; popup: window.open popups; app: installed web apps
  // (PWAs); devtools: undocked DevTools. Extension popups, bubbles, picture in
  // picture and system dialogs aren't chrome.windows at all.
  assert.deepEqual(WINDOW_TYPES, ["normal", "popup", "app", "devtools"]);
});

test("a session change from Firebase sends a check-in at once", async () => {
  // The desktop checks every browser as a session starts; a check-in from
  // before it can be close to going stale (desktop FRESH_MS, 35 s).
  const { readFileSync } = await import("node:fs");
  const bg = readFileSync(new URL("./background.js", import.meta.url), "utf8");
  // desktop-sync: the users/{uid} handler is onUserData (userPaths.js).
  const handler = bg.slice(bg.indexOf("function onUserData("), bg.indexOf("async function handleMissingProfile"));
  assert.match(handler, /updateBadge\(\);\s+\/\/[^\n]*\n[^\n]*\n\s+beatShortly\(\);\s+\}\s/);
});

test("check-ins run one at a time, so the second reads the first reply's lock", async () => {
  const { oneAtATime } = await import("./beat.js");
  let locked = false;
  const sent = [];
  const send = oneAtATime(async () => {
    sent.push({ locked }); // the body is built here
    await new Promise((r) => setTimeout(r, 5)); // the request and its reply
    locked = true; // the reply said a session is live
  });
  await Promise.all([send(), send()]);
  assert.deepEqual(sent, [{ locked: false }, { locked: true }]);
});

test("a failed check-in doesn't stop the next one", async () => {
  const { oneAtATime } = await import("./beat.js");
  const ran = [];
  const send = oneAtATime(async (n) => {
    ran.push(n);
    if (n === 1) throw new Error("no app");
  });
  await assert.rejects(send(1));
  await send(2);
  assert.deepEqual(ran, [1, 2]);
});

test("the worker queues every check-in and gives each request a timeout", async () => {
  const { readFileSync } = await import("node:fs");
  const bg = readFileSync(new URL("./background.js", import.meta.url), "utf8");
  assert.match(bg, /const beatToDesktop = oneAtATime\(sendBeat\);/);
  assert.doesNotMatch(bg, /async function beatToDesktop/);
  const send = bg.slice(bg.indexOf("async function sendBeat"), bg.indexOf("const beatToDesktop"));
  assert.match(send, /signal: AbortSignal\.timeout\(5_000\)/);
});

test("the check-in body is byte for byte the fixture the desktop's compat test parses", async () => {
  // apps/desktop/src-tauri/src/heartbeat.rs reads fixtures/beat-<version>.json;
  // this proves that file is what beatBody sends today, so the desktop test
  // can't pass on a hand-written body that has drifted from the real one.
  const { readFileSync } = await import("node:fs");
  const manifest = JSON.parse(readFileSync(new URL("./manifest.json", import.meta.url), "utf8"));
  const fixture = readFileSync(new URL(`./fixtures/beat-${manifest.version}.json`, import.meta.url), "utf8").trim();
  const sent = JSON.stringify(
    beatBody({
      browser: "chrome",
      version: manifest.version,
      incognitoAllowed: false,
      uid: "u1",
      profileId: "7f9c2ba4-e88f-11ee-a1a7-0242ac120002",
      windows: 2,
      locked: true,
      hostAccess: true,
    }),
  );
  assert.equal(sent, fixture);
});

test("a burst of changes sends one check-in 300 ms after the FIRST, never pushed back (1.3.2 T9)", async () => {
  const { soon } = await import("./beat.js");
  let now = 0;
  const due = [];
  const timers = { setTimeout: (f, ms) => due.push({ at: now + ms, f }) };
  const fired = [];
  const shortly = soon(() => fired.push(now), 300, timers);
  const run = (until) => {
    for (; now <= until; now += 10) {
      shortly(); // the listener firing every 10 ms, for ever
      for (const t of due.splice(0)) (t.at <= now ? (t.f(), null) : due.push(t));
    }
  };
  run(2_000);
  assert.equal(fired[0], 300, "the first check-in goes 300 ms after the first change");
  // And keeps going while the changes do: one every 300 ms, not none.
  assert.ok(fired.length >= 6, `fired ${fired.length} times in 2 s`);
  for (let i = 1; i < fired.length; i++) assert.ok(fired[i] - fired[i - 1] <= 310);
});

test("a single change sends one check-in, and a later one sends another", async () => {
  const { soon } = await import("./beat.js");
  const due = [];
  let n = 0;
  const shortly = soon(() => n++, 300, { setTimeout: (f) => due.push(f) });
  shortly(); shortly(); shortly();
  assert.equal(due.length, 1);
  due.shift()();
  assert.equal(n, 1);
  shortly();
  assert.equal(due.length, 1);
});

test("check-ins called many times while one runs wait as one, with the latest arguments", async () => {
  const { oneAtATime } = await import("./beat.js");
  const ran = [];
  let release;
  const send = oneAtATime(async (n) => {
    ran.push(n);
    if (n === 1) await new Promise((r) => { release = r; });
  });
  const first = send(1);
  const rest = [];
  for (let i = 2; i <= 50; i++) rest.push(send(i));
  await new Promise((r) => setTimeout(r, 0));
  release();
  await first;
  await Promise.all(rest);
  assert.deepEqual(ran, [1, 50]);
});

test("the worker's check-ins: throttled on events, the 15 s one straight into the queue", async () => {
  const { readFileSync } = await import("node:fs");
  const bg = readFileSync(new URL("./background.js", import.meta.url), "utf8");
  assert.match(bg, /const beatShortly = soon\(beatToDesktop, 300\);/);
  assert.doesNotMatch(bg, /clearTimeout\(beatSoon\)/);
  assert.match(bg, /setInterval\(beatToDesktop, 15_000\);/);
  // The keepAlive alarm checks in directly too, not through the throttle.
  assert.match(bg, /if \(alarm\.name === "keepAlive"\) beatToDesktop\(\);/);
});