import { describe, expect, it } from "vitest";
import { devicePills } from "./DeviceRow";
import type { Phone } from "./devices";

const NOW = 1_800_000_000_000;
const phone = (id: string, state: "online" | "offline", name: string | null = null): Phone => ({
  id,
  name,
  state,
  lastSeen: state === "online" ? NOW : NOW - 3_600_000,
});
const texts = (p: ReturnType<typeof devicePills>) => p.map((x) => `${x.text} [${x.look}]`);

describe("device row", () => {
  it("home: This PC and the phone's state", () => {
    expect(texts(devicePills([], null))).toEqual(["This PC [on]", "Phone · not connected [off]"]);
    expect(texts(devicePills([phone("a", "online")], null))).toEqual(["This PC [on]", "Phone · online [on]"]);
    expect(texts(devicePills([phone("a", "offline")], null))).toEqual(["This PC [on]", "Phone · offline [hollow]"]);
  });

  it("session: the phone is locked only when its own row is live", () => {
    const live = { rows: { a: { lockedMinutes: 3, from: NOW - 300_000, to: NOW - 10_000 } }, serverNow: NOW };
    expect(texts(devicePills([phone("a", "online")], live))).toEqual(["This PC · locked [on]", "Phone · locked [on]"]);
    // Online, but no row for this session: seen is not locked.
    expect(texts(devicePills([phone("a", "online")], { rows: null, serverNow: NOW }))).toEqual([
      "This PC · locked [on]",
      "Phone · online [on]",
    ]);
    expect(texts(devicePills([phone("a", "offline")], { rows: null, serverNow: NOW }))).toEqual([
      "This PC · locked [on]",
      "Phone · offline [hollow]",
    ]);
    expect(texts(devicePills([], { rows: null, serverNow: NOW }))).toEqual([
      "This PC · locked [on]",
      "Phone · not connected [off]",
    ]);
  });

  it("several phones go by name, at most three, then +N", () => {
    const list = [
      phone("a", "online", "Pixel 8"),
      phone("b", "offline", "Tab S9"),
      phone("c", "offline"),
      phone("d", "offline", "Old"),
      phone("e", "offline", "Older"),
    ];
    expect(texts(devicePills(list, null))).toEqual([
      "This PC [on]",
      "Pixel 8 · online [on]",
      "Tab S9 · offline [hollow]",
      "Phone · offline [hollow]",
      "+2 [off]",
    ]);
  });
});
