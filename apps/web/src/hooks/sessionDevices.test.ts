import { readFileSync } from "node:fs";
import { describe, expect, it, vi } from "vitest";

const txMock = vi.fn();
vi.mock("@lock-in/firebase", () => ({ db: {} }));
vi.mock("firebase/database", () => ({
  ref: (_db: unknown, path: string) => ({ path }),
  runTransaction: (r: unknown, fn: (cur: unknown) => unknown, o: unknown) => txMock(r, fn, o),
}));

const { finalRow, liveRow, mergeRow, writeSessionDevice } = await import("./sessionDevices");
const src = (p: string) => readFileSync(new URL(p, import.meta.url), "utf8").replace(/\r\n/g, "\n");

const MIN = 60_000;
const T0 = 1_800_000_000_000;
const OFFSET = 2_000; // the server is 2 s ahead of this PC

describe("sessionDevices: this PC's honest minutes for a session", () => {
  it("live: from and to in server time, minutes really locked to the nearest one", () => {
    const s = { focus_active: true, session_id: "s-1", session_started_at: T0, session_locked_ms: 12 * MIN + 59_000 };
    expect(liveRow(s, T0 + 20 * MIN, OFFSET)).toEqual({
      sessionId: "s-1",
      row: { from: T0 + OFFSET, to: T0 + 20 * MIN + OFFSET, lockedMinutes: 13 },
    });
  });

  it("live: nothing while nothing is enforced, or without a session id or start", () => {
    const s = { focus_active: true, session_id: "s-1", session_started_at: T0, session_locked_ms: MIN };
    expect(liveRow({ ...s, focus_active: false }, T0, 0)).toBeNull();
    expect(liveRow({ ...s, session_id: null }, T0, 0)).toBeNull();
    expect(liveRow({ ...s, session_started_at: null }, T0, 0)).toBeNull();
  });

  it("final: from the end record, voided sessions included (they were locked)", () => {
    expect(finalRow({ session_id: "s-1", started_at: T0, ended_at: T0 + 30 * MIN, locked_ms: 25 * MIN }, OFFSET)).toEqual({
      sessionId: "s-1",
      row: { from: T0 + OFFSET, to: T0 + 30 * MIN + OFFSET, lockedMinutes: 25 },
    });
    expect(finalRow({ session_id: "s-1", started_at: null, ended_at: T0 }, 0)).toBeNull(); // an older build's record
    expect(finalRow({ session_id: null, started_at: T0, ended_at: T0 }, 0)).toBeNull();
  });

  it("created once: an existing row keeps its from, whatever a later write's clock offset says", () => {
    const cur = { from: T0, to: T0 + 5 * MIN, lockedMinutes: 5 };
    expect(mergeRow(cur, { from: T0 + 1_500, to: T0 + 10 * MIN, lockedMinutes: 9 })).toEqual({ from: T0, to: T0 + 10 * MIN, lockedMinutes: 9 });
  });

  it("then only grows: a late, older write never shrinks it", () => {
    const cur = { from: T0, to: T0 + 10 * MIN, lockedMinutes: 9 };
    expect(mergeRow(cur, { from: T0, to: T0 + 5 * MIN, lockedMinutes: 4 })).toEqual(cur);
  });

  it("never claims more locked minutes than from..to holds", () => {
    expect(mergeRow(null, { from: T0, to: T0 + 3 * MIN, lockedMinutes: 50 }).lockedMinutes).toBe(4);
    expect(mergeRow({ from: T0, to: T0 + MIN, lockedMinutes: 1 }, { from: T0, to: T0 + 2 * MIN, lockedMinutes: 50 }).lockedMinutes).toBe(3);
  });

  it("offline writes nothing, not even a queued write: the phone shows phone only", async () => {
    txMock.mockReset();
    const w = { sessionId: "s-1", row: { from: T0, to: T0 + MIN, lockedMinutes: 1 } };
    expect(await writeSessionDevice("u1", "pc-1", w, false)).toBe(false);
    expect(txMock).not.toHaveBeenCalled();
  });

  it("online: a transaction on users/{uid}/sessionDevices/{sessionId}/{deviceId}, refusals swallowed", async () => {
    txMock.mockReset();
    txMock.mockResolvedValueOnce({ committed: true });
    const w = { sessionId: "s-1", row: { from: T0, to: T0 + MIN, lockedMinutes: 1 } };
    expect(await writeSessionDevice("u1", "pc-1", w, true)).toBe(true);
    const [r, fn, o] = txMock.mock.calls[0];
    expect(r).toEqual({ path: "users/u1/sessionDevices/s-1/pc-1" });
    expect(fn(null)).toEqual(w.row);
    expect(o).toEqual({ applyLocally: false });
    txMock.mockRejectedValueOnce(Object.assign(new Error("denied"), { code: "PERMISSION_DENIED" }));
    expect(await writeSessionDevice("u1", "pc-1", w, true)).toBe(false);
  });

  it("is written on the 60 s flush for whatever is enforced (own or followed), and last from each end record", () => {
    const f = src("./useFocusSession.ts");
    expect(f).toMatch(/void writeSessionDevice\(userId, deviceId, liveRow\(state, Date\.now\(\), serverOffset\(\)\), isConnected\(\)\);/);
    // The final write comes before the follower branch acks, so followed sessions get theirs too.
    const final = f.indexOf("finalRow(record, serverOffset())");
    expect(final).toBeGreaterThan(0);
    expect(final).toBeLessThan(f.indexOf("if (record.follower) {"));
    expect(f).toMatch(/const timer = setInterval\(flushSessionRecords, 60_000\);/);
  });
});
