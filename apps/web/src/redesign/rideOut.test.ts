import { describe, expect, it } from "vitest";
import { C14 } from "./copy14";
import { RIDE_OUT_MS, inRideOut, minutesUp } from "./rideOut";

describe("ride it out (as Android 0.6)", () => {
  it("is the last 5 minutes, 5:00 included", () => {
    expect(inRideOut(RIDE_OUT_MS)).toBe(true);
    expect(inRideOut(RIDE_OUT_MS + 1)).toBe(false);
    expect(inRideOut(0)).toBe(true);
  });

  it("says the minutes rounded up, then under a minute", () => {
    expect(minutesUp(4 * 60_000 + 12_000)).toBe(5);
    expect(C14.rideOut(4 * 60_000 + 12_000)).toBe("Ends in 5 min, ride it out");
    expect(C14.rideOut(60_001)).toBe("Ends in 2 min, ride it out");
    expect(C14.rideOut(60_000)).toBe("Ends in under a minute, ride it out");
    expect(C14.rideOut(5_000)).toBe("Ends in under a minute, ride it out");
  });
});
