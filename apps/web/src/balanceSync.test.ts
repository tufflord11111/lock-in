/**
 * balance/minutes must settle. The Realtime Database answers one connection's
 * requests in order, so a get() sent before an update() reads the value from
 * before it. The fake server below does the same, and each "render" runs the
 * effects whose value changed, as React does.
 */
import { describe, expect, it } from "vitest";
import { balanceToWrite, storedMinutes, UNREAD, type BalanceSync } from "./balanceSync";

type Op = { kind: "get"; then: (v: number) => void } | { kind: "put"; value: number };

function fakeServer(initial: number) {
  let value = initial;
  const queue: Op[] = [];
  let writes = 0;
  return {
    get: (then: (v: number) => void) => queue.push({ kind: "get", then }),
    put: (v: number) => queue.push({ kind: "put", value: v }),
    /** Answers everything sent so far, in order; returns false once idle. */
    step() {
      const ops = queue.splice(0);
      for (const op of ops) {
        if (op.kind === "put") {
          value = op.value;
          writes++;
        } else op.then(value);
      }
      return ops.length > 0;
    },
    get value() { return value; },
    get writes() { return writes; },
  };
}

/** Runs a sync until the server is idle (or 200 rounds); returns the server. */
function settle(start: { server: number; local: number }, effect: "old" | "new", bump?: number) {
  const server = fakeServer(start.server);
  let local = start.local;
  const uid = "u1";
  let sync: BalanceSync = UNREAD;
  const setLocal = (v: number) => {
    if (v === local) return; // React skips an unchanged state
    local = v;
    runValueEffect();
  };
  const runValueEffect = () => {
    if (effect === "old") {
      // The 1.3.1 effect: read and write on every value change.
      server.get((v) => setLocal(v));
      server.put(local);
    } else {
      const m = balanceToWrite(sync, uid, local);
      if (m === null) return;
      sync = { uid, known: m };
      server.put(m);
    }
  };
  // Mount.
  if (effect === "new") {
    server.get((v) => {
      sync = { uid, known: storedMinutes(v) };
      setLocal(storedMinutes(v));
    });
  }
  runValueEffect();
  let rounds = 0;
  while (server.step() && rounds < 200) rounds++;
  if (bump !== undefined) {
    // A session ends after launch: useFocusSession adds its minutes.
    setLocal(local + bump);
    while (server.step() && rounds < 200) rounds++;
  }
  return { server, local, rounds };
}

describe("balance/minutes sync (1.3.2 T9 loop)", () => {
  it("the old effect writes two values in turn for ever once local and server differ", () => {
    const r = settle({ server: 300, local: 0 }, "old");
    expect(r.rounds).toBe(200);
    expect(r.server.writes).toBeGreaterThan(150);
  });

  it("reads once on launch, adopts the stored total and writes nothing", () => {
    const r = settle({ server: 300, local: 0 }, "new");
    expect(r.rounds).toBeLessThan(5);
    expect(r.server.writes).toBe(0);
    expect(r.local).toBe(300);
  });

  it("writes a session's minutes once, then stops", () => {
    const r = settle({ server: 300, local: 0 }, "new", 25);
    expect(r.rounds).toBeLessThan(6);
    expect(r.server.writes).toBe(1);
    expect(r.server.value).toBe(325);
  });

  it("never writes before the server has been read for this account", () => {
    expect(balanceToWrite(UNREAD, "u1", 42)).toBeNull();
    expect(balanceToWrite({ uid: "other", known: 5 }, "u1", 42)).toBeNull();
    expect(balanceToWrite({ uid: "u1", known: 5 }, undefined, 42)).toBeNull();
  });

  it("writes only a value the server doesn't already have", () => {
    expect(balanceToWrite({ uid: "u1", known: 42 }, "u1", 42)).toBeNull();
    expect(balanceToWrite({ uid: "u1", known: 42 }, "u1", 43)).toBe(43);
    expect(balanceToWrite({ uid: "u1", known: 42 }, "u1", Number.NaN)).toBeNull();
  });

  it("reads a missing or odd stored value as 0", () => {
    expect(storedMinutes(null)).toBe(0);
    expect(storedMinutes("12")).toBe(0);
    expect(storedMinutes(12)).toBe(12);
  });
});
