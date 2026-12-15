import { describe, expect, it } from "vitest";
import { ringGeometry, ringLeft, ringTime } from "./Session14";

describe("session ring", () => {
  it("shows m:ss, never below 0:00", () => {
    expect(ringTime(1122)).toBe("18:42");
    expect(ringTime(252)).toBe("4:12");
    expect(ringTime(-3)).toBe("0:00");
  });

  it("the part left is remaining over the session's length", () => {
    expect(ringLeft(15 * 60_000, 0, 60 * 60_000)).toBe(0.25);
    expect(ringLeft(90 * 60_000, 0, 60 * 60_000)).toBe(1);
    expect(ringLeft(-1, 0, 60 * 60_000)).toBe(0);
  });

  it("an unknown length (enforcer not read yet) shows a full ring, not an empty one", () => {
    expect(ringLeft(60_000, null, null)).toBe(1);
    expect(ringLeft(60_000, 10, 10)).toBe(1);
  });

  it("the band stays inside its box at every size", () => {
    for (const size of [220, 320, 340]) {
      const { stroke, r, edgeTop } = ringGeometry(size);
      expect(edgeTop).toBeGreaterThan(0);
      expect(r + stroke / 2 + 1.5).toBeLessThan(size / 2);
    }
  });
});
