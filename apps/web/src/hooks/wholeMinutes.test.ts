import { describe, expect, it } from "vitest";
import { wholeMinutes } from "./accountLog";
import { finalRow, liveRow } from "./sessionDevices";

/** SYNC_SPEC 1: each session to the nearest minute, nothing under a full one (the phone's WholeMinutesTest). */
describe("whole minutes", () => {
  it("to the nearest minute, halves up, and nothing under a full one", () => {
    expect([-5, 0, 29_999, 59_999, 60_000, 89_999, 90_000, 597_000, 600_000, 629_999, 630_000, NaN].map(wholeMinutes)).toEqual([
      0, 0, 0, 0, 1, 1, 2, 10, 10, 10, 11, 0,
    ]);
  });

  it("a 9:57 session is 10 minutes in this PC's sessionDevices row, live and at the end", () => {
    expect(finalRow({ session_id: "s", started_at: 0, ended_at: 597_000, locked_ms: 597_000 }, 0)?.row.lockedMinutes).toBe(10);
    expect(
      liveRow({ focus_active: true, session_id: "s", session_started_at: 0, session_locked_ms: 597_000 }, 597_000, 0)?.row.lockedMinutes
    ).toBe(10);
  });
});
