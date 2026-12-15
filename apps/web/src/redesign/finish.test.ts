import { describe, expect, it } from "vitest";
import type { SessionRecord } from "../components/EnforcerDisarmPanel";
import { C14 } from "./copy14";
import { RECENT_MS, announceFinish, finishCard, outcomeOf } from "./finish";

const PC = "pc-1";
const rec = (ended_at: number, status = "completed"): SessionRecord => ({
  ended_at,
  minutes: 25,
  status,
  objective: "study",
  uid: "u",
  session_id: "s1",
});

describe("finish screen", () => {
  it("the outcome from Rust's status", () => {
    expect(outcomeOf("completed")).toBe("completed");
    expect(outcomeOf("bailed-out")).toBe("break");
    expect(outcomeOf("aborted")).toBe("stopped");
  });

  it("each session's record is announced once, and only while recent", () => {
    const now = 1_800_000_000_000;
    expect(announceFinish(rec(now - 1_000), now)).toBe(true);
    expect(announceFinish(rec(now - 1_000), now)).toBe(false);
    expect(announceFinish(rec(now - RECENT_MS - 1), now)).toBe(false);
  });

  it("locked in on 2 devices: this PC and a phone with minutes", () => {
    expect(finishCard({ [PC]: { lockedMinutes: 25 }, ph: { lockedMinutes: 25 } }, PC, 25, "online")).toEqual({
      title: "Locked in on 2 devices",
      detail: "This PC and your phone, 25 min each",
      connect: false,
    });
    expect(finishCard({ ph: 18 }, PC, 25, "offline").detail).toBe("This PC 25 min, your phone 18 min");
    expect(finishCard({ ph: 25, tab: 25 }, PC, 25, "online")).toMatchObject({
      title: "Locked in on 3 devices",
      detail: "This PC and 2 other devices, 25 min each",
    });
  });

  it("this PC only: Connect your phone only when none was ever connected", () => {
    expect(finishCard(null, PC, 25, "not-connected")).toEqual({ title: "This PC only", detail: null, connect: true });
    expect(finishCard({ [PC]: 25 }, PC, 25, "offline")).toEqual({
      title: "This PC only",
      detail: "Your phone was offline for this one.",
      connect: false,
    });
    // Online but no minutes in this session: it wasn't locked, said plainly.
    expect(finishCard({ ph: 0 }, PC, 25, "online")).toEqual({
      title: "This PC only",
      detail: "Your phone wasn't locked for this one.",
      connect: false,
    });
  });

  it("minutes read naturally", () => {
    expect(C14.minutesFor(25, "study")).toBe("25 minutes for study");
    expect(C14.minutesFor(1)).toBe("1 minute");
    expect(C14.stillCount(12)).toBe("12 minutes still count.");
  });
});
