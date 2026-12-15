import { describe, expect, it } from "vitest";
import { C14 } from "./copy14";
import { connectSeenKey } from "./ConnectPhone14";
import { PLAY_LISTING_URL } from "./playListing";

describe("Connect your phone", () => {
  it("first run is remembered per account on this PC", () => {
    expect(connectSeenKey("u1")).not.toBe(connectSeenKey("u2"));
  });

  it("links only to a real Google Play listing, and until there is one says Android is coming", () => {
    expect(PLAY_LISTING_URL === null || /^https:\/\/play\.google\.com\/store\/apps\/details\?id=/.test(PLAY_LISTING_URL)).toBe(
      true
    );
    expect(C14.androidSoon).toBe("Android coming soon");
    expect(C14.androidSoonNote).toMatch(/isn't on Google Play yet/);
  });

  it("says the phones lock together only when they're online", () => {
    expect(C14.connectBody).toMatch(/when they're online\.$/);
  });
});
