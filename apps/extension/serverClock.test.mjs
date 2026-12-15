import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { toLocal, withLocalSessionTimes } from "./serverClock.js";
import { nextHold, holdUntil } from "./sessionHold.js";
import { isLocked } from "./lockState.js";
import { freezeSessionSites } from "./sessionSites.js";

const MIN = 60_000;
const SERVER_START = 1_800_000_000_000;
const SERVER_END = SERVER_START + 25 * MIN;

/**
 * Web Guard on a laptop whose clock is `skew` off the server's
 * (server = local + offset, so offset = -skew). The session runs from
 * SERVER_START to SERVER_END by server time. Returns whether it is locked at
 * a given SERVER moment, deciding with the laptop's own clock as the worker
 * does (Date.now() there = server moment + skew).
 */
function guardOn(skew) {
  const offset = -skew;
  const data = withLocalSessionTimes(
    {
      config: { focusActive: true },
      sessionState: { isActive: true, guard: 2, startedAt: SERVER_START, endTime: SERVER_END, blockedUrls: ["x.com"] },
    },
    offset
  );
  const seenAt = SERVER_START + MIN + skew; // the laptop's clock when the snapshot arrives
  const hold = nextHold(null, data, seenAt);
  const inputs = {
    manualLock: false,
    focusActive: data.config.focusActive,
    sessionEndTime: data.sessionState.endTime,
    unlockExpiry: null,
    holdUntil: holdUntil(hold),
  };
  return (serverMoment) => isLocked(inputs, serverMoment + skew);
}

for (const [label, skew] of [
  ["10 min fast", 10 * MIN],
  ["10 min slow", -10 * MIN],
  ["right", 0],
]) {
  test(`a laptop clock ${label}: the session neither ends early nor runs late`, () => {
    const lockedAt = guardOn(skew);
    assert.equal(lockedAt(SERVER_START + 2 * MIN), true, "locked during the session");
    assert.equal(lockedAt(SERVER_END - 1_000), true, "still locked a second before the end (not early)");
    assert.equal(lockedAt(SERVER_END + 1_000), false, "unlocked a second after the end (not late)");
  });
}

test("without the conversion a fast clock would end the session 10 minutes early", () => {
  const skew = 10 * MIN;
  const inputs = { manualLock: false, focusActive: true, sessionEndTime: SERVER_END, unlockExpiry: null, holdUntil: SERVER_END };
  assert.equal(isLocked(inputs, SERVER_END - 5 * MIN + skew), false);
});

test("a Bail out fuse burns down on server time too", () => {
  for (const skew of [10 * MIN, -10 * MIN]) {
    const fuseEnd = SERVER_START + 10 * MIN;
    const data = withLocalSessionTimes(
      { sessionState: { isActive: true, guard: 2, endTime: SERVER_END, bailoutEnd: fuseEnd } },
      -skew
    );
    const hold = nextHold(null, data, SERVER_START + 6 * MIN + skew);
    assert.equal(holdUntil(hold), fuseEnd + skew, "the fuse ends at the same server moment");
  }
});

test("the frozen session lists end with the session, by the same clock", () => {
  const skew = -10 * MIN;
  const data = withLocalSessionTimes({ sessionState: { endTime: SERVER_END } }, -skew);
  const frozen = freezeSessionSites(
    null,
    { sites: ["x.com"], permanent: [] },
    { focusActive: true, endTime: data.sessionState.endTime },
    SERVER_START + skew
  );
  assert.equal(frozen.endTime, SERVER_END + skew);
});

test("leaves everything but sessionState's times as Firebase gave it", () => {
  const data = { config: { focusActive: true }, sessionState: { isActive: true, endTime: 100, objective: "x" }, isLocked: false };
  const out = withLocalSessionTimes(data, 30);
  assert.deepEqual(out, { config: { focusActive: true }, sessionState: { isActive: true, endTime: 70, objective: "x" }, isLocked: false });
  assert.equal(data.sessionState.endTime, 100, "the snapshot isn't changed in place");
  assert.equal(withLocalSessionTimes({ config: {} }, 30).sessionState, undefined);
  assert.equal(withLocalSessionTimes(null, 30), null);
  assert.equal(toLocal(100, undefined), 100);
});

test("the worker converts each snapshot before deciding anything", () => {
  const src = readFileSync(new URL("./background.js", import.meta.url), "utf8");
  const body = src.slice(src.indexOf("function onUserData("));
  const convert = body.indexOf("data = withLocalSessionTimes(data, serverOffsetMs);");
  assert.ok(convert > 0);
  assert.ok(convert < body.indexOf("nextHold(sessionHold, data"), "converted before the hold");
  assert.ok(convert < body.indexOf("sessionEndTime ="), "converted before the end time");
  assert.match(src, /onValue\(ref\(db, "\.info\/serverTimeOffset"\)/);
});
